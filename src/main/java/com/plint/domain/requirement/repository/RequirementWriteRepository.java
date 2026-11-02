package com.plint.domain.requirement.repository;

import java.util.List;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.plint.domain.requirement.service.RequirementExtractor.Extracted;

/**
 * AI가 뽑은 요구사항 저장. 분야 · 우선순위는 AI 추천이라 priority_confirmed = false (화면에서 회색).
 * 문장 임베딩도 같이 저장 (충돌 후보 찾기용)
 */
@Repository
@RequiredArgsConstructor
public class RequirementWriteRepository {

    private final JdbcClient jdbcClient;

    /**
     * 다시 시도할 때 앞선 AI 결과가 남지 않게 이 버전에서 AI가 만든 요구사항을 지우고 새로 저장.
     * 번호(req_no)는 프로젝트 안에서 이어지므로 프로젝트를 잠그고 매김
     *
     * @param embeddings requirements와 같은 순서의 문장 임베딩
     */
    public void replaceAiExtracted(Long projectId, Long versionId, List<Extracted> requirements,
                                   List<float[]> embeddings) {
        if (requirements.size() != embeddings.size()) {
            throw new IllegalArgumentException("요구사항과 임베딩 개수가 다름");
        }
        jdbcClient.sql("SELECT project_id FROM projects WHERE project_id = :projectId FOR UPDATE")
                .param("projectId", projectId)
                .query(Long.class)
                .single();

        List<Long> previous = jdbcClient.sql("""
                        SELECT r.requirement_id FROM requirements r
                        JOIN requirement_revisions rr ON rr.requirement_id = r.requirement_id
                        WHERE rr.document_version_id = :versionId AND r.created_via = 'AI'
                          AND NOT EXISTS (SELECT 1 FROM requirement_revisions other
                                          WHERE other.requirement_id = r.requirement_id
                                            AND other.document_version_id <> :versionId)
                        """)
                .param("versionId", versionId)
                .query(Long.class)
                .list();
        if (!previous.isEmpty()) {
            jdbcClient.sql("DELETE FROM requirement_revisions WHERE requirement_id IN (:ids)")
                    .param("ids", previous).update();
            jdbcClient.sql("DELETE FROM requirements WHERE requirement_id IN (:ids)")
                    .param("ids", previous).update();
        }

        int reqNo = jdbcClient.sql("SELECT COALESCE(MAX(req_no), 0) FROM requirements WHERE project_id = :projectId")
                .param("projectId", projectId)
                .query(Integer.class)
                .single();
        for (int i = 0; i < requirements.size(); i++) {
            Extracted requirement = requirements.get(i);
            Long requirementId = jdbcClient.sql("""
                            INSERT INTO requirements (project_id, req_no, fields, priority, priority_confirmed, created_via, created_at)
                            VALUES (:projectId, :reqNo, :fields, :priority, false, 'AI', now())
                            RETURNING requirement_id
                            """)
                    .param("projectId", projectId)
                    .param("reqNo", ++reqNo)
                    .param("fields", requirement.fields().toArray(String[]::new))
                    .param("priority", requirement.priority())
                    .query(Long.class)
                    .single();
            jdbcClient.sql("""
                            INSERT INTO requirement_revisions
                                (requirement_id, document_version_id, section_title, text, start_offset, end_offset, embedding, created_at)
                            VALUES (:requirementId, :versionId, :sectionTitle, :text, :start, :end,
                                    CAST(:embedding AS vector), now())
                            """)
                    .param("requirementId", requirementId)
                    .param("versionId", versionId)
                    .param("sectionTitle", requirement.sectionTitle())
                    .param("text", requirement.text())
                    .param("start", requirement.start())
                    .param("end", requirement.end())
                    .param("embedding", vectorLiteral(embeddings.get(i)))
                    .update();
        }
    }

    // pgvector 입력 형식 "[0.1,0.2,...]"
    private static String vectorLiteral(float[] vector) {
        StringBuilder literal = new StringBuilder(vector.length * 12).append('[');
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) {
                literal.append(',');
            }
            literal.append(vector[i]);
        }
        return literal.append(']').toString();
    }
}
