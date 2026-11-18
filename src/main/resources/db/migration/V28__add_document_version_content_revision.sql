-- 같은 버전 원문이 고쳐진 횟수 (같은 날 결정이 오늘의 작은 버전 원문을 이어서 고칠 때 +1).
-- 요구사항 직접 추가(REQ-04)가 화면이 받은 원문과 같은지 확인할 때 씀
ALTER TABLE document_versions ADD COLUMN content_revision INT NOT NULL DEFAULT 0;
