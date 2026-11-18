-- 팀 찾기 지원용 프로필을 1인 1개(users 칸) → 여러 개로. 지원할 때 하나를 골라 보냄
-- 이름 · 이메일 · GitHub 연결(github_login · github_connected)은 계정 하나에 하나라 users에 그대로 둠

CREATE TABLE applicant_profiles
(
    profile_id      BIGINT GENERATED ALWAYS AS IDENTITY,
    user_id         BIGINT       NOT NULL,
    title           VARCHAR(50)  NOT NULL,
    roles           TEXT[]       NOT NULL,
    skills          TEXT[]       NOT NULL DEFAULT '{}',
    available_hours VARCHAR(100),
    work_type       VARCHAR(10),
    portfolio_url   VARCHAR(500),
    github_url      VARCHAR(500),
    is_default      BOOLEAN      NOT NULL DEFAULT false,
    created_at      TIMESTAMPTZ  NOT NULL,
    updated_at      TIMESTAMPTZ  NOT NULL,
    CONSTRAINT pk_applicant_profiles PRIMARY KEY (profile_id),
    CONSTRAINT fk_applicant_profiles_user_id FOREIGN KEY (user_id) REFERENCES users (user_id) ON DELETE CASCADE,
    CONSTRAINT ck_applicant_profiles_work_type CHECK (work_type IN ('ONLINE', 'OFFLINE', 'BOTH'))
);

CREATE INDEX idx_applicant_profiles_user_id ON applicant_profiles (user_id);
-- 기본 프로필은 사람마다 하나
CREATE UNIQUE INDEX uq_applicant_profiles_default ON applicant_profiles (user_id) WHERE is_default;

-- 지금까지 저장한 프로필(역할이 있는 사람)을 기본 프로필로 옮김
INSERT INTO applicant_profiles (user_id, title, roles, skills, available_hours, work_type, portfolio_url, github_url,
                                is_default, created_at, updated_at)
SELECT user_id, '기본 프로필', roles, COALESCE(skills, '{}'), available_hours, work_type, portfolio_url, github_url,
       true, updated_at, updated_at
FROM users
WHERE roles IS NOT NULL AND cardinality(roles) > 0;
