package com.plint.domain.invite.service;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.invite.dto.TeamInviteApproveResponse;
import com.plint.domain.invite.dto.TeamInviteCreateRequest;
import com.plint.domain.invite.dto.TeamInviteCreateResponse;
import com.plint.domain.invite.dto.TeamInviteRejectResponse;
import com.plint.domain.invite.dto.TeamInviteResendResponse;
import com.plint.domain.invite.dto.TeamInviteResponse;
import com.plint.domain.invite.entity.TeamInvite;
import com.plint.domain.invite.entity.TeamInviteStatus;
import com.plint.domain.invite.repository.TeamInviteRepository;
import com.plint.domain.team.entity.Team;
import com.plint.domain.team.entity.TeamMember;
import com.plint.domain.team.entity.TeamMemberStatus;
import com.plint.domain.team.repository.TeamMemberRepository;
import com.plint.domain.team.repository.TeamRepository;
import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.auth.TeamPermission;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.global.util.KstTime;

/**
 * 팀 쪽 초대 관리 (TEAM-11~16). 모두 대표 관리자만
 */
@Service
public class TeamInviteService {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String NEW_MEMBER_ROLE = "PROPOSER";
    private static final List<TeamInviteStatus> LISTED = List.of(
            TeamInviteStatus.SENT, TeamInviteStatus.ACCEPTED, TeamInviteStatus.EXPIRED);

    private final TeamInviteRepository teamInviteRepository;
    private final TeamRepository teamRepository;
    private final TeamMemberRepository teamMemberRepository;
    private final UserRepository userRepository;
    private final TeamPermission teamPermission;
    private final InviteMailService inviteMailService;
    private final ApplicationEventPublisher eventPublisher;
    private final String frontendUrl;

    public TeamInviteService(TeamInviteRepository teamInviteRepository, TeamRepository teamRepository,
                             TeamMemberRepository teamMemberRepository, UserRepository userRepository,
                             TeamPermission teamPermission, InviteMailService inviteMailService,
                             ApplicationEventPublisher eventPublisher, @Value("${frontend.url}") String frontendUrl) {
        this.teamInviteRepository = teamInviteRepository;
        this.teamRepository = teamRepository;
        this.teamMemberRepository = teamMemberRepository;
        this.userRepository = userRepository;
        this.teamPermission = teamPermission;
        this.inviteMailService = inviteMailService;
        this.eventPublisher = eventPublisher;
        this.frontendUrl = frontendUrl;
    }

    /**
     * 메일 발송에 실패하면 초대도 만들지 않음 (트랜잭션 되돌림)
     */
    @Transactional
    public TeamInviteCreateResponse create(Long userId, Long teamId, TeamInviteCreateRequest request) {
        teamPermission.requireOwner(userId, teamId);
        LocalDateTime now = LocalDateTime.now();
        String email = request.email() == null || request.email().isBlank()
                ? null : request.email().trim().toLowerCase(Locale.ROOT);

        if (email != null) {
            boolean alreadyMember = userRepository.findByEmail(email)
                    .flatMap(user -> teamMemberRepository.findByTeamIdAndUserId(teamId, user.getId()))
                    .filter(TeamMember::isJoinedOrPending)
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
            sendMail(invite, userId);
        }
        return new TeamInviteCreateResponse(invite.getId(), inviteUrl(invite), KstTime.toOffset(invite.getExpiresAt()));
    }

    /**
     * 수락 전(SENT) · 승인 대기(ACCEPTED) · 만료(EXPIRED) 초대. 최근에 보낸 순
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
            case ACCEPTED, APPROVED -> throw new BusinessException(ErrorCode.INVITE_409_ALREADY_ACCEPTED);
            default -> throw new BusinessException(ErrorCode.INVITE_404_NOT_FOUND);
        }
        invite.resend(LocalDateTime.now());
        if (invite.getEmail() != null) {
            sendMail(invite, userId);
        }
        return new TeamInviteResendResponse(invite.getId(), invite.getStatus(), KstTime.toOffset(invite.getExpiresAt()));
    }

    /**
     * 수락 전이거나 만료된 초대만 취소. 승인 대기(ACCEPTED)는 거절(TEAM-16)로 처리
     */
    @Transactional
    public void cancel(Long userId, Long teamId, Long inviteId) {
        teamPermission.requireOwner(userId, teamId);
        TeamInvite invite = findInvite(teamId, inviteId);
        switch (invite.getStatus()) {
            case SENT, EXPIRED -> invite.cancel();
            case ACCEPTED, APPROVED -> throw new BusinessException(ErrorCode.INVITE_409_ALREADY_ACCEPTED);
            default -> throw new BusinessException(ErrorCode.INVITE_404_NOT_FOUND);
        }
    }

    @Transactional
    public TeamInviteApproveResponse approve(Long userId, Long teamId, Long inviteId) {
        teamPermission.requireOwner(userId, teamId);
        TeamInvite invite = findAccepted(teamId, inviteId);
        TeamMember member = findPendingMember(invite);
        member.approve(LocalDateTime.now());
        invite.approve();
        eventPublisher.publishEvent(new MemberApproved(teamId, member.getUserId(), userId,
                member.getJobs().stream().sorted(Comparator.naturalOrder()).toList()));
        return new TeamInviteApproveResponse(member.getId(), member.getStatus(), NEW_MEMBER_ROLE);
    }

    @Transactional
    public TeamInviteRejectResponse reject(Long userId, Long teamId, Long inviteId) {
        teamPermission.requireOwner(userId, teamId);
        TeamInvite invite = findAccepted(teamId, inviteId);
        findPendingMember(invite).remove();
        invite.reject();
        return new TeamInviteRejectResponse(invite.getId(), invite.getStatus());
    }

    String inviteUrl(TeamInvite invite) {
        return frontendUrl + "/invite/" + invite.getToken();
    }

    private void sendMail(TeamInvite invite, Long ownerId) {
        Team team = teamRepository.findById(invite.getTeamId())
                .orElseThrow(() -> new BusinessException(ErrorCode.TEAM_403_NOT_MEMBER));
        String ownerName = userRepository.findById(ownerId).map(User::getName).orElse("대표 관리자");
        inviteMailService.send(invite, team.getName(), ownerName, inviteUrl(invite));
    }

    private TeamInvite findInvite(Long teamId, Long inviteId) {
        return teamInviteRepository.findByIdAndTeamIdForUpdate(inviteId, teamId)
                .orElseThrow(() -> new BusinessException(ErrorCode.INVITE_404_NOT_FOUND));
    }

    private TeamInvite findAccepted(Long teamId, Long inviteId) {
        TeamInvite invite = findInvite(teamId, inviteId);
        if (invite.getStatus() != TeamInviteStatus.ACCEPTED) {
            throw new BusinessException(ErrorCode.INVITE_409_NOT_ACCEPTED);
        }
        return invite;
    }

    // 수락할 때 초대 이메일을 수락한 사람 이메일로 채워 두어 이걸로 찾음
    private TeamMember findPendingMember(TeamInvite invite) {
        return userRepository.findByEmail(invite.getEmail())
                .flatMap(user -> teamMemberRepository.findByTeamIdAndUserId(invite.getTeamId(), user.getId()))
                .filter(member -> member.getStatus() == TeamMemberStatus.PENDING_APPROVAL)
                .orElseThrow(() -> new BusinessException(ErrorCode.INVITE_409_NOT_ACCEPTED));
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
