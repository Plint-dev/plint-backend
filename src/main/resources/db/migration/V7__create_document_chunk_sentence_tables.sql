-- 기획서 분석 단위: 조각(섹션 단위, AI 호출 1번)과 문장(AI가 번호로 근거를 가리킴)
-- 위치(start_offset · end_offset)는 버전 원문을 문단마다 줄바꿈으로 이은 글 기준

CREATE TABLE document_chunks
(
    document_chunk_id   BIGINT GENERATED ALWAYS AS IDENTITY,
    document_version_id BIGINT       NOT NULL,
    seq                 INT          NOT NULL,
    section_path        VARCHAR(500) NOT NULL,
    text                TEXT         NOT NULL,
    start_offset        INT          NOT NULL,
    end_offset          INT          NOT NULL,
    created_at          TIMESTAMPTZ  NOT NULL,
    CONSTRAINT pk_document_chunks PRIMARY KEY (document_chunk_id),
    CONSTRAINT fk_document_chunks_document_version_id FOREIGN KEY (document_version_id)
        REFERENCES document_versions (document_version_id),
    CONSTRAINT uq_document_chunks_document_version_id_seq UNIQUE (document_version_id, seq),
    CONSTRAINT ck_document_chunks_offset CHECK (start_offset <= end_offset)
);

CREATE TABLE document_sentences
(
    document_sentence_id BIGINT GENERATED ALWAYS AS IDENTITY,
    document_version_id  BIGINT      NOT NULL,
    document_chunk_id    BIGINT      NOT NULL,
    seq                  INT         NOT NULL,
    text                 TEXT        NOT NULL,
    start_offset         INT         NOT NULL,
    end_offset           INT         NOT NULL,
    created_at           TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_document_sentences PRIMARY KEY (document_sentence_id),
    CONSTRAINT fk_document_sentences_document_version_id FOREIGN KEY (document_version_id)
        REFERENCES document_versions (document_version_id),
    CONSTRAINT fk_document_sentences_document_chunk_id FOREIGN KEY (document_chunk_id)
        REFERENCES document_chunks (document_chunk_id) ON DELETE CASCADE,
    CONSTRAINT uq_document_sentences_document_version_id_seq UNIQUE (document_version_id, seq),
    CONSTRAINT ck_document_sentences_offset CHECK (start_offset <= end_offset)
);

CREATE INDEX idx_document_sentences_document_chunk_id ON document_sentences (document_chunk_id);
