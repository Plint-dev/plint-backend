-- 모집 공고: 진행 단계 · 주당 시간 삭제, 기간은 달 단위 (그 달 1일로 저장, 시작 · 끝 각각 미정 가능)
-- 지원용 프로필: 가능 시간 삭제

ALTER TABLE job_posts DROP CONSTRAINT ck_job_posts_stage;
ALTER TABLE job_posts DROP CONSTRAINT ck_job_posts_hours_per_week;
ALTER TABLE job_posts DROP COLUMN stage;
ALTER TABLE job_posts DROP COLUMN hours_per_week;

UPDATE job_posts
SET period_start = date_trunc('month', period_start)::date,
    period_end   = date_trunc('month', period_end)::date
WHERE period_start IS NOT NULL
   OR period_end IS NOT NULL;

ALTER TABLE applicant_profiles DROP COLUMN available_hours;
