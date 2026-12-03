package com.plint.domain.issue.service;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.issue.dto.MyOpinionRequestResponse;
import com.plint.domain.issue.dto.OpinionRequestCreateRequest;
import com.plint.domain.issue.dto.OpinionRequestCreateResponse;
import com.plint.domain.issue.dto.OpinionWriteResponse;
import com.plint.domain.issue.repository.IssueQueryRepository;
import com.plint.domain.issue.repository.IssueQueryRepository.Detail;
import com.plint.domain.notification.repository.NotificationRepository;
import com.plint.global.auth.TeamPermission;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.global.util.KstTime;

/**
 * 의견 요청 보내기 (ISS-07) · 나에게 온 요청 (ISS-08) · 의견 보내기 (ISS-09) · 의견 수정 (ISS-11).
 * 의견 요청은 관리자가, 의견은 요청받은 사람만. 결정된 이슈에는 모두 못 함
 */
@Service
@RequiredArgsConstructor
public class OpinionService {

    private static final Set<String> OPEN = Set.of("DISCUSSION", "REQUESTING", "HELD");

    private final IssueQueryRepository issueQueryRepository;
    private final TeamPermission teamPermission;
    private final NotificationRepository notificationRepository;
    private final JdbcClient jdbcClient;

    /**
     * 받는 사람마다 빈 의견을 만들고 이슈를 의견 요청 중으로, 받는 사람에게 알림
     */
    @Transactional
    public OpinionRequestCreateResponse request(Long userId, Long issueId, OpinionRequestCreateRequest request) {
        Detail issue = lockedIssue(issueId);
        teamPermission.requireAdmin(userId, issue.teamId());
        requireOpen(issue);
        if (request.userIds() == null || request.userIds().isEmpty()) {
            throw invalid("의견을 요청할 팀원을 최소 1명 이상 선택해 주세요.");
        }
        if (request.userIds().contains(null)) {
            throw invalid("받는 사람 id가 비어 있습니다.");
        }
        List<Long> userIds = List.copyOf(new LinkedHashSet<>(request.userIds()));
        if (userIds.contains(userId)) {
            throw invalid("나에게는 의견을 요청할 수 없습니다.");
        }
        int members = jdbcClient.sql("""
                        SELECT COUNT(*) FROM team_members WHERE team_id = :teamId AND user_id IN (:ids) AND status = 'ACTIVE'
                        """)
                .param("teamId", issue.teamId())
                .param("ids", userIds)
                .query(Integer.class)
                .single();
        if (members != userIds.size()) {
            throw invalid("선택한 팀원이 더 이상 프로젝트에 참여하지 않습니다.");
        }
        String content = request.content() == null ? "" : request.content().trim();
        if (content.isEmpty()) {
            throw invalid("물어볼 내용을 입력해 주세요.");
        }
        LocalDate deadline = request.deadline();
        if (deadline != null && deadline.isBefore(LocalDate.now(KstTime.ZONE))) {
            throw invalid("답 기한은 오늘 이후로 정해 주세요.");
        }
        if (deadline != null && issue.deadline() != null && deadline.isAfter(issue.deadline())) {
            throw invalid("답 기한은 이슈 결정 기한(" + issue.deadline() + ")보다 늦을 수 없습니다.");
        }

        Long requestId = jdbcClient.sql("""
                        INSERT INTO opinion_requests (issue_id, requested_by, content, deadline, created_at)
                        VALUES (:issueId, :userId, :content, :deadline, now()) RETURNING opinion_request_id
                        """)
                .param("issueId", issueId)
                .param("userId", userId)
                .param("content", content)
                .param("deadline", deadline)
                .query(Long.class)
                .single();
        List<Long> opinionIds = new ArrayList<>();
        for (Long to : userIds) {
            opinionIds.add(jdbcClient.sql("""
                            INSERT INTO opinions (opinion_request_id, user_id) VALUES (:requestId, :userId) RETURNING opinion_id
                            """)
                    .param("requestId", requestId)
                    .param("userId", to)
                    .query(Long.class)
                    .single());
            notificationRepository.save(to, issue.teamId(), "OPINION_REQUESTED", payload(issue));
        }
        jdbcClient.sql("UPDATE issues SET status = 'REQUESTING', updated_at = now() WHERE issue_id = :issueId")
                .param("issueId", issueId)
                .update();
        return new OpinionRequestCreateResponse(requestId, opinionIds, "REQUESTING");
    }

    /**
     * 결정 전 이슈의 요청만. 아직 안 쓴 것 먼저, 그다음 답 기한이 가까운 순
     *
     * @param answered null이면 전부, false면 아직 안 쓴 것만, true면 쓴 것만
     */
    @Transactional(readOnly = true)
    public List<MyOpinionRequestResponse> mine(Long userId, Long projectId, Boolean answered) {
        if (projectId == null) {
            throw invalid("projectId가 필요합니다.");
        }
        teamPermission.requireProjectMember(userId, projectId);
        return jdbcClient.sql("""
                        SELECT o.opinion_id, i.issue_id, i.issue_no, i.title, rb.name AS requester, req.content,
                               req.deadline, o.answered_at IS NOT NULL AS answered
                        FROM opinions o
                        JOIN opinion_requests req ON req.opinion_request_id = o.opinion_request_id
                        JOIN issues i ON i.issue_id = req.issue_id
                        JOIN users rb ON rb.user_id = req.requested_by
                        WHERE o.user_id = :userId AND i.project_id = :projectId
                          AND i.status IN ('DISCUSSION', 'REQUESTING', 'HELD')
                          AND (CAST(:answered AS boolean) IS NULL OR (o.answered_at IS NOT NULL) = CAST(:answered AS boolean))
                        ORDER BY o.answered_at IS NOT NULL, req.deadline NULLS LAST, o.opinion_id DESC
                        """)
                .param("userId", userId)
                .param("projectId", projectId)
                .param("answered", answered)
                .query((rs, rowNum) -> new MyOpinionRequestResponse(rs.getLong("opinion_id"), rs.getLong("issue_id"),
                        "I-%02d".formatted(rs.getInt("issue_no")), rs.getString("title"), rs.getString("requester"),
                        rs.getString("content"),
                        rs.getDate("deadline") == null ? null : rs.getDate("deadline").toLocalDate(),
                        rs.getBoolean("answered")))
                .list();
    }

    /**
     * 요청받을 때 만들어진 내 의견에 내용을 채움 (여러 번 요청받았으면 가장 최근 것). 답 기한이 지나도 쓸 수 있음
     */
    @Transactional
    public OpinionWriteResponse answer(Long userId, Long issueId, String body) {
        Detail issue = lockedIssue(issueId);
        teamPermission.requireMember(userId, issue.teamId());
        String text = body(body);
        record Mine(Long opinionId, LocalDateTime answeredAt, Long requestedBy) {
        }
        List<Mine> mine = jdbcClient.sql("""
                        SELECT o.opinion_id, o.answered_at, req.requested_by FROM opinions o
                        JOIN opinion_requests req ON req.opinion_request_id = o.opinion_request_id
                        WHERE req.issue_id = :issueId AND o.user_id = :userId
                        ORDER BY o.opinion_request_id DESC
                        """)
                .param("issueId", issueId)
                .param("userId", userId)
                .query((rs, rowNum) -> {
                    Timestamp answeredAt = rs.getTimestamp("answered_at");
                    return new Mine(rs.getLong("opinion_id"), answeredAt == null ? null : answeredAt.toLocalDateTime(),
                            rs.getLong("requested_by"));
                })
                .list();
        if (mine.isEmpty()) {
            throw new BusinessException(ErrorCode.ISSUE_403_NOT_REQUESTED);
        }
        requireOpen(issue);
        Mine pending = mine.stream().filter(opinion -> opinion.answeredAt() == null).findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.ISSUE_409_ALREADY_ANSWERED));

        LocalDateTime answeredAt = save(pending.opinionId(), text);
        if (!pending.requestedBy().equals(userId)) {
            notificationRepository.save(pending.requestedBy(), issue.teamId(), "OPINION_ANSWERED", payload(issue));
        }
        return new OpinionWriteResponse(pending.opinionId(), KstTime.toOffset(answeredAt));
    }

    /**
     * 내가 쓴 의견만, 이슈가 결정되기 전까지
     */
    @Transactional
    public OpinionWriteResponse edit(Long userId, Long opinionId, String body) {
        record Owner(Long userId, Long issueId, boolean answered) {
        }
        Owner owner = jdbcClient.sql("""
                        SELECT o.user_id, req.issue_id, o.answered_at IS NOT NULL AS answered FROM opinions o
                        JOIN opinion_requests req ON req.opinion_request_id = o.opinion_request_id
                        WHERE o.opinion_id = :id
                        """)
                .param("id", opinionId)
                .query((rs, rowNum) -> new Owner(rs.getLong("user_id"), rs.getLong("issue_id"), rs.getBoolean("answered")))
                .optional()
                .orElseThrow(() -> new BusinessException(ErrorCode.OPINION_404_NOT_FOUND));
        if (!owner.userId().equals(userId)) {
            throw new BusinessException(ErrorCode.COMMON_403_FORBIDDEN, "내 의견만 고칠 수 있습니다.");
        }
        String text = body(body);
        Detail issue = lockedIssue(owner.issueId());
        // 팀을 나가면 예전에 쓴 의견도 못 고침
        teamPermission.requireMember(userId, issue.teamId());
        if (!OPEN.contains(issue.status())) {
            throw new BusinessException(ErrorCode.ISSUE_409_ALREADY_DECIDED,
                    "이미 관리자의 결정이 완료되어 의견을 수정할 수 없습니다.");
        }
        if (!owner.answered()) {
            throw invalid("아직 보내지 않은 의견입니다. 의견 보내기로 써 주세요.");
        }
        return new OpinionWriteResponse(opinionId, KstTime.toOffset(saveEdit(opinionId, text)));
    }

    private LocalDateTime save(Long opinionId, String body) {
        return jdbcClient.sql("""
                        UPDATE opinions SET body = :body, answered_at = now() WHERE opinion_id = :id RETURNING answered_at
                        """)
                .param("body", body)
                .param("id", opinionId)
                .query(Timestamp.class)
                .single()
                .toLocalDateTime();
    }

    // 고친 의견: 처음 답한 시각은 두고 고친 시각만 남김 (다른 팀원에게 "수정됨"으로 보임)
    private LocalDateTime saveEdit(Long opinionId, String body) {
        return jdbcClient.sql("""
                        UPDATE opinions SET body = :body, edited_at = now() WHERE opinion_id = :id RETURNING edited_at
                        """)
                .param("body", body)
                .param("id", opinionId)
                .query(Timestamp.class)
                .single()
                .toLocalDateTime();
    }

    // 결정과 동시에 들어와도 엇갈리지 않게 이슈를 잠그고 확인
    private Detail lockedIssue(Long issueId) {
        jdbcClient.sql("SELECT issue_id FROM issues WHERE issue_id = :id FOR UPDATE")
                .param("id", issueId)
                .query(Long.class)
                .optional()
                .orElseThrow(() -> new BusinessException(ErrorCode.ISSUE_404_NOT_FOUND));
        return issueQueryRepository.detail(issueId).orElseThrow();
    }

    private static void requireOpen(Detail issue) {
        if (!OPEN.contains(issue.status())) {
            throw new BusinessException(ErrorCode.ISSUE_409_ALREADY_DECIDED);
        }
    }

    private static String body(String body) {
        String text = body == null ? "" : body.trim();
        if (text.isEmpty()) {
            throw invalid("의견을 입력해 주세요.");
        }
        return text;
    }

    private static Map<String, Object> payload(Detail issue) {
        return Map.of("issueId", issue.issueId(), "label", "I-%02d".formatted(issue.issueNo()), "title", issue.title(),
                "projectId", issue.projectId());
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.COMMON_400_VALIDATION, message);
    }
}
