-- 프로젝트에 모아 두는 피그마 파일 링크. 파일 이름 · 미리보기는 피그마 oEmbed에서 가져옴
-- 미리보기 이미지 주소는 피그마가 만료 시각을 붙여 주므로 만료되면 다시 받음 (thumbnail_expires_at)
CREATE TABLE figma_links
(
    figma_link_id        BIGINT GENERATED ALWAYS AS IDENTITY,
    project_id           BIGINT        NOT NULL,
    url                  VARCHAR(2000) NOT NULL,
    name                 VARCHAR(100)  NOT NULL,
    kind                 VARCHAR(10)   NOT NULL,
    file_name            VARCHAR(300),
    thumbnail_url        TEXT,
    thumbnail_expires_at TIMESTAMPTZ,
    created_by           BIGINT        NOT NULL,
    created_at           TIMESTAMPTZ   NOT NULL,
    CONSTRAINT pk_figma_links PRIMARY KEY (figma_link_id),
    CONSTRAINT fk_figma_links_project_id FOREIGN KEY (project_id) REFERENCES projects (project_id),
    CONSTRAINT fk_figma_links_created_by FOREIGN KEY (created_by) REFERENCES users (user_id),
    CONSTRAINT uk_figma_links_project_url UNIQUE (project_id, url),
    CONSTRAINT ck_figma_links_kind CHECK (kind IN ('DESIGN', 'PROTOTYPE', 'FIGJAM'))
);

CREATE INDEX idx_figma_links_project_id ON figma_links (project_id);
