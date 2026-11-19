package com.plint.domain.team.service;

import java.time.LocalDate;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.matching.repository.ApplicationRepository;
import com.plint.domain.matching.service.ApplicationService;
import com.plint.domain.notification.repository.NotificationRepository;
import com.plint.domain.team.repository.TeamDisbandRepository;
import com.plint.global.auth.TeamPermission;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.global.util.KstTime;

/**
 * 팀 해체 (대표 관리자만). 멤버 전원에게 알리고, 진행 중인 초대는 취소 · 모집 공고는 마감한 뒤 팀을 soft delete
 */
@Service
@RequiredArgsConstructor
public class TeamDisbandService {

    static final String TEAM_DISBANDED = "TEAM_DISBANDED";

    private final TeamPermission teamPermission;
    private final TeamDisbandRepository teamDisbandRepository;
    private final ApplicationRepository applicationRepository;
    private final NotificationRepository notificationRepository;

    @Transactional
    public void disband(Long userId, Long teamId, String name) {
        teamPermission.requireOwner(userId, teamId);
        String teamName = teamDisbandRepository.lockName(teamId)
                .orElseThrow(() -> new BusinessException(ErrorCode.TEAM_403_NOT_MEMBER));
        if (!teamName.strip().equals(name.strip())) {
            throw new BusinessException(ErrorCode.TEAM_400_NAME_MISMATCH);
        }
        // 팀을 지우기 전에 알림을 남김 (해체한 팀 알림은 저장되지 않음)
        for (Long memberId : teamDisbandRepository.activeMemberUserIds(teamId)) {
            if (!memberId.equals(userId)) {
                notificationRepository.save(memberId, teamId, TEAM_DISBANDED, Map.of("teamName", teamName));
            }
        }
        teamDisbandRepository.cancelOpenInvites(teamId);
        // 마감한 공고처럼 (합격하지 않은) 지원서는 30일 뒤 삭제
        LocalDate purgeAfter = LocalDate.now(KstTime.ZONE).plusDays(ApplicationService.PURGE_DAYS);
        teamDisbandRepository.closeJobPosts(teamId)
                .forEach(postId -> applicationRepository.schedulePurgeForClosedPost(postId, purgeAfter));
        teamDisbandRepository.markDeleted(teamId);
    }
}
