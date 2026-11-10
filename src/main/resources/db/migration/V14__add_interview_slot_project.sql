-- 면접 시간을 연 프로젝트 (헤더에서 고른 프로젝트). 지원자가 시간을 고르면 이 프로젝트에 면접 일정을 만듦
ALTER TABLE interview_slots ADD COLUMN project_id BIGINT;
ALTER TABLE interview_slots
    ADD CONSTRAINT fk_interview_slots_project_id FOREIGN KEY (project_id) REFERENCES projects (project_id);
