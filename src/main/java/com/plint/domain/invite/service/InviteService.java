package com.plint.domain.invite.service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.invite.dto.InviteAcceptResponse;
import com.plint.domain.invite.dto.InviteInfoResponse;
import com.plint.domain.invite.dto.InviteRemindResponse;
import com.plint.domain.invite.entity.TeamInvite;
import com.plint.domain.invite.entity.TeamInviteStatus;
import com.plint.domain.invite.repository.InviteRemindRepository;
import com.plint.domain.invite.repository.TeamInviteRepository;
import com.plint.domain.notification.repository.NotificationRepository;
import com.plint.domain.team.entity.Team;
import com.plint.domain.team.entity.TeamMember;
import com.plint.domain.team.entity.TeamMemberStatus;
import com.plint.domain.team.repository.TeamMemberRepository;
import com.plint.domain.team.repository.TeamRepository;
import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.global.util.KstTime;

/**
 * 초대받는 쪽 (AUTH-10~12). 팀 합류 = 초대 수락 + 대표 승인
 */
@Service
@RequiredArgsConstructor
public class InviteService {

    private static final String MEMBER_PENDING = "MEMBER_PENDING";

    private final TeamInviteRepository teamInviteRepository;
    private final TeamRepository teamRepository;
    private final TeamMemberRepository teamMemberRepository;
    private final UserRepository userRepository;
    private final NotificationRepository notificationRepository;
    private final InviteRemindRepository inviteRemindRepository;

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
        return new InviteInfoResponse(team.getName(), team.getLogoUrl(), ownerName, invite.getEmail(),
                invite.jobList(), invite.fieldList(), KstTime.toOffset(invite.getExpiresAt()), accountExists);
    }

    /**
     * 초대가 아직 쓸 수 있는지만 확인 (Google 로그인 시작 등)
     */
    @Transactional(readOnly = true)
    public void validate(String token) {
        findOpen(token);
    }

    /**
     * 수락하면 승인 대기 멤버가 되고 대표 관리자에게 승인 요청 알림이 감.
     * 링크만 만든 초대는 처음 수락한 사람 이메일이 초대에 채워져 다른 사람은 더 쓸 수 없음
     */
    @Transactional
    public InviteAcceptResponse accept(Long userId, String token) {
        TeamInvite invite = teamInviteRepository.findByTokenForUpdate(token)
                .orElseThrow(() -> new BusinessException(ErrorCode.INVITE_404_NOT_FOUND));
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.COMMON_401_UNAUTHORIZED));
        TeamMember existing = teamMemberRepository.findByTeamIdAndUserId(invite.getTeamId(), userId).orElse(null);
        if (existing != null && existing.isJoinedOrPending()) {
            throw new BusinessException(ErrorCode.TEAM_409_ALREADY_MEMBER);
        }
        if (invite.currentStatus(LocalDateTime.now()) != TeamInviteStatus.SENT) {
            throw new BusinessException(ErrorCode.INVITE_410_EXPIRED);
        }
        if (invite.getEmail() != null && !invite.getEmail().equals(user.getEmail())) {
            throw new BusinessException(ErrorCode.INVITE_403_EMAIL_MISMATCH);
        }

        if (existing == null) {
            teamMemberRepository.save(TeamMember.pending(invite.getTeamId(), userId, invite.jobList(), invite.fieldList()));
        } else {
            existing.rejoinPending(invite.jobList(), invite.fieldList());
        }
        invite.accept(user.getEmail());
        notifyOwner(invite, user);
        return new InviteAcceptResponse(invite.getTeamId(), TeamMemberStatus.PENDING_APPROVAL);
    }

    /**
     * 승인 대기 중인 본인이 대표에게 승인 요청 알림을 다시 보냄 (1시간에 한 번)
     */
    @Transactional
    public InviteRemindResponse remind(Long userId, String token) {
        TeamInvite invite = teamInviteRepository.findByToken(token)
                .orElseThrow(() -> new BusinessException(ErrorCode.INVITE_404_NOT_FOUND));
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.COMMON_401_UNAUTHORIZED));
        boolean pending = invite.getStatus() == TeamInviteStatus.ACCEPTED
                && user.getEmail().equals(invite.getEmail())
                && teamMemberRepository.findByTeamIdAndUserId(invite.getTeamId(), userId)
                .filter(member -> member.getStatus() == TeamMemberStatus.PENDING_APPROVAL)
                .isPresent();
        if (!pending) {
            throw new BusinessException(ErrorCode.INVITE_404_NOT_FOUND);
        }
        if (!inviteRemindRepository.tryStart(invite.getId())) {
            Duration remaining = inviteRemindRepository.remaining(invite.getId()).orElse(Duration.ZERO);
            throw new BusinessException(ErrorCode.INVITE_429_TOO_MANY_REQUESTS,
                    new InviteRemindResponse(nextAvailableAt(remaining)));
        }
        notifyOwner(invite, user);
        return new InviteRemindResponse(nextAvailableAt(InviteRemindRepository.COOLDOWN));
    }

    private TeamInvite findOpen(String token) {
        TeamInvite invite = teamInviteRepository.findByToken(token)
                .orElseThrow(() -> new BusinessException(ErrorCode.INVITE_404_NOT_FOUND));
        if (invite.currentStatus(LocalDateTime.now()) != TeamInviteStatus.SENT) {
            throw new BusinessException(ErrorCode.INVITE_410_EXPIRED);
        }
        return invite;
    }

    private void notifyOwner(TeamInvite invite, User user) {
        teamMemberRepository.findByTeamIdAndIsOwnerTrue(invite.getTeamId())
                .ifPresent(owner -> notificationRepository.save(owner.getUserId(), invite.getTeamId(), MEMBER_PENDING,
                        Map.of("inviteId", invite.getId(), "userId", user.getId(), "userName", user.getName())));
    }

    private static OffsetDateTime nextAvailableAt(Duration remaining) {
        return KstTime.toOffset(LocalDateTime.now().plus(remaining));
    }
}
