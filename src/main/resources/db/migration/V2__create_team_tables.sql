-- 회원 · 팀 · 팀 규칙 · 알림 (ERD 2-1)

-- 배열 안에 같은 값이 없는지 (CHECK에서는 서브쿼리를 못 써서 함수로 둠)
CREATE FUNCTION array_has_no_duplicates(arr anyarray) RETURNS boolean
    LANGUAGE sql IMMUTABLE AS
$$
SELECT cardinality(arr) = (SELECT count(DISTINCT x) FROM unnest(arr) AS x)
$$;

CREATE TABLE users
(
    user_id           BIGINT GENERATED ALWAYS AS IDENTITY,
    email             VARCHAR(255) NOT NULL,
    password_hash     VARCHAR(255),
    name              VARCHAR(50)  NOT NULL,
    google_sub        VARCHAR(255),
    email_verified_at TIMESTAMPTZ,
    roles             TEXT[],
    skills            TEXT[],
    available_hours   VARCHAR(100),
    work_type         VARCHAR(10),
    portfolio_url     VARCHAR(500),
    github_url        VARCHAR(500),
    github_login      VARCHAR(100),
    github_connected  BOOLEAN      NOT NULL DEFAULT false,
    created_at        TIMESTAMPTZ  NOT NULL,
    updated_at        TIMESTAMPTZ  NOT NULL,
    CONSTRAINT pk_users PRIMARY KEY (user_id),
    CONSTRAINT uq_users_email UNIQUE (email),
    CONSTRAINT uq_users_google_sub UNIQUE (google_sub),
    CONSTRAINT ck_users_roles CHECK (roles <@ ARRAY ['PLANNER', 'FRONTEND', 'BACKEND', 'DESIGN', 'QA']),
    CONSTRAINT ck_users_work_type CHECK (work_type IN ('ONLINE', 'OFFLINE', 'BOTH'))
);

CREATE TABLE teams
(
    team_id      BIGINT GENERATED ALWAYS AS IDENTITY,
    name         VARCHAR(50)  NOT NULL,
    logo_url     VARCHAR(500),
    digest_times TIME[],
    dnd_start    TIME,
    dnd_end      TIME,
    created_at   TIMESTAMPTZ  NOT NULL,
    CONSTRAINT pk_teams PRIMARY KEY (team_id),
    CONSTRAINT ck_teams_digest_times CHECK (cardinality(digest_times) BETWEEN 1 AND 3
        AND array_has_no_duplicates(digest_times))
);

CREATE TABLE team_members
(
    team_member_id BIGINT GENERATED ALWAYS AS IDENTITY,
    team_id        BIGINT      NOT NULL,
    user_id        BIGINT      NOT NULL,
    is_admin       BOOLEAN     NOT NULL DEFAULT false,
    is_owner       BOOLEAN     NOT NULL DEFAULT false,
    fields         TEXT[],
    status         VARCHAR(20) NOT NULL,
    joined_at      TIMESTAMPTZ,
    created_at     TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_team_members PRIMARY KEY (team_member_id),
    CONSTRAINT fk_team_members_team_id FOREIGN KEY (team_id) REFERENCES teams (team_id),
    CONSTRAINT fk_team_members_user_id FOREIGN KEY (user_id) REFERENCES users (user_id),
    CONSTRAINT uq_team_members_team_id_user_id UNIQUE (team_id, user_id),
    CONSTRAINT ck_team_members_is_owner CHECK (NOT is_owner OR is_admin),
    CONSTRAINT ck_team_members_fields CHECK (fields <@ ARRAY ['POLICY', 'UX', 'TECH']),
    CONSTRAINT ck_team_members_status CHECK (status IN ('PENDING_APPROVAL', 'ACTIVE', 'REMOVED'))
);

CREATE UNIQUE INDEX uq_team_members_owner ON team_members (team_id) WHERE is_owner;
CREATE INDEX idx_team_members_user_id ON team_members (user_id);

CREATE TABLE team_member_jobs
(
    team_member_id BIGINT      NOT NULL,
    job            VARCHAR(20) NOT NULL,
    CONSTRAINT pk_team_member_jobs PRIMARY KEY (team_member_id, job),
    CONSTRAINT fk_team_member_jobs_team_member_id FOREIGN KEY (team_member_id)
        REFERENCES team_members (team_member_id) ON DELETE CASCADE,
    CONSTRAINT ck_team_member_jobs_job CHECK (job IN ('PLANNER', 'FRONTEND', 'BACKEND', 'DESIGN', 'QA'))
);

CREATE TABLE team_invites
(
    team_invite_id BIGINT GENERATED ALWAYS AS IDENTITY,
    team_id        BIGINT      NOT NULL,
    email          VARCHAR(255),
    jobs           TEXT[],
    fields         TEXT[],
    token          VARCHAR(64) NOT NULL,
    status         VARCHAR(20) NOT NULL,
    expires_at     TIMESTAMPTZ NOT NULL,
    created_at     TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_team_invites PRIMARY KEY (team_invite_id),
    CONSTRAINT fk_team_invites_team_id FOREIGN KEY (team_id) REFERENCES teams (team_id),
    CONSTRAINT uq_team_invites_token UNIQUE (token),
    CONSTRAINT ck_team_invites_jobs CHECK (jobs <@ ARRAY ['PLANNER', 'FRONTEND', 'BACKEND', 'DESIGN', 'QA']),
    CONSTRAINT ck_team_invites_fields CHECK (fields <@ ARRAY ['POLICY', 'UX', 'TECH']),
    CONSTRAINT ck_team_invites_status CHECK (status IN ('SENT', 'ACCEPTED', 'APPROVED', 'REJECTED', 'EXPIRED', 'CANCELED'))
);

CREATE TABLE projects
(
    project_id BIGINT GENERATED ALWAYS AS IDENTITY,
    team_id    BIGINT       NOT NULL,
    name       VARCHAR(100) NOT NULL,
    created_at TIMESTAMPTZ  NOT NULL,
    CONSTRAINT pk_projects PRIMARY KEY (project_id),
    CONSTRAINT fk_projects_team_id FOREIGN KEY (team_id) REFERENCES teams (team_id)
);

CREATE TABLE team_rules
(
    team_rule_id BIGINT GENERATED ALWAYS AS IDENTITY,
    team_id      BIGINT       NOT NULL,
    content      VARCHAR(300) NOT NULL,
    category     VARCHAR(10)  NOT NULL,
    active       BOOLEAN      NOT NULL DEFAULT true,
    deleted_at   TIMESTAMPTZ,
    created_at   TIMESTAMPTZ  NOT NULL,
    CONSTRAINT pk_team_rules PRIMARY KEY (team_rule_id),
    CONSTRAINT fk_team_rules_team_id FOREIGN KEY (team_id) REFERENCES teams (team_id),
    CONSTRAINT ck_team_rules_category CHECK (category IN ('TEAM', 'LEGAL'))
);

CREATE TABLE notification_settings
(
    team_id BIGINT      NOT NULL,
    type    VARCHAR(40) NOT NULL,
    mode    VARCHAR(10) NOT NULL,
    CONSTRAINT pk_notification_settings PRIMARY KEY (team_id, type),
    CONSTRAINT fk_notification_settings_team_id FOREIGN KEY (team_id) REFERENCES teams (team_id) ON DELETE CASCADE,
    CONSTRAINT ck_notification_settings_type CHECK (type IN (
        'NEW_DOC_VERSION', 'VERSION_CHECK_NEEDED', 'RULE_RECHECK_DONE', 'NEW_ISSUE', 'ISSUE_ASSIGNED',
        'DEADLINE_SOON', 'OPINION_REQUESTED', 'OPINION_ANSWERED', 'DECISION_DONE', 'OPEN_ISSUE_DIGEST',
        'TASK_UPDATE_CREATED', 'TASK_ASSIGNED', 'TASK_SCHEDULE_CHANGED', 'REQ_CHANGED_ON_TASK', 'TASK_UNBLOCKED',
        'FEEDBACK_SURGE', 'AUTO_COLLECT_FAILED', 'MEMBER_PENDING', 'INVITE_EXPIRED', 'NEW_APPLICANT',
        'INTERVIEW_SELECTED', 'APPLICATION_STAGE', 'ADMIN_CHANGED', 'OWNER_TRANSFERRED')),
    CONSTRAINT ck_notification_settings_mode CHECK (mode IN ('INSTANT', 'DIGEST', 'OFF'))
);

CREATE TABLE notifications
(
    notification_id BIGINT GENERATED ALWAYS AS IDENTITY,
    user_id         BIGINT      NOT NULL,
    team_id         BIGINT,
    type            VARCHAR(40) NOT NULL,
    payload         JSONB,
    read_at         TIMESTAMPTZ,
    emailed_at      TIMESTAMPTZ,
    created_at      TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_notifications PRIMARY KEY (notification_id),
    CONSTRAINT fk_notifications_user_id FOREIGN KEY (user_id) REFERENCES users (user_id),
    CONSTRAINT fk_notifications_team_id FOREIGN KEY (team_id) REFERENCES teams (team_id),
    CONSTRAINT ck_notifications_type CHECK (type IN (
        'NEW_DOC_VERSION', 'VERSION_CHECK_NEEDED', 'RULE_RECHECK_DONE', 'NEW_ISSUE', 'ISSUE_ASSIGNED',
        'DEADLINE_SOON', 'OPINION_REQUESTED', 'OPINION_ANSWERED', 'DECISION_DONE', 'OPEN_ISSUE_DIGEST',
        'TASK_UPDATE_CREATED', 'TASK_ASSIGNED', 'TASK_SCHEDULE_CHANGED', 'REQ_CHANGED_ON_TASK', 'TASK_UNBLOCKED',
        'FEEDBACK_SURGE', 'AUTO_COLLECT_FAILED', 'MEMBER_PENDING', 'INVITE_EXPIRED', 'NEW_APPLICANT',
        'INTERVIEW_SELECTED', 'APPLICATION_STAGE', 'ADMIN_CHANGED', 'OWNER_TRANSFERRED'))
);

CREATE INDEX idx_notifications_user_id_unread ON notifications (user_id) WHERE read_at IS NULL;
CREATE INDEX idx_notifications_not_emailed ON notifications (user_id) WHERE emailed_at IS NULL;
