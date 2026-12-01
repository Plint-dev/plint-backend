package com.plint.domain.invite.service;

import java.time.LocalDateTime;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.invite.dto.InviteAcceptResponse;
import com.plint.domain.invite.dto.InviteInfoResponse;
import com.plint.domain.invite.entity.TeamInvite;
import com.plint.domain.invite.entity.TeamInviteStatus;
import com.plint.domain.invite.repository.TeamInviteRepository;
import com.plint.domain.team.entity.Team;
import com.plint.domain.team.entity.TeamMember;
import com.plint.domain.team.entity.TeamMemberStatus;
import com.plint.domain.team.repository.TeamMemberRepository;
import com.plint.domain.team.repository.TeamRepository;
import com.plint.domain.team.service.TeamService;
import com.plint.domain.team.service.TeamEmailDomain;
import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.global.util.KstTime;

/**
 * 초대받는 쪽 (AUTH-10 · 11). 팀 합류 = 초대 수락 + 이메일(도메인) 확인
 */
@Service
@RequiredArgsConstructor
public class InviteService {

    private final TeamInviteRepository teamInviteRepository;
    private final TeamRepository teamRepository;
    private final TeamMemberRepository teamMemberRepository;
    private final UserRepository userRepository;
    private final TeamService teamService;

    /**
     * 로그인 전에 부름. 수락 전(SENT)인 초대만 보여 줌
     */
    @Transactional(readOnly = true)
    public InviteInfoResponse getInfo(String token) {
        TeamInvite invite = findOpen(token);
        Team team = teamRepository.findById(invite.getTeamId())
                .orElseThrow(() -> new BusinessException(ErrorCode.INVITE_404_NOT_FOUND));
        String ownerName = teamMemberRepository.findByTeamIdAndIsOwnerTrue(invite.getTeamId())
                .flatMap(owner -> userRepository.findById(owner.getUserId()))
                .map(User::getName)
                .orElse(null);
        boolean accountExists = invite.getEmail() != null && userRepository.findByEmail(invite.getEmail()).isPresent();
        return new InviteInfoResponse(team.getName(), teamService.logoUrl(team), ownerName, invite.getEmail(),
                team.getEmailDomain(), invite.jobList(), invite.fieldList(), KstTime.toOffset(invite.getExpiresAt()),
                accountExists);
    }

    /**
     * 초대가 아직 쓸 수 있는지만 확인 (Google 로그인 시작 등)
     */
    @Transactional(readOnly = true)
    public void validate(String token) {
        findOpen(token);
    }

    /**
     * 수락하면 바로 합류 (승인 대기 없음).
     * 팀 도메인이 있으면 내 메일 도메인이, 없으면 초대 메일이 내 메일과 같아야 함.
     * 링크만 만든 초대는 처음 수락한 사람 이메일이 초대에 채워져 다른 사람은 더 쓸 수 없음
     */
    @Transactional
    public InviteAcceptResponse accept(Long userId, String token) {
        TeamInvite invite = teamInviteRepository.findByTokenForUpdate(token)
                .orElseThrow(() -> new BusinessException(ErrorCode.INVITE_404_NOT_FOUND));
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.COMMON_401_UNAUTHORIZED));
        TeamMember existing = teamMemberRepository.findByTeamIdAndUserId(invite.getTeamId(), userId).orElse(null);
        if (existing != null && existing.isJoined()) {
            throw new BusinessException(ErrorCode.TEAM_409_ALREADY_MEMBER);
        }
        if (invite.currentStatus(LocalDateTime.now()) != TeamInviteStatus.SENT) {
            throw new BusinessException(ErrorCode.INVITE_410_EXPIRED);
        }
        Team team = teamRepository.findById(invite.getTeamId())
                .orElseThrow(() -> new BusinessException(ErrorCode.INVITE_404_NOT_FOUND));
        checkCanJoin(team, invite, user);

        LocalDateTime now = LocalDateTime.now();
        if (existing == null) {
            teamMemberRepository.save(TeamMember.join(invite.getTeamId(), userId, invite.jobList(), invite.fieldList(), now));
        } else {
            existing.rejoin(invite.jobList(), invite.fieldList(), now);
        }
        invite.accept(user.getEmail());
        return new InviteAcceptResponse(invite.getTeamId(), TeamMemberStatus.ACTIVE);
    }

    private static void checkCanJoin(Team team, TeamInvite invite, User user) {
        if (team.getEmailDomain() != null && !TeamEmailDomain.matches(user.getEmail(), team.getEmailDomain())) {
            throw new BusinessException(ErrorCode.INVITE_403_DOMAIN_MISMATCH);
        }
        // 도메인이 없는 팀은 메일을 정한 초대만 있음. 메일을 정한 초대는 도메인이 있어도 그 사람만
        boolean emailRequired = team.getEmailDomain() == null || invite.getEmail() != null;
        if (emailRequired && !user.getEmail().equals(invite.getEmail())) {
            throw new BusinessException(ErrorCode.INVITE_403_EMAIL_MISMATCH);
        }
    }

    private TeamInvite findOpen(String token) {
        TeamInvite invite = teamInviteRepository.findByToken(token)
                .orElseThrow(() -> new BusinessException(ErrorCode.INVITE_404_NOT_FOUND));
        if (invite.currentStatus(LocalDateTime.now()) != TeamInviteStatus.SENT) {
            throw new BusinessException(ErrorCode.INVITE_410_EXPIRED);
        }
        return invite;
    }
}
