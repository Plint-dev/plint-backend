package com.plint.domain.project.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.project.dto.HomeResponse;
import com.plint.domain.project.dto.HomeResponse.ChangeNotice;
import com.plint.domain.project.dto.HomeResponse.Headline;
import com.plint.domain.project.dto.HomeResponse.Onboarding;
import com.plint.domain.project.dto.HomeResponse.VersionCheck;
import com.plint.domain.project.dto.ProjectSummaryResponse;
import com.plint.domain.project.repository.ProjectQueryRepository;
import com.plint.domain.team.entity.Team;
import com.plint.domain.team.repository.TeamRepository;
import com.plint.domain.team.service.TeamService;
import com.plint.global.auth.TeamMembership;
import com.plint.global.auth.TeamPermission;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;

@Service
@RequiredArgsConstructor
public class ProjectService {

    private static final int ONBOARDING_TOTAL = 3;

    private final ProjectQueryRepository projectQueryRepository;
    private final TeamRepository teamRepository;
    private final TeamPermission teamPermission;

    @Transactional(readOnly = true)
    public List<ProjectSummaryResponse> getProjects(Long userId, Long teamId) {
        teamPermission.requireMember(userId, teamId);
        return projectQueryRepository.findProjects(teamId);
    }

    /**
     * 결정할 이슈 · 의견 요청 · 내 태스크 · 새 버전 확인은 각 기능(이슈 #28 · 의견 #31 · 태스크 #40 · 버전 #35)에서 채움.
     * 지금은 해당하는 사람에게 빈 목록, 해당하지 않으면 null
     */
    @Transactional(readOnly = true)
    public HomeResponse getHome(Long userId, Long projectId) {
        TeamMembership membership = teamPermission.requireProjectMember(userId, projectId);
        Long teamId = membership.teamId();

        Optional<ChangeNotice> changeNotice = projectQueryRepository.findLatestChangeNotice(userId, teamId);
        Headline headline = membership.isAdmin() || changeNotice.isEmpty()
                ? new Headline("NONE", 0)
                : new Headline("PLAN_CHANGED", projectQueryRepository.countUnreadDecisionNotices(userId, teamId));

        return new HomeResponse(
                headline,
                onboarding(membership, projectId),
                membership.isAdmin() && membership.isPlanner() ? new VersionCheck(0, null, null) : null,
                membership.isAdmin() ? List.of() : null,
                List.of(),
                membership.isDeveloper() ? List.of() : null,
                changeNotice.orElse(null),
                projectQueryRepository.findRecruiting(teamId).orElse(null));
    }

    /**
     * 대표 관리자에게만 "시작하기" 할 일 (기획서 올리기 · 멤버 초대 · 팀 이름 정하기). 셋 다 하면 숨김
     */
    private Onboarding onboarding(TeamMembership membership, Long projectId) {
        if (!membership.isOwner()) {
            return new Onboarding(false, List.of(), ONBOARDING_TOTAL);
        }
        Team team = teamRepository.findById(membership.teamId())
                .orElseThrow(() -> new BusinessException(ErrorCode.TEAM_403_NOT_MEMBER));

        List<String> done = new ArrayList<>();
        if (projectQueryRepository.hasDocument(projectId)) {
            done.add("DOCUMENT");
        }
        if (projectQueryRepository.hasInvitedSomeone(team.getId())) {
            done.add("INVITE");
        }
        // 만들 때 붙는 기본 이름("이름의 팀")에서 바꿨으면 정한 것으로 봄
        String ownerName = projectQueryRepository.findOwnerName(team.getId());
        if (ownerName == null || !team.getName().equals(TeamService.defaultName(ownerName))) {
            done.add("TEAM_NAME");
        }
        return new Onboarding(done.size() < ONBOARDING_TOTAL, done, ONBOARDING_TOTAL);
    }
}
