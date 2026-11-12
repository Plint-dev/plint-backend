package com.plint.domain.document.repository;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.plint.domain.document.service.DocumentSegmenter.Chunk;
import com.plint.domain.document.service.DocumentSegmenter.Sentence;

/**
 * 버전의 조각 · 문장 저장. 문장 번호(seq)는 버전 안에서 1부터 이어짐 (AI가 이 번호로 근거를 가리킴)
 */
@Repository
@RequiredArgsConstructor
public class DocumentChunkRepository {

    private final JdbcClient jdbcClient;

    /**
     * 다시 시도할 때 앞선 결과가 남지 않게 지우고 새로 저장
     */
    public void replace(Long versionId, List<Chunk> chunks) {
        jdbcClient.sql("DELETE FROM document_sentences WHERE document_version_id = :versionId")
                .param("versionId", versionId).update();
        jdbcClient.sql("DELETE FROM document_chunks WHERE document_version_id = :versionId")
                .param("versionId", versionId).update();

        int sentenceSeq = 0;
        for (int i = 0; i < chunks.size(); i++) {
            Chunk chunk = chunks.get(i);
            Long chunkId = jdbcClient.sql("""
                            INSERT INTO document_chunks
                                (document_version_id, seq, section_path, text, start_offset, end_offset, created_at)
                            VALUES (:versionId, :seq, :path, :text, :start, :end, now())
                            RETURNING document_chunk_id
                            """)
                    .param("versionId", versionId)
                    .param("seq", i + 1)
                    .param("path", chunk.sectionPath())
                    .param("text", chunk.text())
                    .param("start", chunk.start())
                    .param("end", chunk.end())
                    .query(Long.class)
                    .single();
            for (Sentence sentence : chunk.sentences()) {
                jdbcClient.sql("""
                                INSERT INTO document_sentences
                                    (document_version_id, document_chunk_id, seq, text, start_offset, end_offset, created_at)
                                VALUES (:versionId, :chunkId, :seq, :text, :start, :end, now())
                                """)
                        .param("versionId", versionId)
                        .param("chunkId", chunkId)
                        .param("seq", ++sentenceSeq)
                        .param("text", sentence.text())
                        .param("start", sentence.start())
                        .param("end", sentence.end())
                        .update();
            }
        }
    }

    /**
     * 저장한 조각과 문장을 순서대로 (요구사항 추출 입력)
     */
    public List<StoredChunk> findWithSentences(Long versionId) {
        Map<Long, StoredChunk> chunks = new LinkedHashMap<>();
        jdbcClient.sql("""
                        SELECT document_chunk_id, seq, section_path
                        FROM document_chunks WHERE document_version_id = :versionId ORDER BY seq
                        """)
                .param("versionId", versionId)
                .query((rs, rowNum) -> new StoredChunk(rs.getLong("document_chunk_id"), rs.getInt("seq"),
                        rs.getString("section_path"), new ArrayList<>()))
                .list()
                .forEach(chunk -> chunks.put(chunk.id(), chunk));
        jdbcClient.sql("""
                        SELECT document_chunk_id, seq, text, start_offset, end_offset
                        FROM document_sentences WHERE document_version_id = :versionId ORDER BY seq
                        """)
                .param("versionId", versionId)
                .query(rs -> {
                    chunks.get(rs.getLong("document_chunk_id")).sentences().add(new StoredSentence(
                            rs.getInt("seq"), rs.getString("text"), rs.getInt("start_offset"), rs.getInt("end_offset")));
                });
        return List.copyOf(chunks.values());
    }

    /**
     * 조각 글과 원문 위치 (새 버전에서 안 바뀐 문단 찾기용)
     */
    public record ChunkText(int seq, String sectionPath, String text, int start, int end) {
    }

    public List<ChunkText> findTexts(Long versionId) {
        return jdbcClient.sql("""
                        SELECT seq, section_path, text, start_offset, end_offset
                        FROM document_chunks WHERE document_version_id = :versionId ORDER BY seq
                        """)
                .param("versionId", versionId)
                .query((rs, rowNum) -> new ChunkText(rs.getInt("seq"), rs.getString("section_path"), rs.getString("text"),
                        rs.getInt("start_offset"), rs.getInt("end_offset")))
                .list();
    }

    public record StoredChunk(Long id, int seq, String sectionPath, List<StoredSentence> sentences) {
    }

    /**
     * @param seq 버전 안 문장 번호 (AI가 근거로 가리키는 번호)
     */
    public record StoredSentence(int seq, String text, int start, int end) {
    }
}
