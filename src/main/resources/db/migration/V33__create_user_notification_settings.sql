-- 알림 설정을 팀 단위에서 사람 단위로 (마이페이지 > 알림). 한 사람의 설정이 모든 팀에 적용
-- 알림 종류는 코드(NotificationCatalog)에서 검사. 예전 팀 설정(notification_settings, teams 시간 칸)은 더 쓰지 않음
CREATE TABLE user_notification_settings
(
    user_id BIGINT      NOT NULL,
    type    VARCHAR(40) NOT NULL,
    mode    VARCHAR(10) NOT NULL,
    CONSTRAINT pk_user_notification_settings PRIMARY KEY (user_id, type),
    CONSTRAINT fk_user_notification_settings_user_id FOREIGN KEY (user_id) REFERENCES users (user_id) ON DELETE CASCADE,
    CONSTRAINT ck_user_notification_settings_mode CHECK (mode IN ('INSTANT', 'DIGEST', 'OFF'))
);

ALTER TABLE users ADD COLUMN digest_times TIME[];
ALTER TABLE users ADD COLUMN dnd_start TIME;
ALTER TABLE users ADD COLUMN dnd_end TIME;
ALTER TABLE users ADD CONSTRAINT ck_users_digest_times CHECK (cardinality(digest_times) BETWEEN 1 AND 3
    AND array_has_no_duplicates(digest_times));
