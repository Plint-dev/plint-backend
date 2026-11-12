-- 갱신안 적용 알림은 실행 취소 시간(5초)이 지난 뒤 한 번만 보냄
ALTER TABLE task_update_batches ADD COLUMN notified_at TIMESTAMPTZ;
