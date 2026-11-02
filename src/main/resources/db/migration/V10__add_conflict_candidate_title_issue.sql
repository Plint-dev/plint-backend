-- 충돌 판정에서 AI가 만든 짧은 이슈 제목 (#24), 이 쌍으로 만든 이슈
ALTER TABLE conflict_candidates
    ADD COLUMN title    VARCHAR(200),
    ADD COLUMN issue_id BIGINT,
    ADD CONSTRAINT fk_conflict_candidates_issue_id FOREIGN KEY (issue_id) REFERENCES issues (issue_id) ON DELETE SET NULL;
