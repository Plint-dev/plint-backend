-- 마이페이지: 프로필 이미지(저장 위치)와 홈 대시보드 칸 구성 (관리자 공지 칸은 고정이라 나머지 칸만)
ALTER TABLE users ADD COLUMN profile_image_key VARCHAR(500);
ALTER TABLE users ADD COLUMN home_widgets TEXT[];
