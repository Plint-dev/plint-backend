package com.plint.domain.issue.service;

import java.sql.Array;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.issue.dto.OpinionCandidatesResponse;
import com.plint.domain.issue.dto.OpinionCandidatesResponse.Candidate;
import com.plint.domain.issue.repository.IssueQueryRepository;
import com.plint.domain.issue.repository.IssueQueryRepository.Detail;
import com.plint.global.auth.TeamPermission;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;

/**
 * 의견 요청 대상 추천 (ISS-06). 관리자 본인을 뺀 팀 활성 멤버를 추천 / 나머지로 나눔.
 * 추천 = 이슈 분야(걸린 요구사항 분야, 없으면 이슈 타입)가 겹치는 멤버.
 * 그런 사람이 없으면 이슈 타입에 맞는 직무의 멤버
 */
@Service
@RequiredArgsConstructor
public class OpinionCandidateService {

    private static final Set<String> OPEN = Set.of("DISCUSSION", "REQUESTING", "HELD");

    private final IssueQueryRepository issueQueryRepository;
    private final TeamPermission teamPermission;
    private final JdbcClient jdbcClient;

    /**
     * 각 목록은 아직 답 안 한 사람 → 요청 안 받은 사람 먼저, 그다음 이름 순
     *
     * @param q 이름 검색 (비우면 전부)
     */
    @Transactional(readOnly = true)
    public OpinionCandidatesResponse candidates(Long userId, Long issueId, String q) {
        Detail issue = issueQueryRepository.detail(issueId)
                .orElseThrow(() -> new BusinessException(ErrorCode.ISSUE_404_NOT_FOUND));
        teamPermission.requireAdmin(userId, issue.teamId());
        if (!OPEN.contains(issue.status())) {
            throw new BusinessException(ErrorCode.ISSUE_409_ALREADY_DECIDED);
        }

        String keyword = q == null || q.isBlank() ? null : "%" + escapeLike(q.trim()) + "%";
        List<Candidate> all = jdbcClient.sql("""
                        SELECT tm.user_id, u.name, tm.fields,
                               ARRAY(SELECT j.job FROM team_member_jobs j WHERE j.team_member_id = tm.team_member_id
                                     ORDER BY j.job) AS jobs,
                               EXISTS (SELECT 1 FROM opinions o
                                       JOIN opinion_requests req ON req.opinion_request_id = o.opinion_request_id
                                       WHERE req.issue_id = :issueId AND o.user_id = tm.user_id) AS requested,
                               EXISTS (SELECT 1 FROM opinions o
                                       JOIN opinion_requests req ON req.opinion_request_id = o.opinion_request_id
                                       WHERE req.issue_id = :issueId AND o.user_id = tm.user_id
                                         AND o.answered_at IS NOT NULL) AS answered
                        FROM team_members tm JOIN users u ON u.user_id = tm.user_id
                        WHERE tm.team_id = :teamId AND tm.status = 'ACTIVE' AND tm.user_id <> :userId
                          AND (CAST(:keyword AS text) IS NULL OR u.name ILIKE CAST(:keyword AS text) ESCAPE '\\')
                        """)
                .param("issueId", issueId)
                .param("teamId", issue.teamId())
                .param("userId", userId)
                .param("keyword", keyword)
                .query((rs, rowNum) -> new Candidate(rs.getLong("user_id"), rs.getString("name"),
                        strings(rs.getArray("jobs")), strings(rs.getArray("fields")),
                        rs.getBoolean("requested"), rs.getBoolean("answered")))
                .list();

        Set<String> fields = issueFields(issueId, issue.issueType());
        List<Candidate> recommended = all.stream()
                .filter(candidate -> !Collections.disjoint(candidate.fields(), fields))
                .toList();
        if (recommended.isEmpty()) {
            Set<String> jobs = jobsFor(issue.issueType());
            recommended = all.stream()
                    .filter(candidate -> !Collections.disjoint(candidate.jobs(), jobs))
                    .toList();
        }
        List<Candidate> members = new ArrayList<>(all);
        members.removeAll(recommended);
        return new OpinionCandidatesResponse(sorted(recommended), sorted(members));
    }

    // 걸린 요구사항 분야를 합친 것. 요구사항이 없거나 분야가 비어 있으면 이슈 타입으로
    private Set<String> issueFields(Long issueId, String issueType) {
        Set<String> fields = new HashSet<>(jdbcClient.sql("""
                        SELECT DISTINCT unnest(r.fields) FROM issue_requirements ir
                        JOIN requirements r ON r.requirement_id = ir.requirement_id
                        WHERE ir.issue_id = :issueId
                        """)
                .param("issueId", issueId)
                .query(String.class)
                .list());
        if (!fields.isEmpty()) {
            return fields;
        }
        return switch (issueType) {
            case "POLICY" -> Set.of("POLICY");
            case "DESIGN" -> Set.of("UX");
            case "DEV" -> Set.of("TECH");
            default -> Set.of();
        };
    }

    private static Set<String> jobsFor(String issueType) {
        return switch (issueType) {
            case "PLANNING", "POLICY" -> Set.of("PLANNER");
            case "DESIGN" -> Set.of("DESIGN");
            case "DEV" -> Set.of("FRONTEND", "BACKEND");
            case "QA" -> Set.of("QA");
            default -> Set.of();
        };
    }

    private static List<Candidate> sorted(List<Candidate> candidates) {
        return candidates.stream()
                .sorted(Comparator.comparing(Candidate::answered)
                        .thenComparing(Candidate::alreadyRequested)
                        .thenComparing(Candidate::name)
                        .thenComparing(Candidate::userId))
                .toList();
    }

    private static List<String> strings(Array array) throws SQLException {
        return array == null ? List.of() : Arrays.asList((String[]) array.getArray());
    }

    private static String escapeLike(String text) {
        return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
