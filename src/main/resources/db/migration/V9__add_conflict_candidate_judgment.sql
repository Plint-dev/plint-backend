-- 충돌 후보 쌍의 LLM 판정 결과 (#23). 이슈 만들기(#24)는 verdict가 NONE이 아닌 쌍만 씀
-- verdict 값은 issues.detect_type 중 두 요구사항 사이에서 나오는 것 + NONE(충돌 아님)
-- evidence_sentences: 충돌 근거가 된 문장 번호 (document_sentences.seq, 버전 안 번호)

ALTER TABLE conflict_candidates
    ADD COLUMN verdict            VARCHAR(20),
    ADD COLUMN severity           VARCHAR(10),
    ADD COLUMN reason             TEXT,
    ADD COLUMN evidence_sentences INT[],
    ADD COLUMN judged_at          TIMESTAMPTZ,
    ADD CONSTRAINT ck_conflict_candidates_verdict CHECK (verdict IN (
        'CONTRADICTION', 'NUMERIC', 'PRIORITY', 'AMBIGUOUS', 'NONE')),
    ADD CONSTRAINT ck_conflict_candidates_severity CHECK (severity IN ('HIGH', 'MEDIUM', 'LOW'));
