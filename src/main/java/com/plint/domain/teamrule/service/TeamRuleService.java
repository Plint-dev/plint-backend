package com.plint.domain.teamrule.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.ai.entity.AiJob;
import com.plint.domain.ai.entity.AiJobKind;
import com.plint.domain.ai.repository.AiJobRepository;
import com.plint.domain.document.dto.AnalyzeResponse;
import com.plint.domain.notification.repository.NotificationRepository;
import com.plint.domain.teamrule.dto.RecheckStatusResponse;
import com.plint.domain.teamrule.dto.RuleRequest;
import com.plint.domain.teamrule.dto.RuleResponse;
import com.plint.domain.teamrule.dto.RuleSaveResponse;
import com.plint.domain.teamrule.dto.RuleSaveResponse.RecheckJob;
import com.plint.domain.teamrule.repository.TeamRuleRepository;
import com.plint.domain.teamrule.repository.TeamRuleRepository.OpenViolation;
import com.plint.domain.teamrule.repository.TeamRuleRepository.Rule;
import com.plint.domain.teamrule.repository.TeamRuleRepository.RuleWithViolations;
import com.plint.domain.teamrule.service.RuleRecheckWorker.RuleRecheckRequested;
import com.plint.global.auth.TeamPermission;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;

/**
 * 팀 규칙 (RULE-01 ~ 04). 보기는 멤버 누구나, 추가 · 수정 · 삭제는 대표 관리자만.
 * 추가하거나 문장 · 분류를 고치거나 다시 켜면 팀의 모든 프로젝트(분석이 끝난 최신 기획서)를 그 규칙으로 재검사.
 * 고치거나 끄거나 지우면 담당자에게 RULE_CHANGED 알림 뒤 기존 위반 이슈를 닫음 (다시 켜거나 고치면 재검사로 새로 찾음)
 */
@Service
@RequiredArgsConstructor
public class TeamRuleService {

    static final int CONTENT_LIMIT = 300;
    private static final Set<String> CATEGORIES = Set.of("TEAM", "LEGAL");

    private final TeamRuleRepository teamRuleRepository;
    private final AiJobRepository aiJobRepository;
    private final NotificationRepository notificationRepository;
    private final TeamPermission teamPermission;
    private final ApplicationEventPublisher eventPublisher;

    @Transactional(readOnly = true)
    public List<RuleResponse> list(Long userId, Long teamId) {
        teamPermission.requireMember(userId, teamId);
        return teamRuleRepository.findByTeam(teamId).stream()
                .map(found -> new RuleResponse(found.rule().ruleId(), found.rule().content(), found.rule().category(),
                        found.rule().active(), found.violationIssueIds().size(), found.violationIssueIds()))
                .toList();
    }

    @Transactional
    public RuleSaveResponse create(Long userId, Long teamId, RuleRequest request) {
        teamPermission.requireOwner(userId, teamId);
        if (request == null) {
            throw invalid("규칙 문장을 입력해 주세요.");
        }
        String content = content(request.content());
        String category = request.category() == null || request.category().isBlank() ? "TEAM" : category(request.category());
        requireNotDuplicate(teamId, content, null);
        Long ruleId = teamRuleRepository.insert(teamId, content, category);
        return new RuleSaveResponse(ruleId, recheck(teamId, ruleId), 0);
    }

    @Transactional
    public RuleSaveResponse update(Long userId, Long ruleId, RuleRequest request) {
        Rule rule = teamRuleRepository.findForUpdate(ruleId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RULE_404_NOT_FOUND));
        teamPermission.requireOwner(userId, rule.teamId());
        if (request == null || (request.content() == null && request.category() == null && request.active() == null)) {
            throw invalid("바꿀 칸(content · category · active)을 보내 주세요.");
        }
        String content = request.content() == null ? rule.content() : content(request.content());
        String category = request.category() == null ? rule.category() : category(request.category());
        boolean active = request.active() == null ? rule.active() : request.active();
        if (!normalize(content).equals(normalize(rule.content()))) {
            requireNotDuplicate(rule.teamId(), content, ruleId);
        }
        teamRuleRepository.update(ruleId, content, category, active);

        boolean edited = !content.equals(rule.content()) || !category.equals(rule.category());
        boolean turnedOn = active && !rule.active();
        boolean turnedOff = !active && rule.active();
        int closed = 0;
        if (edited || turnedOff) {
            // 알림은 닫기 전 열린 이슈의 담당자에게
            notifyChanged(rule, content, turnedOff ? "DISABLED" : "EDITED");
            closed = teamRuleRepository.closeOpenViolations(ruleId);
        }
        List<RecheckJob> jobs = active && (edited || turnedOn) ? recheck(rule.teamId(), ruleId) : List.of();
        return new RuleSaveResponse(ruleId, jobs, closed);
    }

    /**
     * 이력을 위해 삭제 시각만 기록하고 위반 이슈를 닫음. 지운 규칙으로는 재검사하지 않음
     */
    @Transactional
    public RuleSaveResponse delete(Long userId, Long ruleId) {
        Rule rule = teamRuleRepository.findForUpdate(ruleId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RULE_404_NOT_FOUND));
        teamPermission.requireOwner(userId, rule.teamId());
        teamRuleRepository.softDelete(ruleId);
        notifyChanged(rule, rule.content(), "DELETED");
        return new RuleSaveResponse(ruleId, List.of(), teamRuleRepository.closeOpenViolations(ruleId));
    }

    /**
     * 재검사 진행 상태 (RULE-05). 멤버 누구나. jobIds가 없으면 팀에서 진행 중인 작업
     */
    @Transactional(readOnly = true)
    public List<RecheckStatusResponse> rechecks(Long userId, Long teamId, List<Long> jobIds) {
        teamPermission.requireMember(userId, teamId);
        return teamRuleRepository.rechecks(teamId, jobIds == null ? List.of() : jobIds);
    }

    /**
     * 실패한 재검사 다시 시도 (DOC-09). 대표 관리자만, 규칙이 켜져 있을 때만
     */
    @Transactional
    public AnalyzeResponse retry(Long userId, AiJob failed) {
        Rule rule = teamRuleRepository.findForUpdate(failed.getTargetId())
                .orElseThrow(TeamRuleService::cannotRecheck);
        teamPermission.requireOwner(userId, rule.teamId());
        if (!rule.active()) {
            throw cannotRecheck();
        }
        AiJob job = queue(failed.getProjectId(), rule.ruleId());
        return new AnalyzeResponse(job.getId(), job.getKind(), job.getStatus());
    }

    /**
     * 기획서가 바뀐 뒤(새 버전 · 결정 반영) 이 프로젝트를 켜진 규칙마다 다시 검사. 호출하는 쪽 트랜잭션 안에서
     *
     * @return 만든 재검사 작업 수
     */
    public int recheckProject(Long projectId, Long teamId) {
        List<Long> ruleIds = teamRuleRepository.findByTeam(teamId).stream()
                .map(RuleWithViolations::rule)
                .filter(Rule::active)
                .map(Rule::ruleId)
                .toList();
        ruleIds.forEach(ruleId -> queue(projectId, ruleId));
        return ruleIds.size();
    }

    private List<RecheckJob> recheck(Long teamId, Long ruleId) {
        List<RecheckJob> jobs = new ArrayList<>();
        for (Long projectId : teamRuleRepository.projectsToRecheck(teamId)) {
            jobs.add(new RecheckJob(projectId, queue(projectId, ruleId).getId()));
        }
        return jobs;
    }

    private AiJob queue(Long projectId, Long ruleId) {
        AiJob job = aiJobRepository.save(AiJob.queue(projectId, AiJobKind.RULE_RECHECK, ruleId));
        eventPublisher.publishEvent(new RuleRecheckRequested(job.getId()));
        return job;
    }

    // 위반 이슈 담당자마다 한 번 (담당자가 없으면 건너뜀)
    private void notifyChanged(Rule rule, String content, String change) {
        Map<Long, List<Long>> issuesByAssignee = new LinkedHashMap<>();
        for (OpenViolation violation : teamRuleRepository.openViolations(rule.ruleId())) {
            if (violation.assigneeId() != null) {
                issuesByAssignee.computeIfAbsent(violation.assigneeId(), id -> new ArrayList<>()).add(violation.issueId());
            }
        }
        issuesByAssignee.forEach((assigneeId, issueIds) -> notificationRepository.save(assigneeId, rule.teamId(),
                "RULE_CHANGED", Map.of("ruleId", rule.ruleId(), "content", content, "change", change,
                        "issueIds", issueIds)));
    }

    // 같은 팀 · 삭제 안 된 규칙 중 공백을 정리한 문장이 같으면 409
    private void requireNotDuplicate(Long teamId, String content, Long exceptRuleId) {
        teamRuleRepository.lockTeam(teamId);
        if (teamRuleRepository.existsSameContent(teamId, normalize(content), exceptRuleId)) {
            throw new BusinessException(ErrorCode.RULE_409_DUPLICATE);
        }
    }

    // 앞뒤 공백을 지우고 연속 공백(줄바꿈 포함)을 한 칸으로
    static String normalize(String content) {
        return content.strip().replaceAll("\\s+", " ");
    }

    private static String content(String value) {
        String content = value == null ? "" : value.strip();
        if (content.isEmpty()) {
            throw invalid("규칙 문장을 입력해 주세요.");
        }
        if (content.length() > CONTENT_LIMIT) {
            throw invalid("규칙 문장은 %d자까지 쓸 수 있습니다.".formatted(CONTENT_LIMIT));
        }
        return content;
    }

    private static String category(String value) {
        if (!CATEGORIES.contains(value)) {
            throw invalid("category는 TEAM / LEGAL 중에서 보내 주세요.");
        }
        return value;
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.COMMON_400_VALIDATION, message);
    }

    private static BusinessException cannotRecheck() {
        return new BusinessException(ErrorCode.RULE_404_NOT_FOUND, "꺼졌거나 삭제된 규칙은 다시 검사할 수 없습니다.");
    }
}
