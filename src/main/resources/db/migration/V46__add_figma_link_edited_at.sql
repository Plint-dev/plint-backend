-- 피그마 파일의 마지막 편집 시각 (공개 파일 페이지에서 읽음, 못 읽으면 NULL)
ALTER TABLE figma_links ADD COLUMN figma_edited_at TIMESTAMPTZ;
