-- 팀 규칙을 적용할 프로젝트. all_projects가 true면 팀의 모든 프로젝트(기존 규칙 · 기본), false면 team_rule_projects에 고른 프로젝트만
ALTER TABLE team_rules ADD COLUMN all_projects BOOLEAN NOT NULL DEFAULT true;

CREATE TABLE team_rule_projects
(
    team_rule_id BIGINT NOT NULL,
    project_id   BIGINT NOT NULL,
    CONSTRAINT pk_team_rule_projects PRIMARY KEY (team_rule_id, project_id),
    CONSTRAINT fk_team_rule_projects_team_rule_id FOREIGN KEY (team_rule_id) REFERENCES team_rules (team_rule_id) ON DELETE CASCADE,
    CONSTRAINT fk_team_rule_projects_project_id FOREIGN KEY (project_id) REFERENCES projects (project_id) ON DELETE CASCADE
);

CREATE INDEX idx_team_rule_projects_project_id ON team_rule_projects (project_id);
