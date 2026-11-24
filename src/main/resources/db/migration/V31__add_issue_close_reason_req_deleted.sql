-- 새 버전에서 빠진 요구사항이 걸린 이슈를 닫은 이유 (REQ_DELETED)
ALTER TABLE issues DROP CONSTRAINT ck_issues_close_reason;
ALTER TABLE issues ADD CONSTRAINT ck_issues_close_reason
    CHECK (close_reason IN ('RULE_CHANGED', 'REQ_REPLACED', 'REQ_DELETED', 'RESOLVED'));

-- 이미 지워진 요구사항이 걸린 채 열려 있는 이슈도 닫음
UPDATE issues
SET status = 'CLOSED', close_reason = 'REQ_DELETED', updated_at = now()
WHERE status IN ('DISCUSSION', 'REQUESTING', 'HELD')
  AND issue_id IN (SELECT ir.issue_id
                   FROM issue_requirements ir
                   JOIN requirements r ON r.requirement_id = ir.requirement_id
                   WHERE r.deleted_in_version_id IS NOT NULL);
