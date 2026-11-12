#!/usr/bin/env bash
# 운영 서버(~/plint/deploy.sh)에 두고, 배포 전용 SSH 키의 강제 명령으로만 실행됨
# (authorized_keys: command="/home/ubuntu/plint/deploy.sh",restrict ssh-ed25519 ...)
# 표준 입력으로 받은 이미지(docker save | gzip)를 올리고 app 컨테이너만 바꿈. 뜨지 않으면 이전 이미지로 되돌림
set -euo pipefail

cd /home/ubuntu/plint
IMAGE=plint-backend
COMPOSE=(docker compose -f compose.prod.yaml)
# 앱이 받으면 4xx를 돌려주는 공개 API. 앱이 아직 안 떴으면 Nginx가 502 · 504
CHECK_URL=https://plint.site/api/v1/webhooks/github
WAIT_SECONDS=180

if docker image inspect "$IMAGE:latest" >/dev/null 2>&1; then
    docker tag "$IMAGE:latest" "$IMAGE:previous"
fi

gunzip | docker load
"${COMPOSE[@]}" up -d --no-build --no-deps app

is_up() {
    local code
    code=$(curl -sk -o /dev/null -w '%{http_code}' --max-time 5 \
        --resolve plint.site:443:127.0.0.1 -X POST "$CHECK_URL" || true)
    [[ "$code" =~ ^[24] ]]
}

for ((i = 0; i < WAIT_SECONDS / 5; i++)); do
    if is_up; then
        docker image prune -f >/dev/null
        echo "배포 완료"
        exit 0
    fi
    sleep 5
done

echo "새 버전이 ${WAIT_SECONDS}초 안에 뜨지 않아 이전 이미지로 되돌립니다" >&2
"${COMPOSE[@]}" logs --tail 80 app >&2 || true
if docker image inspect "$IMAGE:previous" >/dev/null 2>&1; then
    docker tag "$IMAGE:previous" "$IMAGE:latest"
    "${COMPOSE[@]}" up -d --no-build --no-deps app
fi
exit 1
