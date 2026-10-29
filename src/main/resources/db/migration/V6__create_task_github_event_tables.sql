-- 태스크 · GitHub · 일정 (ERD 2-3)

CREATE TABLE tasks
(
    task_id        BIGINT GENERATED ALWAYS AS IDENTITY,
    project_id     BIGINT       NOT NULL,
    task_no        INT          NOT NULL,
    sub_no         INT,
    parent_id      BIGINT,
    requirement_id BIGINT,
    title          VARCHAR(200) NOT NULL,
    description    TEXT,
    status         VARCHAR(20)  NOT NULL,
    role           VARCHAR(20),
    assignee_id    BIGINT,
    start_date     DATE,
    end_date       DATE,
    created_via    VARCHAR(10)  NOT NULL,
    created_at     TIMESTAMPTZ  NOT NULL,
    updated_at     TIMESTAMPTZ  NOT NULL,
    CONSTRAINT pk_tasks PRIMARY KEY (task_id),
    CONSTRAINT fk_tasks_project_id FOREIGN KEY (project_id) REFERENCES projects (project_id),
    CONSTRAINT fk_tasks_parent_id FOREIGN KEY (parent_id) REFERENCES tasks (task_id),
    CONSTRAINT fk_tasks_requirement_id FOREIGN KEY (requirement_id) REFERENCES requirements (requirement_id),
    CONSTRAINT fk_tasks_assignee_id FOREIGN KEY (assignee_id) REFERENCES users (user_id),
    -- 상위 태스크(sub_no NULL)도 번호가 겹치지 않도록 NULL끼리도 같은 값으로 봄
    CONSTRAINT uq_tasks_project_id_task_no_sub_no UNIQUE NULLS NOT DISTINCT (project_id, task_no, sub_no),
    CONSTRAINT ck_tasks_end_date CHECK (start_date <= end_date),
    CONSTRAINT ck_tasks_status CHECK (status IN ('TODO', 'IN_PROGRESS', 'DONE', 'CANCELED')),
    CONSTRAINT ck_tasks_role CHECK (role IN ('PLANNER', 'FRONTEND', 'BACKEND', 'DESIGN', 'QA')),
    CONSTRAINT ck_tasks_created_via CHECK (created_via IN ('AI', 'MANUAL', 'UPDATE', 'REWORK'))
);

CREATE INDEX idx_tasks_project_id_requirement_id ON tasks (project_id, requirement_id);
CREATE INDEX idx_tasks_assignee_id_dates ON tasks (assignee_id, start_date, end_date);

CREATE TABLE task_update_batches
(
    task_update_batch_id BIGINT GENERATED ALWAYS AS IDENTITY,
    project_id           BIGINT      NOT NULL,
    trigger_type         VARCHAR(20) NOT NULL,
    status               VARCHAR(20) NOT NULL,
    applied_at           TIMESTAMPTZ,
    created_at           TIMESTAMPTZ NOT NULL,
    trigger_version_id   BIGINT,
    CONSTRAINT pk_task_update_batches PRIMARY KEY (task_update_batch_id),
    CONSTRAINT fk_task_update_batches_project_id FOREIGN KEY (project_id) REFERENCES projects (project_id),
    CONSTRAINT fk_task_update_batches_trigger_version_id FOREIGN KEY (trigger_version_id)
        REFERENCES document_versions (document_version_id),
    CONSTRAINT ck_task_update_batches_trigger_type CHECK (trigger_type IN ('DECISION', 'NEW_VERSION', 'REQ_ADDED')),
    CONSTRAINT ck_task_update_batches_status CHECK (status IN ('PENDING', 'APPLIED', 'PARTIAL'))
);

CREATE TABLE task_update_items
(
    task_update_item_id  BIGINT GENERATED ALWAYS AS IDENTITY,
    task_update_batch_id BIGINT      NOT NULL,
    change_type          VARCHAR(10) NOT NULL,
    requirement_id       BIGINT,
    task_id              BIGINT,
    proposed             JSONB,
    status               VARCHAR(10) NOT NULL,
    CONSTRAINT pk_task_update_items PRIMARY KEY (task_update_item_id),
    CONSTRAINT fk_task_update_items_task_update_batch_id FOREIGN KEY (task_update_batch_id)
        REFERENCES task_update_batches (task_update_batch_id) ON DELETE CASCADE,
    CONSTRAINT fk_task_update_items_requirement_id FOREIGN KEY (requirement_id)
        REFERENCES requirements (requirement_id),
    CONSTRAINT fk_task_update_items_task_id FOREIGN KEY (task_id) REFERENCES tasks (task_id),
    CONSTRAINT ck_task_update_items_change_type CHECK (change_type IN ('ADD', 'MODIFY', 'DELETE')),
    CONSTRAINT ck_task_update_items_status CHECK (status IN ('PENDING', 'APPLIED', 'SKIPPED'))
);

CREATE TABLE github_repos
(
    github_repo_id     BIGINT GENERATED ALWAYS AS IDENTITY,
    project_id         BIGINT       NOT NULL,
    owner              VARCHAR(100) NOT NULL,
    name               VARCHAR(100) NOT NULL,
    access_token_enc   VARCHAR(500) NOT NULL,
    webhook_secret_enc VARCHAR(200) NOT NULL,
    created_at         TIMESTAMPTZ  NOT NULL,
    CONSTRAINT pk_github_repos PRIMARY KEY (github_repo_id),
    CONSTRAINT fk_github_repos_project_id FOREIGN KEY (project_id) REFERENCES projects (project_id),
    CONSTRAINT uq_github_repos_project_id UNIQUE (project_id)
);

CREATE TABLE pull_requests
(
    pull_request_id BIGINT GENERATED ALWAYS AS IDENTITY,
    github_repo_id  BIGINT       NOT NULL,
    number          INT          NOT NULL,
    title           VARCHAR(300) NOT NULL,
    branch          VARCHAR(255),
    author_login    VARCHAR(100),
    state           VARCHAR(10)  NOT NULL,
    review_state    VARCHAR(20),
    checks_state    VARCHAR(10),
    url             VARCHAR(500) NOT NULL,
    merged_at       TIMESTAMPTZ,
    updated_at      TIMESTAMPTZ  NOT NULL,
    CONSTRAINT pk_pull_requests PRIMARY KEY (pull_request_id),
    CONSTRAINT fk_pull_requests_github_repo_id FOREIGN KEY (github_repo_id) REFERENCES github_repos (github_repo_id),
    CONSTRAINT uq_pull_requests_github_repo_id_number UNIQUE (github_repo_id, number),
    CONSTRAINT ck_pull_requests_state CHECK (state IN ('OPEN', 'MERGED', 'CLOSED')),
    CONSTRAINT ck_pull_requests_review_state CHECK (review_state IN ('APPROVED', 'CHANGES_REQUESTED', 'NONE')),
    CONSTRAINT ck_pull_requests_checks_state CHECK (checks_state IN ('SUCCESS', 'FAILURE', 'PENDING'))
);

CREATE INDEX idx_pull_requests_github_repo_id_state ON pull_requests (github_repo_id, state);

CREATE TABLE task_pull_requests
(
    task_id         BIGINT      NOT NULL,
    pull_request_id BIGINT      NOT NULL,
    link_type       VARCHAR(10) NOT NULL,
    CONSTRAINT pk_task_pull_requests PRIMARY KEY (task_id, pull_request_id),
    CONSTRAINT fk_task_pull_requests_task_id FOREIGN KEY (task_id) REFERENCES tasks (task_id) ON DELETE CASCADE,
    CONSTRAINT fk_task_pull_requests_pull_request_id FOREIGN KEY (pull_request_id)
        REFERENCES pull_requests (pull_request_id) ON DELETE CASCADE,
    CONSTRAINT ck_task_pull_requests_link_type CHECK (link_type IN ('AUTO', 'MANUAL'))
);

CREATE TABLE events
(
    event_id          BIGINT GENERATED ALWAYS AS IDENTITY,
    project_id        BIGINT       NOT NULL,
    owner_id          BIGINT       NOT NULL,
    title             VARCHAR(200) NOT NULL,
    visibility        VARCHAR(10)  NOT NULL,
    start_date        DATE         NOT NULL,
    end_date          DATE         NOT NULL,
    start_time        TIME,
    end_time          TIME,
    memo              TEXT,
    interview_slot_id BIGINT,
    created_at        TIMESTAMPTZ  NOT NULL,
    CONSTRAINT pk_events PRIMARY KEY (event_id),
    CONSTRAINT fk_events_project_id FOREIGN KEY (project_id) REFERENCES projects (project_id),
    CONSTRAINT fk_events_owner_id FOREIGN KEY (owner_id) REFERENCES users (user_id),
    -- 면접 시간이 삭제되면 그 면접 일정도 함께 삭제
    CONSTRAINT fk_events_interview_slot_id FOREIGN KEY (interview_slot_id)
        REFERENCES interview_slots (interview_slot_id) ON DELETE CASCADE,
    -- 같은 날이면 시작 · 종료 시간이 둘 다 있을 때 시간 순서까지 확인
    CONSTRAINT ck_events_end_date CHECK (start_date < end_date
        OR (start_date = end_date AND (start_time IS NULL OR end_time IS NULL OR start_time <= end_time))),
    CONSTRAINT ck_events_visibility CHECK (visibility IN ('TEAM', 'PERSONAL'))
);

CREATE INDEX idx_events_interview_slot_id ON events (interview_slot_id);
