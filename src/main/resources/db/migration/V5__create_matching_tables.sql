-- 팀 매칭 (ERD 2-5)

CREATE TABLE job_posts
(
    job_post_id    BIGINT GENERATED ALWAYS AS IDENTITY,
    team_id        BIGINT      NOT NULL,
    intro          TEXT,
    stage          VARCHAR(20),
    period_start   DATE,
    period_end     DATE,
    hours_per_week SMALLINT,
    work_type      VARCHAR(10),
    skills         TEXT[],
    questions      JSONB,
    has_interview  BOOLEAN     NOT NULL DEFAULT false,
    deadline       DATE,
    status         VARCHAR(10) NOT NULL,
    created_at     TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_job_posts PRIMARY KEY (job_post_id),
    CONSTRAINT fk_job_posts_team_id FOREIGN KEY (team_id) REFERENCES teams (team_id),
    CONSTRAINT ck_job_posts_period CHECK (period_start <= period_end),
    CONSTRAINT ck_job_posts_hours_per_week CHECK (hours_per_week BETWEEN 1 AND 168),
    CONSTRAINT ck_job_posts_stage CHECK (stage IN ('PLANNING', 'DEVELOPING', 'PRE_LAUNCH')),
    CONSTRAINT ck_job_posts_work_type CHECK (work_type IN ('ONLINE', 'OFFLINE', 'BOTH')),
    CONSTRAINT ck_job_posts_status CHECK (status IN ('DRAFT', 'OPEN', 'CLOSED'))
);

CREATE TABLE job_post_roles
(
    job_post_role_id BIGINT GENERATED ALWAYS AS IDENTITY,
    job_post_id      BIGINT      NOT NULL,
    role             VARCHAR(20) NOT NULL,
    headcount        SMALLINT    NOT NULL,
    CONSTRAINT pk_job_post_roles PRIMARY KEY (job_post_role_id),
    CONSTRAINT fk_job_post_roles_job_post_id FOREIGN KEY (job_post_id)
        REFERENCES job_posts (job_post_id) ON DELETE CASCADE,
    CONSTRAINT uq_job_post_roles_job_post_id_role UNIQUE (job_post_id, role),
    CONSTRAINT ck_job_post_roles_role CHECK (role IN ('PLANNER', 'FRONTEND', 'BACKEND', 'DESIGN', 'QA')),
    CONSTRAINT ck_job_post_roles_headcount CHECK (headcount >= 1)
);

CREATE TABLE applications
(
    application_id   BIGINT GENERATED ALWAYS AS IDENTITY,
    job_post_role_id BIGINT      NOT NULL,
    applicant_id     BIGINT      NOT NULL,
    status           VARCHAR(20) NOT NULL,
    profile_snapshot JSONB,
    answers          JSONB,
    consent_at       TIMESTAMPTZ NOT NULL,
    purge_after      DATE,
    created_at       TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_applications PRIMARY KEY (application_id),
    CONSTRAINT fk_applications_job_post_role_id FOREIGN KEY (job_post_role_id)
        REFERENCES job_post_roles (job_post_role_id) ON DELETE CASCADE,
    CONSTRAINT fk_applications_applicant_id FOREIGN KEY (applicant_id) REFERENCES users (user_id),
    CONSTRAINT uq_applications_job_post_role_id_applicant_id UNIQUE (job_post_role_id, applicant_id),
    CONSTRAINT ck_applications_status CHECK (status IN (
        'DRAFT', 'APPLIED', 'DOC_PASSED', 'INTERVIEW', 'ACCEPTED', 'REJECTED', 'CANCELED'))
);

CREATE INDEX idx_applications_job_post_role_id_status ON applications (job_post_role_id, status);
CREATE INDEX idx_applications_purge_after ON applications (purge_after);

CREATE TABLE application_notes
(
    application_note_id BIGINT GENERATED ALWAYS AS IDENTITY,
    application_id      BIGINT      NOT NULL,
    author_id           BIGINT      NOT NULL,
    body                TEXT        NOT NULL,
    created_at          TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_application_notes PRIMARY KEY (application_note_id),
    CONSTRAINT fk_application_notes_application_id FOREIGN KEY (application_id)
        REFERENCES applications (application_id) ON DELETE CASCADE,
    CONSTRAINT fk_application_notes_author_id FOREIGN KEY (author_id) REFERENCES users (user_id)
);

CREATE TABLE interview_slots
(
    interview_slot_id BIGINT GENERATED ALWAYS AS IDENTITY,
    application_id    BIGINT      NOT NULL,
    start_at          TIMESTAMPTZ NOT NULL,
    duration_min      SMALLINT    NOT NULL,
    mode              VARCHAR(10) NOT NULL,
    location          VARCHAR(500),
    status            VARCHAR(10) NOT NULL,
    CONSTRAINT pk_interview_slots PRIMARY KEY (interview_slot_id),
    CONSTRAINT fk_interview_slots_application_id FOREIGN KEY (application_id)
        REFERENCES applications (application_id) ON DELETE CASCADE,
    CONSTRAINT ck_interview_slots_duration_min CHECK (duration_min IN (30, 45, 60)),
    CONSTRAINT ck_interview_slots_mode CHECK (mode IN ('ONLINE', 'OFFLINE')),
    CONSTRAINT ck_interview_slots_status CHECK (status IN ('OPEN', 'SELECTED', 'EXPIRED'))
);
