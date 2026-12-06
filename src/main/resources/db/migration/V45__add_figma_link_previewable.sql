-- 피그마가 파일 정보를 돌려줬는지(= "링크가 있는 누구나 보기"로 공유됨). 썸네일이 아직 없는 새 파일도 볼 수 있으면 true
ALTER TABLE figma_links ADD COLUMN previewable BOOLEAN NOT NULL DEFAULT FALSE;
UPDATE figma_links SET previewable = (file_name IS NOT NULL OR thumbnail_url IS NOT NULL);
