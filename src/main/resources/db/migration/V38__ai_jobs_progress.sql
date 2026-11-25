-- 기획서 분석 진행률 (0~100). 원문 검토에서 몇 % 진행했는지 보여 줌
ALTER TABLE ai_jobs ADD COLUMN progress INTEGER NOT NULL DEFAULT 0;
