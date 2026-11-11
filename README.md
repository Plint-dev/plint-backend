# plint-backend
> 기획서의 요구사항 충돌을 AI가 찾아 주고, 팀이 이슈로 논의·결정해 원문까지 고치는 기획 검토 서비스, `Plint`의 백엔드 레포지토리입니다.

🔗 **배포 링크** · [API Server](https://) | [Swagger](https://)

## 📚 컨벤션

작업 전에 아래 문서를 확인해주세요.

📝 [커밋 컨벤션](COMMIT_CONVENTION.md)<br>
🌿 [브랜치 컨벤션](BRANCH_CONVENTION.md)<br>
🔀 [PR 템플릿](.github/PULL_REQUEST_TEMPLATE.md)

---

## 📑 목차

<details>
<summary>목차 세부내용 확인하기</summary>

- [plint-backend](#plint-backend)
  - [📚 컨벤션](#-컨벤션)
  - [📑 목차](#-목차)
  - [✨ 주요 기능](#-주요-기능)
    - [👥 사용자 역할](#-사용자-역할)
  - [🛠 기술 스택](#-기술-스택)
  - [📁 폴더 구조](#-폴더-구조)
    - [📌 폴더 사용 기준](#-폴더-사용-기준)
  - [🌿 Git 브랜치 전략](#-git-브랜치-전략)
  - [📝 커밋 컨벤션](#-커밋-컨벤션)
  - [🔀 PR 규칙](#-pr-규칙)
  - [🧩 코드 컨벤션](#-코드-컨벤션)
    - [도메인 용어](#도메인-용어)
    - [네이밍 규칙](#네이밍-규칙)
    - [API 작성 규칙](#api-작성-규칙)
    - [import 순서](#import-순서)
    - [⚠️ 구현 시 유의사항](#-구현-시-유의사항)
  - [⚙️ 개발환경 세팅](#-개발환경-세팅)
    - [요구 사항](#요구-사항)
    - [설치 및 실행](#설치-및-실행)
    - [스크립트](#스크립트)
    - [환경 변수](#환경-변수)

</details>

---

## ✨ 주요 기능

| 기능 | 설명 |
| --- | --- |
| 인증 | 이메일 가입(인증 코드) · Google OAuth2, JWT (Access 30분 / Refresh 14일, httpOnly 쿠키) |
| 팀 · 멤버 | 초대 링크(3일 만료) → 대표 관리자 승인, 관리자 지정 · 해제 · 대표 위임 |
| 기획서 · 버전 | PDF 업로드(S3) · 텍스트 추출 · 추출 확인, 버전(`v2.1`) 관리, 새 버전 매칭 (안 바뀐 문단은 그대로 옮기고 바뀐 문단만 다시 추출, 애매한 짝만 사람 확인) |
| AI 분석 | 요구사항 추출 · 충돌 탐지 · 참고 선택지 · 태스크 생성 · 피드백 분류 — `ai_jobs`로 비동기 처리 |
| 충돌 후보 검색 | 요구사항 문장 임베딩(pgvector, `VECTOR(1536)`) 유사도로 후보를 좁힌 뒤 AI 판단 |
| 이슈 · 결정 | 담당자 기본값 자동 지정, 의견 요청 · 의견, 승인 시 수정안을 원문 새 버전에 반영 |
| 태스크 · GitHub | 기획 변경 → 태스크 갱신안 생성, 적용 · 실행 취소(5초), GitHub 웹훅으로 PR 상태 동기화 |
| 사용자 피드백 | 공개 폼 수신, 앱스토어 리뷰 매일 03:00 자동 수집 (구글 플레이는 후기능), AI 분류 · 주제 묶기 · 스팸 · 급증 계산 |
| 팀 규칙 | 규칙 추가 · 수정 시 팀의 모든 프로젝트 자동 재검사, 수정 · 끄기 · 삭제 시 위반 이슈 담당자에게 알림 (이슈는 사람이 닫음) |
| 알림 | 화면 알림 + 메일 발송함(`mail_outbox`), 종류별 즉시 / 요약 / 끄기 · 방해 금지 시간 |
| 팀원 모집 · 팀 찾기 | 공고 · 지원 · 면접 시간, 합격 시 팀 초대 자동 생성, 보관 기간 지난 지원서 삭제 배치 |

### 👥 사용자 역할

권한은 **역할(관리자 여부)** 과 **직무** 두 축으로 정합니다. 둘은 서로 독립입니다.

| 역할 | DB | 권한 |
| --- | --- | --- |
| 대표 관리자 | `team_members.is_owner = true` | 관리자 권한 + 초대 · 멤버 승인, 관리자 추가 · 해제 · 대표 위임, 팀 규칙 · 팀 설정 · 피드백 설정, 팀원 모집 공고 (팀당 1명) |
| 관리자 | `team_members.is_admin = true` | 이슈 승인 / 반려 / 보류, 의견 요청, 담당자 · 결정 기한 변경 (여러 명 가능) |
| 제안자 | `is_admin = false` | 이슈 올리기, 의견 요청 받은 이슈에 의견 쓰기 |

| 직무 (`team_member_jobs`) | 접근 가능한 API |
| --- | --- |
| 기획 `PLANNER` | 기획서 · 요구사항 API |
| 개발 `FRONTEND` · `BACKEND` | 태스크 · GitHub API |
| 디자인 `DESIGN` · QA `QA` | 이슈 API만 |

- 직무가 없으면 해당 API는 **403** (관리자여도 동일)
- 기획서 · 새 버전 올리기, 원문 수정, 요구사항 추가 · 우선순위 확정, 요구사항이 걸린 이슈 결정은 **관리자 + 기획**만
- 권한 표기(공개 / 로그인 / 멤버 / 기획 / 개발 / 관리자 / 관리자 기획 / 대표 / 본인)는 API 명세서 1-3과 같습니다

---

## 🛠 기술 스택

| 구분 | 사용 기술                                        |
| --- |----------------------------------------------|
| Language | Java `21`                                    |
| Framework | Spring Boot `4.x`                            |
| Security | Spring Security, OAuth2 Client (Google), JWT |
| ORM | Spring Data JPA (Hibernate)                  |
| Database | PostgreSQL `16` + pgvector                   |
| AI | Anthropic Claude (분석) · OpenAI (임베딩)        |
| Storage | AWS S3 (기획서 원본 PDF · 팀 로고)                   |
| Mail | Spring Mail                                  |
| API 문서 | springdoc-openapi (Swagger UI)               |
| Build | Gradle                                       |
| Infra | Docker, AWS                                  |

**선택 이유**

| 기술 | 이유 |
| --- | --- |
| PostgreSQL + pgvector | 요구사항 임베딩을 같은 DB에 두고 HNSW 인덱스로 충돌 후보 · 버전 매칭 · PR 추천 검색 — 별도 벡터 DB 불필요 |
| JSONB · `TEXT[]` | 편집기 원문(`content`) · AI 원본 응답 · 여러 값(직무, 분야)을 테이블 분리 없이 저장 |
| 비동기 AI 작업 (`ai_jobs`) | AI 호출이 길고 실패할 수 있음 → `202 + jobId`로 바로 응답, 진행 · 실패 상태를 한 테이블로 관리, 원본 응답 저장으로 재호출 방지 |
| 메일 발송함 (`mail_outbox`) | 요약 시간 · 방해 금지 시간에 맞춰 보내고, 실행 취소된 작업의 메일은 `CANCELED` 처리 |

---

## 📁 폴더 구조

```
plint-backend/
├── src/
│   ├── main/
│   │   ├── java/com/plint/
│   │   │   ├── PlintApplication.java
│   │   │   │
│   │   │   ├── global/                   # 도메인과 무관한 공통 코드
│   │   │   │   ├── config/               # Security, JPA, Async, Scheduling, Swagger 설정
│   │   │   │   ├── security/             # JWT 필터 · 토큰 발급, OAuth2 핸들러
│   │   │   │   ├── auth/                 # 권한 확인 (관리자 · 직무 · 대표)
│   │   │   │   ├── response/             # ApiResponse, PageResponse
│   │   │   │   ├── error/                # ErrorCode, BusinessException, GlobalExceptionHandler
│   │   │   │   └── entity/               # BaseTimeEntity (created_at · updated_at)
│   │   │   │
│   │   │   ├── infra/                    # 외부 연동
│   │   │   │   ├── ai/                   # OpenAI 호출 · 프롬프트 · 임베딩
│   │   │   │   ├── storage/              # S3 업로드 · 다운로드
│   │   │   │   ├── mail/                 # 메일 발송
│   │   │   │   ├── github/               # GitHub API · 웹훅 서명 확인
│   │   │   │   └── crypto/               # AES-256 암호화 (토큰 · 시크릿)
│   │   │   │
│   │   │   └── domain/                   # 도메인 단위 (controller / service / repository / entity / dto)
│   │   │       ├── auth/                 # 가입 · 로그인 · 이메일 인증 · 초대 수락
│   │   │       ├── user/                 # 회원 · 개인 설정
│   │   │       ├── team/                 # 팀 · 멤버 · 직무 · 초대 · 메뉴 권한
│   │   │       ├── project/              # 프로젝트 · 홈
│   │   │       ├── document/             # 기획서 버전 · 섹션 · 추출 확인
│   │   │       ├── version/              # 새 버전 올리기 · 앞 버전과 매칭 · 확인 · 재검사
│   │   │       ├── requirement/          # 요구사항 · 문장 · 확인 기록
│   │   │       ├── issue/                # 이슈 · 선택지 · 의견 요청 · 의견
│   │   │       ├── decision/             # 결정 · 수정안 · 버전별 결정 상태
│   │   │       ├── task/                 # 태스크 · 갱신안
│   │   │       ├── github/               # 저장소 · PR · 커밋 연결
│   │   │       ├── schedule/             # 일정
│   │   │       ├── feedback/             # 피드백 설정 · 수집 · 주제
│   │   │       ├── teamrule/             # 팀 규칙
│   │   │       ├── notification/         # 알림 · 알림 설정 · 메일 발송함
│   │   │       ├── matching/             # 프로필 · 공고 · 지원 · 면접 시간
│   │   │       └── aijob/                # AI 작업 상태 · 재시도
│   │   │
│   │   └── resources/
│   │       ├── application.yml           # 공통 설정
│   │       ├── application-local.yml     # 로컬 (커밋 금지 값은 환경 변수로)
│   │       ├── application-prod.yml
│   │       └── db/migration/             # 스키마 · 코드 CHECK · 인덱스 SQL
│   │
│   └── test/java/com/plint/
│
├── compose.yaml                          # 로컬 PostgreSQL + pgvector · Redis
├── .env.example
├── build.gradle
├── settings.gradle
└── README.md
```

### 📌 폴더 사용 기준

| 폴더 | 기준 |
| --- | --- |
| `domain/` | 도메인마다 `controller` / `service` / `repository` / `entity` / `dto` 배치 |
| `global/` | 두 개 이상 도메인이 쓰는 공통 코드만, 특정 도메인 로직 금지 |
| `infra/` | 외부 서비스(OpenAI · S3 · 메일 · GitHub) 호출은 여기서만, `domain/`은 인터페이스로 사용 |
| `controller` | 요청 검증 · 응답 변환만, 비즈니스 로직은 `service`에 |
| `entity` | 다른 도메인 엔티티는 ID로 참조하는 것을 우선, 양방향 연관관계는 꼭 필요할 때만 |
| `db/migration/` | 테이블 · 제약 · 인덱스 변경은 SQL 파일로 남김, 운영에서 `ddl-auto` 사용 금지 |

---

## 🌿 Git 브랜치 전략

브랜치 이름은 `type/작업-요약` 형태로 짓습니다. 작업 요약은 **영문 소문자 + 하이픈(-)** 을 사용합니다.

```
feat/login-api
fix/duplicate-notification
refactor/issue-service
docs/readme-update
```

- **`main`**: 기본 브랜치. 직접 푸시하지 않고 **PR을 통해서만** 변경합니다 (브랜치 보호 규칙 적용 중)
- **작업 브랜치**: 항상 최신 `main`에서 분기해서 작업합니다
- 접두사 `type`은 **커밋 type과 동일한 기준**을 따릅니다 (`feat` `fix` `refactor` `style` `docs` `test` `chore` `ci`)

**작업 흐름**

1. 최신 `main`에서 작업 브랜치 생성 (`git switch main && git pull && git switch -c feat/login-api`)
2. 작업 후 커밋 · 푸시 (커밋 컨벤션 준수)
3. PR 작성 (PR 템플릿에 맞춰)
4. 리뷰 · 승인 후 `main`에 머지
5. **머지된 브랜치는 삭제** (GitHub 머지 화면의 Delete branch 버튼)

- 하나의 브랜치에는 **하나의 작업**만 담습니다 (오래 살아있을수록 충돌이 커짐)
- 오래 유지해야 한다면 주기적으로 `main`을 머지해 최신 상태 유지

> 자세한 내용은 [브랜치 컨벤션](BRANCH_CONVENTION.md) 참고

---

## 📝 커밋 컨벤션

기본 형식은 `type: 작업 요약` 입니다.

- 제목은 **한글로 작성해도 됩니다** (팀 기본은 한글)
- 제목은 50자 이내로, 마침표 없이 끝냅니다
- "추가했음", "수정함" 같은 과거형보다 **"추가", "수정" 같은 명사형**으로 끝냅니다
- 제목만으로 부족하면 한 줄 비우고 본문 작성 — **무엇을**은 제목에, **왜**는 본문에

```
feat: 이메일 로그인 API 구현
fix: 알림 메일 중복 발송 수정
docs: PR 템플릿 추가
```

| type | 사용 시점 |
| --- | --- |
| `feat` | 새로운 기능 추가 |
| `fix` | 버그 수정 |
| `refactor` | 기능 변화 없는 코드 구조 개선 |
| `style` | 코드 포맷팅 등 (동작 변화 없음) |
| `docs` | 문서 추가/수정 (README, 템플릿 등) |
| `test` | 테스트 코드 추가/수정 |
| `chore` | 빌드 설정, 의존성 관리 등 잡무 |
| `ci` | CI/CD 워크플로우 관련 변경 |

- 하나의 커밋에는 **하나의 목적**만 담습니다 (여러 type이 섞이면 커밋 분리)
- PR 제목도 커밋과 같은 `type: 작업 요약` 형식을 사용합니다

> 자세한 내용은 [커밋 컨벤션](COMMIT_CONVENTION.md) 참고

---

## 🔀 PR 규칙

- PR 제목은 커밋과 같은 `type: 작업 요약` 형식 (예: `feat: 이메일 로그인 API 구현`)
- PR 생성 시 [PR 템플릿](.github/PULL_REQUEST_TEMPLATE.md)이 자동으로 불러와집니다. 아래 항목을 채워주세요.

| 섹션 | 작성 내용 |
| --- | --- |
| 📋 작업 내용 | 이 PR에서 한 작업을 한두 문장으로 요약 |
| 🔍 주요 변경 사항 | 주요 변경 사항을 목록으로 |
| 🔌 API · DB | 추가 · 변경한 API ID(예: `ISS-10`)와 테이블 · 컬럼, 명세서와 다르게 구현한 부분과 이유 |
| 🧪 테스트 방법 | 리뷰어가 변경을 확인하는 방법 (Swagger · 요청 예시, 권한별 확인 결과) |
| 🔗 관련 이슈 | 관련 이슈 연결 (예: `Closes #12`) |
| 💬 리뷰어에게 | 집중 리뷰 요청·고민 지점 (없으면 삭제) |
| ✅ 체크리스트 | 커밋 컨벤션 · 빌드 · 테스트 통과 · 디버그 출력 제거 · 주석 정리 · 이슈 연결 |

- 리뷰 · 승인 후 `main`에 머지하고 **머지된 브랜치는 삭제**합니다

---

## 🧩 코드 컨벤션

### 도메인 용어

한글 개념과 코드 표기를 1:1로 고정합니다. 같은 대상을 다르게 부르면 API·엔티티·테이블명이 전부 어긋납니다.

| 개념 | 클래스 | 테이블 | 비고 |
| --- | --- | --- | --- |
| 회원 | `User` | `users` | |
| 팀 | `Team` | `teams` | 권한 단위 |
| 팀 멤버 | `TeamMember` | `team_members` | |
| 관리자 | — | `is_admin` | "결정자" 용어 사용 금지 |
| 대표 관리자 | — | `is_owner` | |
| 제안자 | — | `is_admin = false` | 별도 표기 없음 |
| 직무 | `Job` (enum) | `team_member_jobs` | `PLANNER` `FRONTEND` `BACKEND` `DESIGN` `QA` |
| 분야 | `Field` (enum) | `fields TEXT[]` | `POLICY` `UX` `TECH` |
| 프로젝트 | `Project` | `projects` | |
| 기획서 버전 | `DocumentVersion` | `document_versions` | |
| 요구사항 | `Requirement` | `requirements` | 번호(`req_no`) — 버전이 바뀌어도 그대로 |
| 요구사항 문장 | `RequirementRevision` | `requirement_revisions` | 버전마다 바뀌는 문장 + 임베딩 |
| 이슈 | `Issue` | `issues` | `conflict` 혼용 금지 |
| 결정 | `Decision` | `decisions` | |
| 의견 · 의견 요청 | `IssueOpinion` · `OpinionRequest` | `issue_opinions` · `opinion_requests` | |
| 태스크 | `Task` | `tasks` | |
| 태스크 갱신안 | `TaskUpdateBatch` · `TaskUpdateItem` | `task_update_batches` · `task_update_items` | |
| 일정 | `Event` | `events` | |
| 사용자 피드백 | `Feedback` | `feedbacks` | |
| 팀 규칙 | `TeamRule` | `team_rules` | |
| 모집 공고 · 지원 | `JobPost` · `Application` | `job_posts` · `applications` | |
| AI 작업 | `AiJob` | `ai_jobs` | |

### 네이밍 규칙

| 대상 | 규칙 | 예시 |
| --- | --- | --- |
| 패키지 | 소문자, 단어 붙여 씀 | `com.plint.domain.teamrule` |
| 클래스 | PascalCase | `IssueService`, `IssueController` |
| 요청 · 응답 DTO | 동작 + `Request` / `Response` | `IssueCreateRequest`, `IssueDetailResponse` |
| 메서드 · 변수 | camelCase | `decideIssue`, `assigneeId` |
| 불리언 | `is` / `has` / `can` 접두 | `isAdmin`, `hasInterview` |
| 상수 | UPPER_SNAKE_CASE | `MAX_FILE_SIZE_MB` |
| 코드 값 enum | UPPER_SNAKE_CASE, DB 설계서 6장과 같은 값 | `IssueStatus.DISCUSSION` |
| 테이블 · 컬럼 | snake_case, 테이블은 복수형 | `team_members.is_admin` |
| 제약 · 인덱스 | `pk_` `fk_` `uq_` `ck_` `idx_` 접두 | `idx_issues_project_id_status_deadline` |
| URL | 소문자 kebab-case, 복수 명사 | `/opinion-requests`, `/task-updates` |
| JSON 필드 | camelCase | `assigneeId`, `reqNo` |

### API 작성 규칙

- 경로는 `/api/v1` 아래, 한 컨트롤러 = 한 도메인
- 응답은 항상 `ApiResponse`로 감싸고, 목록은 `PageResponse` (`page`는 1부터, `size` 기본 10 · 최대 50)
- 에러는 `BusinessException(ErrorCode.XXX)`로 던지고 `GlobalExceptionHandler`에서 공통 형식으로 변환

**공통 응답 형식** — 성공 · 실패 모두 같은 구조, 실패 시 `data`는 `null`

```json
{ "success": true,  "code": "COMMON_200_OK", "message": "요청이 성공했습니다.", "data": { "issueId": 1 } }
{ "success": false, "code": "ISSUE_403_CANNOT_DECIDE", "message": "이 이슈를 결정할 권한이 없습니다.", "data": null }
```

**에러 코드** — `도메인_상태_이유` (예: `ISSUE_403_CANNOT_DECIDE`, `COMMON_400_VALIDATION`)

- `ErrorCode` enum 이름이 그대로 응답 `code`, HTTP 상태는 코드 가운데 숫자와 일치
- 도메인별로 주석으로 구분해 추가, 여러 도메인이 쓰는 에러만 `COMMON_`
- 시큐리티 필터 단계 401 · 403도 `SecurityErrorHandler`가 같은 형식으로 응답

- 권한 확인은 `global/auth`의 공통 메서드로만 — 서비스마다 `isAdmin` · 직무 조건을 따로 조합하지 않음
- 엔티티를 그대로 응답하지 않고 DTO로 변환
- 조회 서비스는 `@Transactional(readOnly = true)`
- 엔티티에 `@Setter` 금지, 상태 변경은 의미 있는 메서드로 (`issue.decide(...)`)

```java
// ✅ 올바른 예시
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1")
public class IssueController {

    private final IssueService issueService;

    @PostMapping("/issues/{issueId}/decision")
    public ApiResponse<DecisionResponse> decide(
            @AuthenticationPrincipal LoginUser loginUser,
            @PathVariable Long issueId,
            @Valid @RequestBody DecisionRequest request
    ) {
        return ApiResponse.success(issueService.decide(loginUser.id(), issueId, request));
    }
}
```

```java
@Service
@RequiredArgsConstructor
public class IssueService {

    private final IssueRepository issueRepository;
    private final TeamPermission teamPermission;

    @Transactional
    public DecisionResponse decide(Long userId, Long issueId, DecisionRequest request) {
        Issue issue = issueRepository.findById(issueId)
                .orElseThrow(() -> new BusinessException(ErrorCode.ISSUE_404_NOT_FOUND));

        // 요구사항이 걸린 이슈 = 관리자 + 기획, 안 걸린 이슈 = 관리자
        teamPermission.checkCanDecide(userId, issue);

        if (issue.isDecided()) {
            throw new BusinessException(ErrorCode.ISSUE_409_ALREADY_DECIDED);
        }

        Decision decision = issue.decide(userId, request.result(), request.reason());
        return DecisionResponse.from(decision);
    }
}
```

### import 순서

```java
// 1. Java 표준
import java.time.LocalDate;
import java.util.List;

// 2. 외부 라이브러리 (Spring, Jakarta, Lombok, ...)
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;

// 3. 내부 (com.plint)
import com.plint.domain.issue.entity.Issue;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
```

- 와일드카드 import(`*`) 금지
- 사용하지 않는 import는 커밋 전에 정리 (IntelliJ `Optimize Imports`)

### ⚠️ 구현 시 유의사항

기획 단계에서 확정된 제약입니다.

| 항목 | 제약 |
| --- | --- |
| 권한 | 관리자 여부 × 직무 두 축으로 확인. 요구사항 API는 기획, 태스크 API는 개발 직무가 없으면 403 |
| 이슈 결정 | 요구사항이 걸린 이슈 = 관리자 + 기획, 안 걸린 이슈 = 관리자 누구나. 이미 결정된 이슈는 409 |
| 이슈 담당자 기본값 | 요구사항이 걸리면 관리자 기획자, 아니면 타입 기준(기획 · 정책 · 디자인 → 관리자 기획자 / 개발 · QA → 관리자 개발자) → 여럿이면 미결 이슈가 적은 사람 → 없으면 대표 |
| 관리자 유지 | 기획 · 개발 직무에 각각 관리자 1명 이상 (그 직무 사람이 있을 때만). 마지막 관리자 해제 · 내보내기는 409 |
| 대표 관리자 | 팀당 1명, 위임 전에는 팀을 나갈 수 없음 |
| 요구사항 번호 | 번호(`requirements`)와 문장(`requirement_revisions`)을 분리 — 이슈 · 결정 · 태스크는 번호에 연결 |
| 버전 | 최신 버전만 편집, 이전 버전 수정 요청은 409 `DOCUMENT_409_NOT_LATEST_VERSION` |
| 상태값 | PostgreSQL ENUM 대신 `VARCHAR` + `CHECK`, 값은 DB 설계서 6장 코드 정의만 |
| 계산값 | 막힘 · 완료 N / M · 피드백 급증은 저장하지 않고 조회할 때 계산 |
| 삭제 | 갱신안 "삭제" 적용 = `CANCELED`, 팀 규칙은 소프트 삭제 (이력 유지) |
| 시간 | 저장은 UTC(`TIMESTAMPTZ`), 응답은 ISO-8601 + `+09:00` |
| 비밀값 | GitHub 토큰 · 웹훅 시크릿은 AES-256 암호화, 비밀번호는 bcrypt, 둘 다 로그 출력 금지 |
| 개인정보 | 이메일은 로그에 마스킹, 피드백을 AI로 보낼 때 이메일 · 전화번호 패턴 가림 |
| 웹훅 | GitHub 웹훅은 서명 확인 후에만 처리 |
| 파일 | PDF만 50MB 이하. 스캔(글자 없음) · 암호 PDF는 422 |

---

## ⚙️ 개발환경 세팅

### 요구 사항

| 항목 | 버전 |
| --- | --- |
| JDK | `21` |
| Docker | 로컬 DB 실행용 (Docker Desktop) |
| IDE | IntelliJ IDEA 권장 |

### 설치 및 실행

```bash
# 저장소 클론
git clone https://github.com/Plint-dev/plint-backend.git
cd plint-backend

# 환경 변수 설정
cp .env.example .env

# 로컬 DB 실행 (PostgreSQL 16 + pgvector)
docker compose up -d

# 서버 실행
./gradlew bootRun --args='--spring.profiles.active=local'
```

- 기본 주소: `http://localhost:8080`
- API 문서: `http://localhost:8080/swagger-ui/index.html`
- 처음 DB를 띄우면 `CREATE EXTENSION IF NOT EXISTS vector;`가 마이그레이션에서 실행됩니다

### 스크립트

| 명령어 | 설명 |
| --- | --- |
| `./gradlew bootRun` | 개발 서버 실행 |
| `./gradlew build` | 빌드 + 테스트 |
| `./gradlew test` | 테스트 실행 |
| `./gradlew clean` | 빌드 결과물 삭제 |
| `docker compose up -d` | 로컬 DB 실행 |
| `docker compose down` | 로컬 DB 종료 |

### 환경 변수

- `.env.example`을 복사해 `.env`로 사용
- **실제 값은 커밋 금지**
- 운영 값은 서버 환경 변수로만 관리

| 변수명 | 필수 | 설명 |
| --- | --- | --- |
| `DB_URL` | ✅ | PostgreSQL 주소 (`jdbc:postgresql://localhost:5432/plint`) |
| `DB_USERNAME` | ✅ | DB 사용자 |
| `DB_PASSWORD` | ✅ | DB 비밀번호 |
| `REDIS_HOST` | ✅ | Redis 주소 (인증 코드 · Refresh Token 저장) |
| `REDIS_PORT` | | Redis 포트 (기본 `6379`) |
| `JWT_SECRET` | ✅ | JWT 서명 키 (32바이트 이상) |
| `GOOGLE_CLIENT_ID` | ✅ | Google OAuth2 클라이언트 ID |
| `GOOGLE_CLIENT_SECRET` | ✅ | Google OAuth2 클라이언트 시크릿 |
| `FRONTEND_URL` | ✅ | 로그인 후 리다이렉트 · CORS 허용 주소 · 공개 피드백 폼 링크 앞부분 |
| `GITHUB_CLIENT_ID` | | 팀 찾기 프로필 GitHub 연결용 GitHub OAuth App 클라이언트 ID (비우면 연결만 안 됨) |
| `GITHUB_CLIENT_SECRET` | | 위 GitHub OAuth App 시크릿 |
| `GITHUB_REDIRECT_URI` | | GitHub OAuth App의 Authorization callback URL (`…/api/v1/me/profile/github/callback`) |
| `ANTHROPIC_API_KEY` | ✅ | Claude API 키 (요구사항 추출 · 충돌 판정 · 피드백 분류 등) |
| `OPENAI_API_KEY` | ✅ | OpenAI API 키 (임베딩) |
| `AWS_S3_BUCKET` | ✅ | 기획서 원본 · 로고 버킷 |
| `AWS_REGION` | ✅ | S3 리전 |
| `AWS_ACCESS_KEY` | ✅ | AWS 액세스 키 |
| `AWS_SECRET_KEY` | ✅ | AWS 시크릿 키 |
| `MAIL_USERNAME` | ✅ | 메일 발송 계정 |
| `MAIL_PASSWORD` | ✅ | 메일 발송 비밀번호 (앱 비밀번호) |
| `ENCRYPTION_KEY` | ✅ | GitHub 토큰 · 웹훅 시크릿 AES-256 암호화 키 |
