-- Plint 서비스에 대한 사용자 피드백 (마이페이지에서 보냄, 운영자 화면에서 봄)
CREATE TABLE service_feedbacks
(
    service_feedback_id BIGINT GENERATED ALWAYS AS IDENTITY,
    user_id             BIGINT      NOT NULL,
    kind                VARCHAR(20) NOT NULL,
    content             TEXT        NOT NULL,
    created_at          TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_service_feedbacks PRIMARY KEY (service_feedback_id),
    CONSTRAINT fk_service_feedbacks_user_id FOREIGN KEY (user_id) REFERENCES users (user_id) ON DELETE CASCADE,
    CONSTRAINT ck_service_feedbacks_kind CHECK (kind IN ('INCONVENIENT', 'BUG', 'SUGGESTION', 'ETC'))
);

CREATE INDEX idx_service_feedbacks_user_id ON service_feedbacks (user_id, created_at DESC);
CREATE INDEX idx_service_feedbacks_created_at ON service_feedbacks (created_at DESC);
