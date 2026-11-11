-- 새 버전 매칭 확인 (DOC-11~13): 사람이 확인할 짝인지 · AI가 미리 고른 답
ALTER TABLE version_matches ADD COLUMN needs_review BOOLEAN NOT NULL DEFAULT false;
ALTER TABLE version_matches ADD COLUMN ai_choice VARCHAR(20);
ALTER TABLE version_matches
    ADD CONSTRAINT ck_version_matches_ai_choice CHECK (ai_choice IN ('SAME_EDITED', 'NEW'));
CREATE INDEX idx_version_matches_to_version_id ON version_matches (to_version_id);

-- 새 버전 재검사 뒤 문장이 바뀌어 충돌이 풀렸을 수 있는 이슈의 담당자에게 알림 (이슈는 사람이 보고 닫음)
ALTER TABLE notifications DROP CONSTRAINT ck_notifications_type;
ALTER TABLE notifications ADD CONSTRAINT ck_notifications_type CHECK (type IN (
    'NEW_DOC_VERSION', 'VERSION_CHECK_NEEDED', 'RULE_RECHECK_DONE', 'NEW_ISSUE', 'ISSUE_ASSIGNED',
    'DEADLINE_SOON', 'OPINION_REQUESTED', 'OPINION_ANSWERED', 'DECISION_DONE', 'OPEN_ISSUE_DIGEST',
    'TASK_UPDATE_CREATED', 'TASK_ASSIGNED', 'TASK_SCHEDULE_CHANGED', 'REQ_CHANGED_ON_TASK', 'TASK_UNBLOCKED',
    'FEEDBACK_SURGE', 'AUTO_COLLECT_FAILED', 'MEMBER_PENDING', 'INVITE_EXPIRED', 'NEW_APPLICANT',
    'INTERVIEW_SELECTED', 'APPLICATION_STAGE', 'ADMIN_CHANGED', 'OWNER_TRANSFERRED', 'RULE_CHANGED',
    'ISSUE_MAYBE_RESOLVED'));
