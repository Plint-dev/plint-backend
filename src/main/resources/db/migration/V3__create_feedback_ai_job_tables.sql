-- 사용자 피드백 · AI 작업 (ERD 2-4)

CREATE TABLE feedback_settings
(
    project_id        BIGINT      NOT NULL,
    form_slug         VARCHAR(40) NOT NULL,
    form_receiving    BOOLEAN     NOT NULL DEFAULT true,
    auto_collect      BOOLEAN     NOT NULL DEFAULT false,
    app_store_id      VARCHAR(100),
    play_store_id     VARCHAR(100),
    last_collected_at TIMESTAMPTZ,
    CONSTRAINT pk_feedback_settings PRIMARY KEY (project_id),
    CONSTRAINT fk_feedback_settings_project_id FOREIGN KEY (project_id)
        REFERENCES projects (project_id) ON DELETE CASCADE,
    CONSTRAINT uq_feedback_settings_form_slug UNIQUE (form_slug)
);

CREATE TABLE feedback_topics
(
    feedback_topic_id BIGINT GENERATED ALWAYS AS IDENTITY,
    project_id        BIGINT       NOT NULL,
    name              VARCHAR(100) NOT NULL,
    CONSTRAINT pk_feedback_topics PRIMARY KEY (feedback_topic_id),
    CONSTRAINT fk_feedback_topics_project_id FOREIGN KEY (project_id) REFERENCES projects (project_id)
);

CREATE TABLE feedbacks
(
    feedback_id       BIGINT GENERATED ALWAYS AS IDENTITY,
    project_id        BIGINT      NOT NULL,
    feedback_topic_id BIGINT,
    source            VARCHAR(20) NOT NULL,
    external_id       VARCHAR(100),
    content           TEXT        NOT NULL,
    category          VARCHAR(20),
    is_spam           BOOLEAN     NOT NULL DEFAULT false,
    written_at        TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_feedbacks PRIMARY KEY (feedback_id),
    CONSTRAINT fk_feedbacks_project_id FOREIGN KEY (project_id) REFERENCES projects (project_id),
    CONSTRAINT fk_feedbacks_feedback_topic_id FOREIGN KEY (feedback_topic_id)
        REFERENCES feedback_topics (feedback_topic_id),
    -- 같은 앱을 여러 프로젝트에 연결해도 프로젝트마다 리뷰를 따로 저장
    CONSTRAINT uq_feedbacks_project_id_source_external_id UNIQUE (project_id, source, external_id),
    CONSTRAINT ck_feedbacks_source CHECK (source IN ('FORM', 'APP_STORE', 'PLAY_STORE')),
    CONSTRAINT ck_feedbacks_category CHECK (category IN ('BUG', 'INCONVENIENCE', 'SUGGESTION', 'POSITIVE'))
);

CREATE INDEX idx_feedbacks_topic_written ON feedbacks (project_id, feedback_topic_id, written_at) WHERE NOT is_spam;

CREATE TABLE ai_jobs
(
    ai_job_id     BIGINT GENERATED ALWAYS AS IDENTITY,
    project_id    BIGINT      NOT NULL,
    kind          VARCHAR(30) NOT NULL,
    target_id     BIGINT,
    status        VARCHAR(10) NOT NULL,
    error_message TEXT,
    raw_response  JSONB,
    created_at    TIMESTAMPTZ NOT NULL,
    finished_at   TIMESTAMPTZ,
    CONSTRAINT pk_ai_jobs PRIMARY KEY (ai_job_id),
    CONSTRAINT fk_ai_jobs_project_id FOREIGN KEY (project_id) REFERENCES projects (project_id),
    CONSTRAINT ck_ai_jobs_kind CHECK (kind IN (
        'DOC_ANALYZE', 'REVERIFY', 'VERSION_MATCH', 'ISSUE_OPTIONS', 'PRECHECK',
        'TASK_GENERATE', 'TASK_UPDATE', 'FEEDBACK_CLASSIFY', 'RULE_RECHECK')),
    CONSTRAINT ck_ai_jobs_status CHECK (status IN ('QUEUED', 'RUNNING', 'DONE', 'FAILED'))
);
