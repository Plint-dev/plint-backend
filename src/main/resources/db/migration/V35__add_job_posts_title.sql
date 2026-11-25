-- 모집 공고 제목 (팀당 여러 공고를 동시에 올릴 수 있어 구분용). 기존 공고는 NULL
ALTER TABLE job_posts ADD COLUMN title VARCHAR(60);
