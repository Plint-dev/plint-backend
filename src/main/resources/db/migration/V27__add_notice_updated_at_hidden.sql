-- 관리자 공지 수정 시각 (NOTICE-04, 수정 안 했으면 NULL) · 숨김 (NOTICE-06, 숨기면 사용자 화면에서만 빠짐)
ALTER TABLE notices ADD COLUMN updated_at TIMESTAMPTZ;
ALTER TABLE notices ADD COLUMN hidden BOOLEAN NOT NULL DEFAULT false;
