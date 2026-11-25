-- 팀 이름을 기본 이름("이름의 팀")에서 처음 바꾼 때. 한 번 정하면 기본 이름으로 되돌려도 시작하기의 팀 이름 단계는 끝난 것으로 둠 (TC-5)
ALTER TABLE teams ADD COLUMN named_at TIMESTAMPTZ;

-- 이미 기본 이름이 아닌 팀은 정한 것으로
UPDATE teams t
SET named_at = t.created_at
WHERE NOT EXISTS (
    SELECT 1 FROM team_members tm
    JOIN users u ON u.user_id = tm.user_id
    WHERE tm.team_id = t.team_id AND tm.is_owner AND t.name = u.name || '의 팀'
);
