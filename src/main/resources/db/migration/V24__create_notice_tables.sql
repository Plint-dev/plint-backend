-- 관리자 공지: Plint 운영팀이 올리는 서비스 공지 (점검 · 업데이트 · 안내)와 사용자별 읽음

CREATE TABLE notices
(
    notice_id  BIGINT GENERATED ALWAYS AS IDENTITY,
    kind       VARCHAR(20)  NOT NULL,
    title      VARCHAR(100) NOT NULL,
    content    TEXT         NOT NULL,
    created_by BIGINT       NOT NULL,
    created_at TIMESTAMPTZ  NOT NULL,
    CONSTRAINT pk_notices PRIMARY KEY (notice_id),
    CONSTRAINT fk_notices_created_by FOREIGN KEY (created_by) REFERENCES users (user_id),
    CONSTRAINT ck_notices_kind CHECK (kind IN ('MAINTENANCE', 'UPDATE', 'NOTICE'))
);

CREATE INDEX idx_notices_created_at ON notices (created_at DESC);

-- 사용자가 상세를 연 공지만 남김
CREATE TABLE notice_reads
(
    notice_id BIGINT      NOT NULL,
    user_id   BIGINT      NOT NULL,
    read_at   TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_notice_reads PRIMARY KEY (notice_id, user_id),
    CONSTRAINT fk_notice_reads_notice_id FOREIGN KEY (notice_id) REFERENCES notices (notice_id) ON DELETE CASCADE,
    CONSTRAINT fk_notice_reads_user_id FOREIGN KEY (user_id) REFERENCES users (user_id) ON DELETE CASCADE
);
