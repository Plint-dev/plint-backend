-- 저장소 연결을 끊어도 받은 PR 기록이 남도록 행을 지우지 않고 끊은 시각을 남김.
-- 프로젝트당 연결된 저장소는 하나 (끊은 저장소는 여러 개 남을 수 있음). 끊으면 토큰 · 시크릿은 지움
ALTER TABLE github_repos DROP CONSTRAINT uq_github_repos_project_id;
ALTER TABLE github_repos ALTER COLUMN access_token_enc DROP NOT NULL;
ALTER TABLE github_repos ALTER COLUMN webhook_secret_enc DROP NOT NULL;
ALTER TABLE github_repos ADD COLUMN webhook_id BIGINT;
ALTER TABLE github_repos ADD COLUMN webhook_status VARCHAR(10) NOT NULL DEFAULT 'FAILED';
ALTER TABLE github_repos ADD COLUMN disconnected_at TIMESTAMPTZ;
ALTER TABLE github_repos ADD CONSTRAINT ck_github_repos_webhook_status CHECK (webhook_status IN ('OK', 'FAILED'));
CREATE UNIQUE INDEX uq_github_repos_project_id_connected ON github_repos (project_id) WHERE disconnected_at IS NULL;
