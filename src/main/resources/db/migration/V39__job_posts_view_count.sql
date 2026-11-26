-- 모집 공고 조회 수. 목록의 조회순 정렬에 씀 (다른 팀 사람이 상세를 열 때마다 1씩)
ALTER TABLE job_posts ADD COLUMN view_count INTEGER NOT NULL DEFAULT 0;
