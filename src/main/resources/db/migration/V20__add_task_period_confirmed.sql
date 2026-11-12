-- 기간: AI가 예상 일수로 정한 기간은 미확정, 사람이 고치거나 확인하면 확정
ALTER TABLE tasks ADD COLUMN period_confirmed BOOLEAN NOT NULL DEFAULT true;
