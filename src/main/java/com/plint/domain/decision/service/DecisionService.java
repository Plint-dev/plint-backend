package com.plint.domain.decision.service;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.decision.dto.DecisionRequest;
import com.plint.domain.decision.dto.DecisionResponse;
import com.plint.domain.issue.repository.IssueQueryRepository;
import com.plint.domain.issue.repository.IssueQueryRepository.Detail;
import com.plint.domain.issue.repository.IssueQueryRepository.LinkedRequirement;
import com.plint.domain.notification.repository.NotificationRepository;
import com.plint.global.auth.Job;
import com.plint.global.auth.TeamMembership;
import com.plint.global.auth.TeamPermission;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;

/**
 * 이슈 결정 (ISS-10). 요구사항이 걸린 이슈는 관리자 기획자만, 안 걸린 이슈는 관리자 누구나.
 * 보류한 이슈는 다시 결정할 수 있고 결정 내용을 덮어씀.
 * 수정안은 저장만 하고, 원문 반영 · 작은 버전 · 재검증 · 태스크 갱신안은 그 기능에서 이어서 함
 */
@Service
@RequiredArgsConstructor
public class DecisionService {

    private static final Set<String> OPEN = Set.of("DISCUSSION", "REQUESTING", "HELD");
    private static final Set<String> RESULTS = Set.of("APPROVED", "REJECTED", "HELD");
    private static final Map<String, String> RESULT_NAMES = Map.of("APPROVED", "승인", "REJECTED", "반려", "HELD", "보류");

    private final IssueQueryRepository issueQueryRepository;
    private final TeamPermission teamPermission;
    private final NotificationRepository notificationRepository;
    private final JdbcClient jdbcClient;

    @Transactional
    public DecisionResponse decide(Long userId, Long issueId, DecisionRequest request) {
        Detail issue = lockedIssue(issueId);
        List<LinkedRequirement> requirements = issueQueryRepository.requirements(issueId);
        requireDecider(userId, issue.teamId(), !requirements.isEmpty());
        if (!OPEN.contains(issue.status())) {
            throw new BusinessException(ErrorCode.ISSUE_409_ALREADY_DECIDED);
        }
        if (request == null || request.result() == null || !RESULTS.contains(request.result())) {
            throw invalid("result는 APPROVED / REJECTED / HELD 중에서 보내 주세요.");
        }
        String result = request.result();
        String reason = request.reason() == null ? "" : request.reason().trim();
        if (reason.isEmpty()) {
            throw invalid("결정 사유를 입력해 주세요.");
        }
        if (request.optionId() != null && jdbcClient
                .sql("SELECT 1 FROM issue_options WHERE issue_option_id = :id AND issue_id = :issueId")
                .param("id", request.optionId())
                .param("issueId", issueId)
                .query(Integer.class).list().isEmpty()) {
            throw invalid("이 이슈의 참고 선택지가 아닙니다.");
        }
        List<Change> changes = changes(result, request.changes(), requirements);

        Long decisionId = save(issueId, userId, result, reason, request.optionId());
        jdbcClient.sql("DELETE FROM decision_changes WHERE decision_id = :id").param("id", decisionId).update();
        for (Change change : changes) {
            jdbcClient.sql("""
                            INSERT INTO decision_changes (decision_id, requirement_id, before_text, after_text)
                            VALUES (:decisionId, :requirementId, :before, :after)
                            """)
                    .param("decisionId", decisionId)
                    .param("requirementId", change.requirementId())
                    .param("before", change.beforeText())
                    .param("after", change.afterText())
                    .update();
        }
        jdbcClient.sql("UPDATE issues SET status = :status, updated_at = now() WHERE issue_id = :issueId")
                .param("status", result)
                .param("issueId", issueId)
                .update();
        notifyDone(issue, userId, result, changes);
        return new DecisionResponse(decisionId, result, null, null, null);
    }

    private record Change(Long requirementId, String beforeText, String afterText) {
    }

    private void requireDecider(Long userId, Long teamId, boolean hasRequirements) {
        TeamMembership membership = teamPermission.requireMember(userId, teamId);
        if (!membership.isAdmin()) {
            throw new BusinessException(ErrorCode.ISSUE_403_CANNOT_DECIDE,
                    "이슈 결정 권한이 없습니다. 관리자에게 결정을 요청해 주세요.");
        }
        if (hasRequirements && !membership.hasJob(Job.PLANNER)) {
            throw new BusinessException(ErrorCode.ISSUE_403_CANNOT_DECIDE,
                    "요구사항이 걸린 이슈는 관리자 기획자만 결정할 수 있습니다.");
        }
    }

    /**
     * 승인 + 요구사항이 걸린 이슈는 수정안 필수. 걸린 요구사항만, 한 번씩, 바꾼 문장이 있어야 함
     */
    private List<Change> changes(String result, List<DecisionRequest.Change> requested,
                                 List<LinkedRequirement> requirements) {
        List<DecisionRequest.Change> given = requested == null ? List.of() : requested;
        if (!"APPROVED".equals(result)) {
            if (!given.isEmpty()) {
                throw invalid("수정안은 승인할 때만 보낼 수 있습니다.");
            }
            return List.of();
        }
        if (requirements.isEmpty()) {
            if (!given.isEmpty()) {
                throw invalid("요구사항이 걸리지 않은 이슈에는 수정안을 보낼 수 없습니다.");
            }
            return List.of();
        }
        requireNotDeleted(requirements);
        if (given.isEmpty()) {
            throw invalid("승인하려면 바꿀 문장(수정안)을 보내 주세요.");
        }
        Map<Long, LinkedRequirement> linked = new HashMap<>();
        requirements.forEach(requirement -> linked.put(requirement.requirementId(), requirement));
        Map<Long, Change> changes = new LinkedHashMap<>();
        for (DecisionRequest.Change change : given) {
            if (change == null || change.requirementId() == null) {
                throw invalid("수정안의 요구사항 id를 보내 주세요.");
            }
            LinkedRequirement requirement = linked.get(change.requirementId());
            if (requirement == null) {
                throw invalid("이 이슈에 걸린 요구사항만 고칠 수 있습니다.");
            }
            if (changes.containsKey(change.requirementId())) {
                throw invalid("같은 요구사항의 수정안이 두 번 들어 있습니다.");
            }
            String after = change.afterText() == null ? "" : change.afterText().trim();
            if (after.isEmpty()) {
                throw invalid("바꾼 문장을 입력해 주세요.");
            }
            if (after.equals(requirement.text() == null ? null : requirement.text().trim())) {
                throw invalid("R-%02d 문장이 바뀌지 않았습니다. 바꾼 문장을 고쳐 주세요.".formatted(requirement.reqNo()));
            }
            changes.put(change.requirementId(), new Change(change.requirementId(), requirement.text(), after));
        }
        return List.copyOf(changes.values());
    }

    private void requireNotDeleted(List<LinkedRequirement> requirements) {
        List<Integer> deleted = jdbcClient.sql("""
                        SELECT req_no FROM requirements
                        WHERE requirement_id IN (:ids) AND deleted_in_version_id IS NOT NULL ORDER BY req_no
                        """)
                .param("ids", requirements.stream().map(LinkedRequirement::requirementId).toList())
                .query(Integer.class)
                .list();
        if (!deleted.isEmpty()) {
            throw invalid("연결된 R-%02d 요구사항이 삭제되어 승인할 수 없습니다. 요구사항 검토를 먼저 진행해 주세요."
                    .formatted(deleted.getFirst()));
        }
    }

    // 보류했던 이슈는 결정 한 줄을 덮어씀 (이슈마다 결정은 하나)
    private Long save(Long issueId, Long userId, String result, String reason, Long optionId) {
        Optional<Long> existing = jdbcClient.sql("SELECT decision_id FROM decisions WHERE issue_id = :issueId")
                .param("issueId", issueId)
                .query(Long.class)
                .optional();
        if (existing.isPresent()) {
            jdbcClient.sql("""
                            UPDATE decisions SET result = :result, reason = :reason, issue_option_id = :optionId,
                                                 decided_by = :userId, decided_at = now()
                            WHERE decision_id = :id
                            """)
                    .param("result", result)
                    .param("reason", reason)
                    .param("optionId", optionId)
                    .param("userId", userId)
                    .param("id", existing.get())
                    .update();
            return existing.get();
        }
        return jdbcClient.sql("""
                        INSERT INTO decisions (issue_id, result, reason, issue_option_id, decided_by, decided_at)
                        VALUES (:issueId, :result, :reason, :optionId, :userId, now()) RETURNING decision_id
                        """)
                .param("issueId", issueId)
                .param("result", result)
                .param("reason", reason)
                .param("optionId", optionId)
                .param("userId", userId)
                .query(Long.class)
                .single();
    }

    /**
     * 의견을 낸 사람과 이슈를 올린 사람에게 (결정한 본인 빼고)
     */
    private void notifyDone(Detail issue, Long deciderId, String result, List<Change> changes) {
        Set<Long> to = new LinkedHashSet<>(jdbcClient.sql("""
                        SELECT DISTINCT o.user_id FROM opinions o
                        JOIN opinion_requests req ON req.opinion_request_id = o.opinion_request_id
                        WHERE req.issue_id = :issueId AND o.answered_at IS NOT NULL
                        """)
                .param("issueId", issue.issueId())
                .query(Long.class)
                .list());
        if (issue.requesterId() != null) {
            to.add(issue.requesterId());
        }
        to.remove(deciderId);
        String label = "I-%02d".formatted(issue.issueNo());
        String text = changes.isEmpty()
                ? "%s 이슈를 %s했어요".formatted(issue.title(), RESULT_NAMES.get(result))
                : changes.getFirst().afterText();
        Map<String, Object> payload = Map.of("issueId", issue.issueId(), "label", label, "title", issue.title(),
                "projectId", issue.projectId(), "result", result, "text", text);
        to.forEach(userId -> notificationRepository.save(userId, issue.teamId(), "DECISION_DONE", payload));
    }

    // 의견 쓰기 · 다른 관리자의 결정과 엇갈리지 않게 이슈를 잠그고 확인
    private Detail lockedIssue(Long issueId) {
        jdbcClient.sql("SELECT issue_id FROM issues WHERE issue_id = :id FOR UPDATE")
                .param("id", issueId)
                .query(Long.class)
                .optional()
                .orElseThrow(() -> new BusinessException(ErrorCode.ISSUE_404_NOT_FOUND));
        return issueQueryRepository.detail(issueId).orElseThrow();
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.COMMON_400_VALIDATION, message);
    }
}
