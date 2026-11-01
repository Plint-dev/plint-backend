package com.plint.domain.document.repository;

import java.util.List;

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
}
