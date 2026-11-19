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
import com.plint.domain.project.dto.HomeResponse.OpinionRequest;
import com.plint.domain.project.dto.HomeResponse.Progress;
import com.plint.domain.project.dto.HomeResponse.Summary;
import com.plint.domain.project.dto.HomeResponse.VersionCheck;
import com.plint.domain.project.dto.ProjectSummaryResponse;
import com.plint.domain.project.repository.ProjectQueryRepository;
import com.plint.domain.project.repository.ProjectQueryRepository.OpenIssues;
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
    private static final int ISSUES_TO_DECIDE = 3;

    private final ProjectQueryRepository projectQueryRepository;
    private final TeamRepository teamRepository;
    private final TeamPermission teamPermission;

    @Transactional(readOnly = true)
    public List<ProjectSummaryResponse> getProjects(Long userId, Long teamId, boolean includeHidden) {
        teamPermission.requireMember(userId, teamId);
        return projectQueryRepository.findProjects(teamId, includeHidden);
    }

    /**
     * 내 태스크 · 새 버전 확인은 각 기능(태스크 #40 · 버전 #35)에서 채움. 지금은 해당하는 사람에게 빈 값, 해당하지 않으면 null
     */
    @Transactional(readOnly = true)
    public HomeResponse getHome(Long userId, Long projectId) {
        TeamMembership membership = teamPermission.requireProjectMember(userId, projectId);
        Long teamId = membership.teamId();

        Optional<ChangeNotice> changeNotice = projectQueryRepository.findLatestChangeNotice(userId, teamId);
        List<OpinionRequest> opinionRequests = projectQueryRepository.findMyOpinionRequests(userId, projectId);
        Headline headline = membership.isAdmin()
                ? adminHeadline(userId, projectId)
                : memberHeadline(userId, teamId, opinionRequests, changeNotice.isPresent());

        ProjectQueryRepository.Counts counts = projectQueryRepository.countProgress(projectId);
        return new HomeResponse(
                headline,
                onboarding(membership, projectId),
                membership.isAdmin() && membership.isPlanner() ? new VersionCheck(0, null, null) : null,
                membership.isAdmin() ? projectQueryRepository.findIssuesToDecide(projectId, ISSUES_TO_DECIDE) : null,
                opinionRequests,
                membership.isDeveloper() ? List.of() : null,
                changeNotice.orElse(null),
                projectQueryRepository.findRecruiting(teamId).orElse(null),
                new Summary(counts.openIssues(), counts.blockedTasks(),
                        projectQueryRepository.countUnreadOpinionAnswers(userId, projectId)),
                new Progress(counts.totalIssues() - counts.openIssues(), counts.totalIssues(), counts.doneTasks(),
                        counts.totalTasks()));
    }

    /**
     * 관리자 제목: 오늘(또는 지난) 마감 결정 → 새 의견 → 결정할 이슈 → 없음
     */
    private Headline adminHeadline(Long userId, Long projectId) {
        OpenIssues issues = projectQueryRepository.countOpenIssues(projectId);
        if (issues.due() > 0) {
            return new Headline("DEADLINE_TODAY", issues.due());
        }
        int newOpinions = projectQueryRepository.countUnreadOpinionAnswers(userId, projectId);
        if (newOpinions > 0) {
            return new Headline("NEW_OPINIONS", newOpinions);
        }
        if (issues.open() > 0) {
            return new Headline("UNDECIDED", issues.open());
        }
        return new Headline("NONE", 0);
    }

    /**
     * 제안자 제목: 답할 의견 요청 → 기획 변경 → 없음 (막힌 태스크 · 오늘 태스크는 태스크 기능에서)
     */
    private Headline memberHeadline(Long userId, Long teamId, List<OpinionRequest> opinionRequests,
                                    boolean planChanged) {
        int unanswered = (int) opinionRequests.stream().filter(request -> !request.answered()).count();
        if (unanswered > 0) {
            return new Headline("OPINION_REQUESTED", unanswered);
        }
        if (planChanged) {
            return new Headline("PLAN_CHANGED", projectQueryRepository.countUnreadDecisionNotices(userId, teamId));
        }
        return new Headline("NONE", 0);
    }

    /**
     * 대표 관리자에게만 "시작하기" 할 일 (기획서 올리기 · 멤버 초대 · 팀 이름 정하기). 셋 다 하면 숨김
     */
    private Onboarding onboarding(TeamMembership membership, Long projectId) {
        if (!membership.isOwner()) {
            return new Onboarding(false, List.of(), ONBOARDING_TOTAL, null, null, 0);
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
        Optional<ProjectQueryRepository.FirstDocument> document = projectQueryRepository.findFirstDocument(projectId);
        return new Onboarding(done.size() < ONBOARDING_TOTAL, done, ONBOARDING_TOTAL,
                document.map(ProjectQueryRepository.FirstDocument::fileName).orElse(null),
                document.map(ProjectQueryRepository.FirstDocument::uploadedAt).orElse(null),
                projectQueryRepository.countInvites(team.getId()));
    }
}
