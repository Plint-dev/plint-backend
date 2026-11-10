-- 지원서 임시 저장(DRAFT)은 개인정보 동의 전에도 저장할 수 있게 (제출할 때 동의 시각을 채움)
ALTER TABLE applications ALTER COLUMN consent_at DROP NOT NULL;
