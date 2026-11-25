-- 모집 공고 신고 (MAT-26). 한 사람이 한 공고를 한 번만 신고. 공고 팀에는 알리지 않음
CREATE TABLE job_post_reports
(
    job_post_report_id BIGINT GENERATED ALWAYS AS IDENTITY,
    job_post_id        BIGINT      NOT NULL,
    user_id            BIGINT      NOT NULL,
    reason             VARCHAR(500),
    created_at         TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_job_post_reports PRIMARY KEY (job_post_report_id),
    CONSTRAINT fk_job_post_reports_job_post_id FOREIGN KEY (job_post_id) REFERENCES job_posts (job_post_id) ON DELETE CASCADE,
    CONSTRAINT fk_job_post_reports_user_id FOREIGN KEY (user_id) REFERENCES users (user_id) ON DELETE CASCADE,
    CONSTRAINT uq_job_post_reports_job_post_id_user_id UNIQUE (job_post_id, user_id)
);

CREATE INDEX idx_job_post_reports_user_id ON job_post_reports (user_id);
