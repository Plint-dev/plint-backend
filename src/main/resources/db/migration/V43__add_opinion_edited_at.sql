-- 의견을 고친 시각. 답한 시각(answered_at)은 처음 보낸 시각 그대로 두고, 고치면 여기에 남김
ALTER TABLE opinions ADD COLUMN edited_at TIMESTAMPTZ;
