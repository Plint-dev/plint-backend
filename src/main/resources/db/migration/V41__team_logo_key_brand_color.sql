-- 팀 로고는 파일 저장소 위치(key)로 저장하고 응답할 때 임시 링크로 바꿈. 지금까지 로고 업로드를 막아 둬서 남은 값은 비움
ALTER TABLE teams RENAME COLUMN logo_url TO logo_key;
UPDATE teams SET logo_key = NULL WHERE logo_key IS NOT NULL;

-- 회사 색상 (#RRGGBB). 없으면 기본 색
ALTER TABLE teams ADD COLUMN brand_color VARCHAR(7);
