-- 팀 합류: 대표 관리자 승인 대신 이메일 도메인 확인
-- 팀 도메인이 있으면 그 도메인 메일 계정이, 없으면 초대 메일과 같은 계정이 초대를 수락하는 즉시 합류

ALTER TABLE teams ADD COLUMN email_domain VARCHAR(255);

-- 승인 대기 멤버는 합류하지 않은 것으로 정리 (다시 초대를 수락하면 같은 줄을 다시 씀)
UPDATE team_members SET status = 'REMOVED', is_admin = false, is_owner = false
WHERE status = 'PENDING_APPROVAL';

-- 초대 상태: ACCEPTED(승인 대기) · REJECTED → CANCELED, APPROVED → ACCEPTED(합류함)
UPDATE team_invites SET status = 'CANCELED' WHERE status IN ('ACCEPTED', 'REJECTED');
UPDATE team_invites SET status = 'ACCEPTED' WHERE status = 'APPROVED';

-- 아직 도메인을 정한 팀이 없으므로 메일 없이 만든 링크 초대는 더 쓸 수 없음
UPDATE team_invites SET status = 'CANCELED' WHERE email IS NULL AND status IN ('SENT', 'EXPIRED');

ALTER TABLE team_members DROP CONSTRAINT ck_team_members_status;
ALTER TABLE team_members ADD CONSTRAINT ck_team_members_status CHECK (status IN ('ACTIVE', 'REMOVED'));

ALTER TABLE team_invites DROP CONSTRAINT ck_team_invites_status;
ALTER TABLE team_invites ADD CONSTRAINT ck_team_invites_status CHECK (status IN ('SENT', 'ACCEPTED', 'EXPIRED', 'CANCELED'));

-- '멤버 승인 대기' 알림 제거
DELETE FROM notifications WHERE type = 'MEMBER_PENDING';
DELETE FROM notification_settings WHERE type = 'MEMBER_PENDING';

ALTER TABLE notifications DROP CONSTRAINT ck_notifications_type;
ALTER TABLE notifications ADD CONSTRAINT ck_notifications_type CHECK (type IN (
    'NEW_DOC_VERSION', 'VERSION_CHECK_NEEDED', 'RULE_RECHECK_DONE', 'NEW_ISSUE', 'ISSUE_ASSIGNED',
    'DEADLINE_SOON', 'OPINION_REQUESTED', 'OPINION_ANSWERED', 'DECISION_DONE', 'OPEN_ISSUE_DIGEST',
    'TASK_UPDATE_CREATED', 'TASK_ASSIGNED', 'TASK_SCHEDULE_CHANGED', 'REQ_CHANGED_ON_TASK', 'TASK_UNBLOCKED',
    'FEEDBACK_SURGE', 'AUTO_COLLECT_FAILED', 'INVITE_EXPIRED', 'NEW_APPLICANT',
    'INTERVIEW_SELECTED', 'APPLICATION_STAGE', 'ADMIN_CHANGED', 'OWNER_TRANSFERRED', 'RULE_CHANGED'));

ALTER TABLE notification_settings DROP CONSTRAINT ck_notification_settings_type;
ALTER TABLE notification_settings ADD CONSTRAINT ck_notification_settings_type CHECK (type IN (
    'NEW_DOC_VERSION', 'VERSION_CHECK_NEEDED', 'RULE_RECHECK_DONE', 'NEW_ISSUE', 'ISSUE_ASSIGNED',
    'DEADLINE_SOON', 'OPINION_REQUESTED', 'OPINION_ANSWERED', 'DECISION_DONE', 'OPEN_ISSUE_DIGEST',
    'TASK_UPDATE_CREATED', 'TASK_ASSIGNED', 'TASK_SCHEDULE_CHANGED', 'REQ_CHANGED_ON_TASK', 'TASK_UNBLOCKED',
    'FEEDBACK_SURGE', 'AUTO_COLLECT_FAILED', 'INVITE_EXPIRED', 'NEW_APPLICANT',
    'INTERVIEW_SELECTED', 'APPLICATION_STAGE', 'ADMIN_CHANGED', 'OWNER_TRANSFERRED', 'RULE_CHANGED'));
