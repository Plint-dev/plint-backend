-- 충돌 후보 쌍: 같은 버전의 요구사항끼리 임베딩이 가까운 쌍 (#22). LLM 판정(#23)은 이 쌍만 봄
-- revision_a_id < revision_b_id 로 한 쌍을 한 번만 저장

CREATE TABLE conflict_candidates
(
    conflict_candidate_id BIGINT GENERATED ALWAYS AS IDENTITY,
    document_version_id   BIGINT        NOT NULL,
    revision_a_id         BIGINT        NOT NULL,
    revision_b_id         BIGINT        NOT NULL,
    similarity            NUMERIC(4, 3) NOT NULL,
    created_at            TIMESTAMPTZ   NOT NULL,
    CONSTRAINT pk_conflict_candidates PRIMARY KEY (conflict_candidate_id),
    CONSTRAINT fk_conflict_candidates_document_version_id FOREIGN KEY (document_version_id)
        REFERENCES document_versions (document_version_id),
    CONSTRAINT fk_conflict_candidates_revision_a_id FOREIGN KEY (revision_a_id)
        REFERENCES requirement_revisions (requirement_revision_id) ON DELETE CASCADE,
    CONSTRAINT fk_conflict_candidates_revision_b_id FOREIGN KEY (revision_b_id)
        REFERENCES requirement_revisions (requirement_revision_id) ON DELETE CASCADE,
    CONSTRAINT uq_conflict_candidates_revision_a_id_revision_b_id UNIQUE (revision_a_id, revision_b_id),
    CONSTRAINT ck_conflict_candidates_order CHECK (revision_a_id < revision_b_id)
);

CREATE INDEX idx_conflict_candidates_document_version_id ON conflict_candidates (document_version_id);
