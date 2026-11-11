-- AI가 계속 이상하게 답하는 피드백을 매시간 다시 묻지 않도록 분류 시도 횟수를 셈 (3번 넘으면 미분류로 둠)
ALTER TABLE feedbacks ADD COLUMN classify_attempts SMALLINT NOT NULL DEFAULT 0;
