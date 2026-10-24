# 🌿 브랜치 컨벤션

## 브랜치 이름

`type/작업-요약` 형태로 짓습니다.

```
feat/login-screen
fix/duplicate-notification
refactor/api-client
docs/readme-update
```

- 작업 요약은 **영문 소문자 + 하이픈(-)** 만 사용합니다 (한글 · 대문자 · 언더바 · 공백 ❌)
- 짧고 구체적으로, 2~4단어 정도
- 접두사 `type`은 **커밋 type과 동일한 기준**을 따릅니다

| type       | 사용 시점     | 예시                        |
| ---------- | ------------- | --------------------------- |
| `feat`     | 새로운 기능   | `feat/issue-decision`       |
| `fix`      | 버그 수정     | `fix/token-refresh`         |
| `refactor` | 구조 개선     | `refactor/permission-check` |
| `style`    | 코드 포맷     | `style/apply-prettier`      |
| `docs`     | 문서          | `docs/readme-update`        |
| `test`     | 테스트        | `test/issue-service`        |
| `chore`    | 설정 · 패키지 | `chore/init-project`        |
| `ci`       | CI/CD         | `ci/pr-build-check`         |

| ❌ 나쁜 예          | ✅ 좋은 예                  |
| ------------------- | --------------------------- |
| `jaein-work`        | `feat/login-screen`         |
| `feat/로그인`       | `feat/login-screen`         |
| `Feat/Login_Screen` | `feat/login-screen`         |
| `fix/bug`           | `fix/issue-list-pagination` |

---

## 브랜치 종류

| 브랜치      | 설명                                                                           |
| ----------- | ------------------------------------------------------------------------------ |
| `main`      | 기본 브랜치. 직접 푸시하지 않고 **PR을 통해서만** 변경 (브랜치 보호 규칙 적용) |
| 작업 브랜치 | `type/작업-요약`. 항상 최신 `main`에서 분기                                    |

---

## 작업 흐름

```bash
# 1. 최신 main에서 작업 브랜치 생성
git switch main
git pull
git switch -c feat/login-screen

# 2. 작업 후 커밋 · 푸시
git add .
git commit -m "feat: 로그인 화면 구현"
git push -u origin feat/login-screen
```

3. GitHub에서 PR 작성 (PR 템플릿에 맞춰)
4. 리뷰 · 승인 후 `main`에 머지
5. **머지된 브랜치는 삭제** (GitHub 머지 화면의 Delete branch 버튼)
6. 로컬 정리

```bash
git switch main
git pull
git branch -d feat/login-screen
```

---

## 규칙

- 하나의 브랜치에는 **하나의 작업**만 담습니다 (오래 살아있을수록 충돌이 커짐)
- 오래 유지해야 한다면 주기적으로 `main`을 머지해 최신 상태 유지

```bash
git switch feat/login-screen
git merge main
```

- 다른 사람의 브랜치에는 직접 푸시하지 않습니다 (필요하면 먼저 물어보기)
- 머지된 브랜치는 다시 사용하지 않고, 추가 작업은 새 브랜치에서
