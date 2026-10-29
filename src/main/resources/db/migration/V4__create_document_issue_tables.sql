-- 기획서 · 요구사항 · 이슈 · 결정 (ERD 2-2)

CREATE TABLE document_versions
(
    document_version_id BIGINT GENERATED ALWAYS AS IDENTITY,
    project_id          BIGINT      NOT NULL,
    major               INT         NOT NULL,
    minor               INT         NOT NULL,
    source              VARCHAR(20) NOT NULL,
    file_key            VARCHAR(500),
    file_name           VARCHAR(255),
    content             JSONB,
    status              VARCHAR(20) NOT NULL,
    created_by          BIGINT      NOT NULL,
    created_at          TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_document_versions PRIMARY KEY (document_version_id),
    CONSTRAINT fk_document_versions_project_id FOREIGN KEY (project_id) REFERENCES projects (project_id),
    CONSTRAINT fk_document_versions_created_by FOREIGN KEY (created_by) REFERENCES users (user_id),
    CONSTRAINT uq_document_versions_project_id_major_minor UNIQUE (project_id, major, minor),
    CONSTRAINT ck_document_versions_source CHECK (source IN ('UPLOAD', 'PASTE', 'DECISION', 'MANUAL_ADD')),
    CONSTRAINT ck_document_versions_status CHECK (status IN (
        'EXTRACTED', 'CHECKING', 'ANALYZING', 'MATCHING', 'READY', 'FAILED'))
);

CREATE TABLE requirements
(
    requirement_id        BIGINT GENERATED ALWAYS AS IDENTITY,
    project_id            BIGINT      NOT NULL,
    req_no                INT         NOT NULL,
    fields                TEXT[],
    priority              VARCHAR(10),
    priority_confirmed    BOOLEAN     NOT NULL DEFAULT false,
    created_via           VARCHAR(10) NOT NULL,
    deleted_in_version_id BIGINT,
    created_at            TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_requirements PRIMARY KEY (requirement_id),
    CONSTRAINT fk_requirements_project_id FOREIGN KEY (project_id) REFERENCES projects (project_id),
    CONSTRAINT fk_requirements_deleted_in_version_id FOREIGN KEY (deleted_in_version_id)
        REFERENCES document_versions (document_version_id),
    CONSTRAINT uq_requirements_project_id_req_no UNIQUE (project_id, req_no),
    CONSTRAINT ck_requirements_fields CHECK (fields <@ ARRAY ['POLICY', 'UX', 'TECH']),
    CONSTRAINT ck_requirements_priority CHECK (priority IN ('MUST', 'SHOULD', 'COULD', 'EXCLUDED')),
    CONSTRAINT ck_requirements_created_via CHECK (created_via IN ('AI', 'MANUAL'))
);

CREATE TABLE requirement_revisions
(
    requirement_revision_id BIGINT GENERATED ALWAYS AS IDENTITY,
    requirement_id          BIGINT      NOT NULL,
    document_version_id     BIGINT      NOT NULL,
    section_title           VARCHAR(200),
    text                    TEXT        NOT NULL,
    start_offset            INT,
    end_offset              INT,
    embedding               VECTOR(1536),
    created_at              TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_requirement_revisions PRIMARY KEY (requirement_revision_id),
    CONSTRAINT fk_requirement_revisions_requirement_id FOREIGN KEY (requirement_id)
        REFERENCES requirements (requirement_id),
    CONSTRAINT fk_requirement_revisions_document_version_id FOREIGN KEY (document_version_id)
        REFERENCES document_versions (document_version_id),
    CONSTRAINT uq_requirement_revisions_requirement_id_document_version_id UNIQUE (requirement_id, document_version_id)
);

CREATE INDEX idx_requirement_revisions_document_version_id ON requirement_revisions (document_version_id);
CREATE INDEX idx_requirement_revisions_embedding ON requirement_revisions USING hnsw (embedding vector_cosine_ops);

CREATE TABLE version_matches
(
    version_match_id BIGINT GENERATED ALWAYS AS IDENTITY,
    to_version_id    BIGINT       NOT NULL,
    old_revision_id  BIGINT,
    new_revision_id  BIGINT,
    match_type       VARCHAR(20)  NOT NULL,
    similarity       NUMERIC(4, 3),
    final_choice     VARCHAR(20),
    created_at       TIMESTAMPTZ  NOT NULL,
    CONSTRAINT pk_version_matches PRIMARY KEY (version_match_id),
    CONSTRAINT fk_version_matches_to_version_id FOREIGN KEY (to_version_id)
        REFERENCES document_versions (document_version_id),
    CONSTRAINT fk_version_matches_old_revision_id FOREIGN KEY (old_revision_id)
        REFERENCES requirement_revisions (requirement_revision_id),
    CONSTRAINT fk_version_matches_new_revision_id FOREIGN KEY (new_revision_id)
        REFERENCES requirement_revisions (requirement_revision_id),
    CONSTRAINT ck_version_matches_match_type CHECK (match_type IN ('SAME', 'MODIFIED', 'ADDED', 'DELETED')),
    CONSTRAINT ck_version_matches_final_choice CHECK (final_choice IN ('SAME_EDITED', 'NEW'))
);

CREATE TABLE issues
(
    issue_id            BIGINT GENERATED ALWAYS AS IDENTITY,
    project_id          BIGINT       NOT NULL,
    issue_no            INT          NOT NULL,
    title               VARCHAR(200) NOT NULL,
    description         TEXT,
    summary             VARCHAR(300),
    source              VARCHAR(20)  NOT NULL,
    issue_type          VARCHAR(20)  NOT NULL,
    detect_type         VARCHAR(30),
    severity            VARCHAR(10),
    status              VARCHAR(20)  NOT NULL,
    close_reason        VARCHAR(20),
    assignee_id         BIGINT,
    requester_id        BIGINT,
    deadline            DATE,
    detected_version_id BIGINT,
    team_rule_id        BIGINT,
    feedback_id         BIGINT,
    created_at          TIMESTAMPTZ  NOT NULL,
    updated_at          TIMESTAMPTZ  NOT NULL,
    quote_start         INT,
    quote_end           INT,
    quote_text          TEXT,
    CONSTRAINT pk_issues PRIMARY KEY (issue_id),
    CONSTRAINT fk_issues_project_id FOREIGN KEY (project_id) REFERENCES projects (project_id),
    CONSTRAINT fk_issues_assignee_id FOREIGN KEY (assignee_id) REFERENCES users (user_id),
    CONSTRAINT fk_issues_requester_id FOREIGN KEY (requester_id) REFERENCES users (user_id),
    CONSTRAINT fk_issues_detected_version_id FOREIGN KEY (detected_version_id)
        REFERENCES document_versions (document_version_id),
    CONSTRAINT fk_issues_team_rule_id FOREIGN KEY (team_rule_id) REFERENCES team_rules (team_rule_id),
    CONSTRAINT fk_issues_feedback_id FOREIGN KEY (feedback_id) REFERENCES feedbacks (feedback_id),
    CONSTRAINT uq_issues_project_id_issue_no UNIQUE (project_id, issue_no),
    CONSTRAINT ck_issues_source CHECK (source IN ('AI', 'FEEDBACK', 'MANUAL')),
    CONSTRAINT ck_issues_issue_type CHECK (issue_type IN ('PLANNING', 'POLICY', 'DESIGN', 'DEV', 'QA')),
    CONSTRAINT ck_issues_detect_type CHECK (detect_type IN (
        'CONTRADICTION', 'NUMERIC', 'PRIORITY', 'AMBIGUOUS', 'MISSING', 'INFEASIBLE', 'TEAM_RULE', 'LEGAL')),
    CONSTRAINT ck_issues_severity CHECK (severity IN ('HIGH', 'MEDIUM', 'LOW')),
    CONSTRAINT ck_issues_status CHECK (status IN (
        'DISCUSSION', 'REQUESTING', 'HELD', 'APPROVED', 'REJECTED', 'APPLIED', 'CLOSED')),
    CONSTRAINT ck_issues_close_reason CHECK (close_reason IN ('RULE_CHANGED', 'REQ_REPLACED', 'RESOLVED'))
);

CREATE INDEX idx_issues_project_id_status_deadline ON issues (project_id, status, deadline);
CREATE INDEX idx_issues_assignee_id_status ON issues (assignee_id, status);

CREATE TABLE issue_requirements
(
    issue_id       BIGINT NOT NULL,
    requirement_id BIGINT NOT NULL,
    CONSTRAINT pk_issue_requirements PRIMARY KEY (issue_id, requirement_id),
    CONSTRAINT fk_issue_requirements_issue_id FOREIGN KEY (issue_id) REFERENCES issues (issue_id) ON DELETE CASCADE,
    CONSTRAINT fk_issue_requirements_requirement_id FOREIGN KEY (requirement_id)
        REFERENCES requirements (requirement_id) ON DELETE CASCADE
);

CREATE TABLE issue_options
(
    issue_option_id BIGINT GENERATED ALWAYS AS IDENTITY,
    issue_id        BIGINT       NOT NULL,
    order_no        SMALLINT     NOT NULL,
    title           VARCHAR(200) NOT NULL,
    pros            TEXT[],
    cons            TEXT[],
    CONSTRAINT pk_issue_options PRIMARY KEY (issue_option_id),
    CONSTRAINT fk_issue_options_issue_id FOREIGN KEY (issue_id) REFERENCES issues (issue_id) ON DELETE CASCADE
);

CREATE TABLE opinion_requests
(
    opinion_request_id BIGINT GENERATED ALWAYS AS IDENTITY,
    issue_id           BIGINT      NOT NULL,
    requested_by       BIGINT      NOT NULL,
    content            TEXT        NOT NULL,
    deadline           DATE,
    created_at         TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_opinion_requests PRIMARY KEY (opinion_request_id),
    CONSTRAINT fk_opinion_requests_issue_id FOREIGN KEY (issue_id) REFERENCES issues (issue_id) ON DELETE CASCADE,
    CONSTRAINT fk_opinion_requests_requested_by FOREIGN KEY (requested_by) REFERENCES users (user_id)
);

CREATE TABLE opinions
(
    opinion_id         BIGINT GENERATED ALWAYS AS IDENTITY,
    opinion_request_id BIGINT NOT NULL,
    user_id            BIGINT NOT NULL,
    body               TEXT,
    answered_at        TIMESTAMPTZ,
    CONSTRAINT pk_opinions PRIMARY KEY (opinion_id),
    CONSTRAINT fk_opinions_opinion_request_id FOREIGN KEY (opinion_request_id)
        REFERENCES opinion_requests (opinion_request_id) ON DELETE CASCADE,
    CONSTRAINT fk_opinions_user_id FOREIGN KEY (user_id) REFERENCES users (user_id),
    CONSTRAINT uq_opinions_opinion_request_id_user_id UNIQUE (opinion_request_id, user_id)
);

CREATE INDEX idx_opinions_user_id_answered_at ON opinions (user_id, answered_at);

CREATE TABLE decisions
(
    decision_id        BIGINT GENERATED ALWAYS AS IDENTITY,
    issue_id           BIGINT      NOT NULL,
    result             VARCHAR(10) NOT NULL,
    reason             TEXT        NOT NULL,
    issue_option_id    BIGINT,
    decided_by         BIGINT      NOT NULL,
    applied_version_id BIGINT,
    decided_at         TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_decisions PRIMARY KEY (decision_id),
    CONSTRAINT fk_decisions_issue_id FOREIGN KEY (issue_id) REFERENCES issues (issue_id),
    CONSTRAINT fk_decisions_issue_option_id FOREIGN KEY (issue_option_id) REFERENCES issue_options (issue_option_id),
    CONSTRAINT fk_decisions_decided_by FOREIGN KEY (decided_by) REFERENCES users (user_id),
    CONSTRAINT fk_decisions_applied_version_id FOREIGN KEY (applied_version_id)
        REFERENCES document_versions (document_version_id),
    CONSTRAINT uq_decisions_issue_id UNIQUE (issue_id),
    CONSTRAINT ck_decisions_result CHECK (result IN ('APPROVED', 'REJECTED', 'HELD'))
);

CREATE TABLE decision_changes
(
    decision_change_id BIGINT GENERATED ALWAYS AS IDENTITY,
    decision_id        BIGINT NOT NULL,
    requirement_id     BIGINT NOT NULL,
    before_text        TEXT,
    after_text         TEXT,
    CONSTRAINT pk_decision_changes PRIMARY KEY (decision_change_id),
    CONSTRAINT fk_decision_changes_decision_id FOREIGN KEY (decision_id)
        REFERENCES decisions (decision_id) ON DELETE CASCADE,
    CONSTRAINT fk_decision_changes_requirement_id FOREIGN KEY (requirement_id) REFERENCES requirements (requirement_id)
);
