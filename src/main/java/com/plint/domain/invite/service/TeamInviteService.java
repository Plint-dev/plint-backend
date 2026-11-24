package com.plint.domain.invite.service;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Locale;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.invite.dto.TeamInviteCreateRequest;
import com.plint.domain.invite.dto.TeamInviteCreateResponse;
import com.plint.domain.invite.dto.TeamInviteResendResponse;
import com.plint.domain.invite.dto.TeamInviteResponse;
import com.plint.domain.invite.entity.TeamInvite;
import com.plint.domain.invite.entity.TeamInviteStatus;
import com.plint.domain.invite.repository.TeamInviteRepository;
import com.plint.domain.team.entity.Team;
import com.plint.domain.team.entity.TeamMember;
import com.plint.domain.team.repository.TeamMemberRepository;
import com.plint.domain.team.repository.TeamRepository;
import com.plint.domain.team.service.TeamEmailDomain;
import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.auth.TeamPermission;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.global.util.KstTime;

/**
 * 팀 쪽 초대 관리 (TEAM-11~14). 모두 대표 관리자만
 */
@Service
public class TeamInviteService {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final List<TeamInviteStatus> LISTED = List.of(TeamInviteStatus.SENT, TeamInviteStatus.EXPIRED);

    private final TeamInviteRepository teamInviteRepository;
    private final TeamRepository teamRepository;
    private final TeamMemberRepository teamMemberRepository;
    private final UserRepository userRepository;
    private final TeamPermission teamPermission;
    private final InviteMailService inviteMailService;
    private final String frontendUrl;

    public TeamInviteService(TeamInviteRepository teamInviteRepository, TeamRepository teamRepository,
                             TeamMemberRepository teamMemberRepository, UserRepository userRepository,
                             TeamPermission teamPermission, InviteMailService inviteMailService,
                             @Value("${frontend.url}") String frontendUrl) {
        this.teamInviteRepository = teamInviteRepository;
        this.teamRepository = teamRepository;
        this.teamMemberRepository = teamMemberRepository;
        this.userRepository = userRepository;
        this.teamPermission = teamPermission;
        this.inviteMailService = inviteMailService;
        this.frontendUrl = frontendUrl;
    }

    /**
     * 팀 도메인이 없으면 메일을 정한 초대만, 있으면 그 도메인 메일만 초대할 수 있음 (링크만 만드는 초대는 도메인이 있을 때만).
     * 메일 발송에 실패하면 초대도 만들지 않음 (트랜잭션 되돌림)
     */
    @Transactional
    public TeamInviteCreateResponse create(Long userId, Long teamId, TeamInviteCreateRequest request) {
        teamPermission.requireOwner(userId, teamId);
        LocalDateTime now = LocalDateTime.now();
        String email = request.email() == null || request.email().isBlank()
                ? null : request.email().trim().toLowerCase(Locale.ROOT);
        String teamDomain = findTeam(teamId).getEmailDomain();
        if (email == null && teamDomain == null) {
            throw new BusinessException(ErrorCode.INVITE_400_EMAIL_REQUIRED);
        }
        if (email != null && teamDomain != null && !TeamEmailDomain.matches(email, teamDomain)) {
            throw new BusinessException(ErrorCode.INVITE_400_EMAIL_DOMAIN_MISMATCH);
        }

        if (email != null) {
            boolean alreadyMember = userRepository.findByEmail(email)
                    .flatMap(user -> teamMemberRepository.findByTeamIdAndUserId(teamId, user.getId()))
                    .filter(TeamMember::isJoined)
                    .isPresent();
            if (alreadyMember) {
                throw new BusinessException(ErrorCode.TEAM_409_ALREADY_MEMBER);
            }
            if (teamInviteRepository.existsOpenInvite(teamId, email, now)) {
                throw new BusinessException(ErrorCode.INVITE_409_PENDING);
            }
        }

        TeamInvite invite = teamInviteRepository.save(TeamInvite.create(teamId, email,
                orEmpty(request.jobs()), orEmpty(request.fields()), newToken(), now));
        if (email != null && Boolean.TRUE.equals(request.sendMail())) {
            sendMail(invite, userId, false);
        }
        return new TeamInviteCreateResponse(invite.getId(), inviteUrl(invite), KstTime.toOffset(invite.getExpiresAt()));
    }

    /**
     * 수락 전(SENT) · 만료(EXPIRED) 초대. 최근에 보낸 순 (수락한 초대는 멤버 목록에 있음)
     */
    @Transactional(readOnly = true)
    public List<TeamInviteResponse> list(Long userId, Long teamId) {
        teamPermission.requireOwner(userId, teamId);
        LocalDateTime now = LocalDateTime.now();
        return teamInviteRepository.findByTeamIdAndStatusInOrderByCreatedAtDesc(teamId, LISTED).stream()
                .map(invite -> {
                    TeamInviteStatus status = invite.currentStatus(now);
                    Integer daysLeft = status == TeamInviteStatus.SENT ? daysLeft(invite, now) : null;
                    return new TeamInviteResponse(invite.getId(), invite.getEmail(), invite.jobList(),
                            invite.fieldList(), status, daysLeft);
                })
                .toList();
    }

    /**
     * 수락 전이거나 만료된 초대를 다시 보냄. 링크는 그대로, 만료일만 다시 3일
     */
    @Transactional
    public TeamInviteResendResponse resend(Long userId, Long teamId, Long inviteId) {
        teamPermission.requireOwner(userId, teamId);
        TeamInvite invite = findInvite(teamId, inviteId);
        switch (invite.getStatus()) {
            case SENT, EXPIRED -> {
            }
            case ACCEPTED -> throw new BusinessException(ErrorCode.INVITE_409_ALREADY_ACCEPTED);
            default -> throw new BusinessException(ErrorCode.INVITE_404_NOT_FOUND);
        }
        invite.resend(LocalDateTime.now());
        if (invite.getEmail() != null) {
            sendMail(invite, userId, true);
        }
        return new TeamInviteResendResponse(invite.getId(), invite.getStatus(), KstTime.toOffset(invite.getExpiresAt()));
    }

    /**
     * 수락 전이거나 만료된 초대만 취소. 수락한 초대는 이미 합류한 것이라 멤버 내보내기로 처리
     */
    @Transactional
    public void cancel(Long userId, Long teamId, Long inviteId) {
        teamPermission.requireOwner(userId, teamId);
        TeamInvite invite = findInvite(teamId, inviteId);
        switch (invite.getStatus()) {
            case SENT, EXPIRED -> invite.cancel();
            case ACCEPTED -> throw new BusinessException(ErrorCode.INVITE_409_ALREADY_ACCEPTED);
            default -> throw new BusinessException(ErrorCode.INVITE_404_NOT_FOUND);
        }
    }

    String inviteUrl(TeamInvite invite) {
        return frontendUrl + "/invite/" + invite.getToken();
    }

    private void sendMail(TeamInvite invite, Long ownerId, boolean resent) {
        Team team = findTeam(invite.getTeamId());
        String ownerName = userRepository.findById(ownerId).map(User::getName).orElse("대표 관리자");
        inviteMailService.send(invite, team.getName(), ownerName, inviteUrl(invite), resent);
    }

    private Team findTeam(Long teamId) {
        // 권한 확인을 통과했으면 팀은 있음
        return teamRepository.findById(teamId)
                .orElseThrow(() -> new BusinessException(ErrorCode.TEAM_403_NOT_MEMBER));
    }

    private TeamInvite findInvite(Long teamId, Long inviteId) {
        return teamInviteRepository.findByIdAndTeamIdForUpdate(inviteId, teamId)
                .orElseThrow(() -> new BusinessException(ErrorCode.INVITE_404_NOT_FOUND));
    }

    // 남은 시간을 올림한 일수 (예: 1시간 남음 → 1일)
    private static int daysLeft(TeamInvite invite, LocalDateTime now) {
        long hours = Duration.between(now, invite.getExpiresAt()).toHours();
        return (int) Math.max(1, (hours + 23) / 24);
    }

    private static <T> List<T> orEmpty(List<T> values) {
        return values == null ? List.of() : values.stream().distinct().toList();
    }

    private static String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
