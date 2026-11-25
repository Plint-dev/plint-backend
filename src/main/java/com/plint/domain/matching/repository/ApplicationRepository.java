package com.plint.domain.matching.repository;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.matching.dto.ApplicationDetailResponse.Note;
import com.plint.domain.matching.dto.InterviewSlotResponse;
import com.plint.global.util.KstTime;

/**
 * 지원서 · 지원자 메모 · 면접 시간 읽기 · 쓰기
 */
@Repository
@RequiredArgsConstructor
public class ApplicationRepository {

    private static final String SELECT_APPLICATION = """
            SELECT a.application_id, a.job_post_role_id, a.applicant_id, a.status, a.profile_snapshot::text AS snapshot,
                   a.answers::text AS answers, a.consent_at, a.created_at, r.role, r.job_post_id, p.team_id,
                   p.has_interview, p.status AS post_status, p.questions::text AS questions, p.title AS post_title, t.name AS team_name
            FROM applications a
            JOIN job_post_roles r ON r.job_post_role_id = a.job_post_role_id
            JOIN job_posts p ON p.job_post_id = r.job_post_id
            JOIN teams t ON t.team_id = p.team_id
            """;

    private final JdbcClient jdbcClient;
    private final ObjectMapper objectMapper;

    /**
     * @param snapshot  지원 시점 프로필 (name · email · roles · skills · availableHours · workType · portfolioUrl · githubUrl)
     * @param answers   index(1부터) → 답변
     * @param consentAt 제출 시각 겸 동의 시각 (임시 저장이면 null)
     */
    public record Application(Long applicationId, Long postRoleId, Long applicantId, String status,
                              Map<String, Object> snapshot, Map<Integer, String> answers, LocalDateTime consentAt,
                              LocalDateTime createdAt, String role, Long postId, Long teamId, boolean hasInterview,
                              String postStatus, List<String> questions, String teamName,
                              String postTitle) {
    }

    public Optional<Application> find(Long applicationId) {
        return jdbcClient.sql(SELECT_APPLICATION + " WHERE a.application_id = :id")
                .param("id", applicationId)
                .query((rs, rowNum) -> application(rs))
                .optional();
    }

    public Optional<Application> findForUpdate(Long applicationId) {
        jdbcClient.sql("SELECT application_id FROM applications WHERE application_id = :id FOR UPDATE")
                .param("id", applicationId)
                .query(Long.class)
                .optional();
        return find(applicationId);
    }

    public Optional<Application> findByRoleAndApplicant(Long postRoleId, Long applicantId) {
        return jdbcClient.sql(SELECT_APPLICATION + " WHERE a.job_post_role_id = :roleId AND a.applicant_id = :userId")
                .param("roleId", postRoleId)
                .param("userId", applicantId)
                .query((rs, rowNum) -> application(rs))
                .optional();
    }

    /**
     * 내 지원서 (최근 순)
     */
    public List<Application> findByApplicant(Long applicantId) {
        return jdbcClient.sql(SELECT_APPLICATION + " WHERE a.applicant_id = :userId ORDER BY a.created_at DESC, a.application_id DESC")
                .param("userId", applicantId)
                .query((rs, rowNum) -> application(rs))
                .list();
    }

    /**
     * 공고의 제출된 지원서 (임시 저장 · 지원 취소 제외, 먼저 낸 순)
     */
    public List<Application> findSubmittedByPost(Long postId) {
        return jdbcClient.sql(SELECT_APPLICATION + """
                         WHERE r.job_post_id = :postId AND a.status NOT IN ('DRAFT', 'CANCELED')
                        ORDER BY a.consent_at, a.application_id
                        """)
                .param("postId", postId)
                .query((rs, rowNum) -> application(rs))
                .list();
    }

    public Long insert(Long postRoleId, Long applicantId, String status, Map<String, Object> snapshot,
                       Map<Integer, String> answers, boolean consent) {
        return jdbcClient.sql("""
                        INSERT INTO applications (job_post_role_id, applicant_id, status, profile_snapshot, answers,
                                                  consent_at, created_at)
                        VALUES (:roleId, :userId, :status, CAST(:snapshot AS jsonb), CAST(:answers AS jsonb),
                                CASE WHEN :consent THEN now() END, now())
                        RETURNING application_id
                        """)
                .param("roleId", postRoleId)
                .param("userId", applicantId)
                .param("status", status)
                .param("snapshot", objectMapper.writeValueAsString(snapshot))
                .param("answers", objectMapper.writeValueAsString(answers))
                .param("consent", consent)
                .query(Long.class)
                .single();
    }

    public void updateDraft(Long applicationId, String status, Map<String, Object> snapshot,
                            Map<Integer, String> answers, boolean consent) {
        jdbcClient.sql("""
                        UPDATE applications SET status = :status, profile_snapshot = CAST(:snapshot AS jsonb),
                                                answers = CAST(:answers AS jsonb), purge_after = NULL,
                                                consent_at = CASE WHEN :consent THEN now() ELSE consent_at END
                        WHERE application_id = :id
                        """)
                .param("status", status)
                .param("snapshot", objectMapper.writeValueAsString(snapshot))
                .param("answers", objectMapper.writeValueAsString(answers))
                .param("consent", consent)
                .param("id", applicationId)
                .update();
    }

    /**
     * @param purgeAfter 삭제 예정일 (null이면 그대로)
     */
    public void updateStatus(Long applicationId, String status, LocalDate purgeAfter) {
        jdbcClient.sql("""
                        UPDATE applications SET status = :status, purge_after = COALESCE(:purgeAfter, purge_after)
                        WHERE application_id = :id
                        """)
                .param("status", status)
                .param("purgeAfter", purgeAfter)
                .param("id", applicationId)
                .update();
    }

    /**
     * 지원을 취소하면 아직 안 고른 면접 시간은 닫음
     */
    public void expireOpenSlots(Long applicationId) {
        jdbcClient.sql("UPDATE interview_slots SET status = 'EXPIRED' WHERE application_id = :id AND status = 'OPEN'")
                .param("id", applicationId)
                .update();
    }

    public void delete(Long applicationId) {
        jdbcClient.sql("DELETE FROM applications WHERE application_id = :id").param("id", applicationId).update();
    }

    /**
     * 공고를 마감하면 합격하지 않은 지원서의 삭제 예정일을 정함 (이미 정해진 날이 더 늦으면 그대로)
     */
    public void schedulePurgeForClosedPost(Long postId, LocalDate purgeAfter) {
        jdbcClient.sql("""
                        UPDATE applications SET purge_after = GREATEST(COALESCE(purge_after, :purgeAfter), :purgeAfter)
                        WHERE status <> 'ACCEPTED'
                          AND job_post_role_id IN (SELECT job_post_role_id FROM job_post_roles WHERE job_post_id = :postId)
                        """)
                .param("purgeAfter", purgeAfter)
                .param("postId", postId)
                .update();
    }

    /**
     * 삭제 예정일이 지난 지원서 삭제 (메모 · 면접 시간은 함께 삭제)
     */
    public int purge(LocalDate today) {
        return jdbcClient.sql("DELETE FROM applications WHERE purge_after <= :today")
                .param("today", today)
                .update();
    }

    public Long insertNote(Long applicationId, Long authorId, String body) {
        return jdbcClient.sql("""
                        INSERT INTO application_notes (application_id, author_id, body, created_at)
                        VALUES (:id, :authorId, :body, now()) RETURNING application_note_id
                        """)
                .param("id", applicationId)
                .param("authorId", authorId)
                .param("body", body)
                .query(Long.class)
                .single();
    }

    public List<Note> notes(Long applicationId) {
        return jdbcClient.sql("""
                        SELECT n.application_note_id, u.name, n.body, n.created_at
                        FROM application_notes n JOIN users u ON u.user_id = n.author_id
                        WHERE n.application_id = :id ORDER BY n.created_at, n.application_note_id
                        """)
                .param("id", applicationId)
                .query((rs, rowNum) -> new Note(rs.getLong("application_note_id"), rs.getString("name"),
                        rs.getString("body"), KstTime.toOffset(rs.getTimestamp("created_at").toLocalDateTime())))
                .list();
    }

    /**
     * 열린 · 확정된 면접 시간 (시작 순)
     */
    public List<InterviewSlotResponse> slots(Long applicationId) {
        return jdbcClient.sql("""
                        SELECT interview_slot_id, start_at, duration_min, mode, location, status FROM interview_slots
                        WHERE application_id = :id AND status IN ('OPEN', 'SELECTED') ORDER BY start_at
                        """)
                .param("id", applicationId)
                .query((rs, rowNum) -> new InterviewSlotResponse(rs.getLong("interview_slot_id"),
                        kst(rs.getObject("start_at", OffsetDateTime.class)), rs.getInt("duration_min"),
                        rs.getString("mode"), rs.getString("location"), rs.getString("status")))
                .list();
    }

    /**
     * 팀 초대 토큰: 이 팀 · 이메일로 보낸, 아직 수락하지 않은 살아 있는 초대
     */
    public Optional<String> openInviteToken(Long teamId, String email) {
        return jdbcClient.sql("""
                        SELECT token FROM team_invites
                        WHERE team_id = :teamId AND email = :email AND status = 'SENT' AND expires_at > now()
                        ORDER BY created_at DESC LIMIT 1
                        """)
                .param("teamId", teamId)
                .param("email", email)
                .query(String.class)
                .optional();
    }

    /**
     * 이 팀에 들어와 있는 멤버인지
     */
    public boolean isJoined(Long teamId, Long userId) {
        return !jdbcClient.sql("""
                        SELECT 1 FROM team_members WHERE team_id = :teamId AND user_id = :userId AND status <> 'REMOVED'
                        """)
                .param("teamId", teamId)
                .param("userId", userId)
                .query(Integer.class)
                .list().isEmpty();
    }

    public Optional<Long> ownerId(Long teamId) {
        return jdbcClient.sql("SELECT user_id FROM team_members WHERE team_id = :teamId AND is_owner AND status = 'ACTIVE'")
                .param("teamId", teamId)
                .query(Long.class)
                .optional();
    }

    static OffsetDateTime kst(OffsetDateTime time) {
        return time == null ? null : time.atZoneSameInstant(KstTime.ZONE).toOffsetDateTime();
    }

    private Application application(java.sql.ResultSet rs) throws java.sql.SQLException {
        String snapshot = rs.getString("snapshot");
        String answers = rs.getString("answers");
        String questions = rs.getString("questions");
        Timestamp consentAt = rs.getTimestamp("consent_at");
        return new Application(rs.getLong("application_id"), rs.getLong("job_post_role_id"),
                rs.getLong("applicant_id"), rs.getString("status"),
                snapshot == null ? Map.of() : objectMapper.readValue(snapshot, new TypeReference<Map<String, Object>>() {
                }),
                answers == null ? Map.of() : objectMapper.readValue(answers, new TypeReference<Map<Integer, String>>() {
                }),
                consentAt == null ? null : consentAt.toLocalDateTime(),
                rs.getTimestamp("created_at").toLocalDateTime(), rs.getString("role"), rs.getLong("job_post_id"),
                rs.getLong("team_id"), rs.getBoolean("has_interview"), rs.getString("post_status"),
                questions == null ? List.of() : objectMapper.readValue(questions, new TypeReference<List<String>>() {
                }),
                rs.getString("team_name"), rs.getString("post_title"));
    }
}
