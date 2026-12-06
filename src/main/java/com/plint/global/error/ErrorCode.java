package com.plint.global.error;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

/**
 * 에러 코드 이름 = 응답 code. 형식은 도메인_상태_이유 (예: ISSUE_403_CANNOT_DECIDE)
 */
@Getter
@RequiredArgsConstructor
public enum ErrorCode {

    // 공통
    COMMON_400_VALIDATION(HttpStatus.BAD_REQUEST, "요청 값이 올바르지 않습니다."),
    COMMON_400_INVALID_JSON(HttpStatus.BAD_REQUEST, "요청 본문 형식이 올바르지 않습니다."),
    COMMON_400_MISSING_PARAMETER(HttpStatus.BAD_REQUEST, "필수 요청 값이 없습니다."),
    COMMON_400_TYPE_MISMATCH(HttpStatus.BAD_REQUEST, "요청 값의 타입이 올바르지 않습니다."),
    COMMON_401_UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "로그인이 필요합니다."),
    COMMON_403_FORBIDDEN(HttpStatus.FORBIDDEN, "권한이 없습니다."),
    COMMON_404_NOT_FOUND(HttpStatus.NOT_FOUND, "대상을 찾을 수 없습니다."),
    COMMON_405_METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "지원하지 않는 HTTP 메서드입니다."),
    COMMON_415_UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "지원하지 않는 요청 형식(Content-Type)입니다."),
    COMMON_500_INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "서버 오류가 발생했습니다."),

    // 인증
    AUTH_400_CODE_INVALID(HttpStatus.BAD_REQUEST, "인증 코드가 맞지 않습니다."),
    AUTH_400_PASSWORD_MISMATCH(HttpStatus.BAD_REQUEST, "가입할 때 입력한 비밀번호와 다릅니다. 다시 가입해 주세요."),
    AUTH_400_PASSWORD_TOO_LONG(HttpStatus.BAD_REQUEST, "비밀번호가 너무 깁니다."),
    AUTH_400_CURRENT_PASSWORD_WRONG(HttpStatus.BAD_REQUEST, "현재 비밀번호가 맞지 않습니다."),
    AUTH_400_INVALID_STATE(HttpStatus.BAD_REQUEST, "로그인 요청이 만료되었습니다. 다시 시도해 주세요."),
    AUTH_401_LOGIN_FAILED(HttpStatus.UNAUTHORIZED, "이메일 또는 비밀번호를 다시 확인해 주세요."),
    AUTH_401_OAUTH_FAILED(HttpStatus.UNAUTHORIZED, "Google 로그인에 실패했습니다. 다시 시도해 주세요."),
    AUTH_401_TOKEN_EXPIRED(HttpStatus.UNAUTHORIZED, "토큰이 만료되었습니다."),
    AUTH_401_REFRESH_EXPIRED(HttpStatus.UNAUTHORIZED, "다시 로그인해 주세요."),
    AUTH_403_EMAIL_NOT_VERIFIED(HttpStatus.FORBIDDEN, "메일 인증을 마친 뒤 로그인할 수 있습니다."),
    AUTH_404_USER_NOT_FOUND(HttpStatus.NOT_FOUND, "가입하지 않은 이메일입니다."),
    AUTH_409_EMAIL_ALREADY_USED(HttpStatus.CONFLICT, "이미 가입한 이메일입니다."),
    AUTH_409_EMAIL_ALREADY_VERIFIED(HttpStatus.CONFLICT, "이미 인증을 마친 이메일입니다."),
    AUTH_409_PASSWORD_ALREADY_SET(HttpStatus.CONFLICT, "이미 비밀번호가 있는 계정입니다."),
    AUTH_410_CODE_EXPIRED(HttpStatus.GONE, "인증 코드가 만료되었습니다. 코드를 다시 받아 주세요."),
    AUTH_429_TOO_MANY_REQUESTS(HttpStatus.TOO_MANY_REQUESTS, "잠시 후 다시 시도해 주세요."),
    AUTH_429_LOGIN_LOCKED(HttpStatus.TOO_MANY_REQUESTS, "로그인을 여러 번 실패했습니다. 10분 뒤 다시 시도해 주세요."),
    AUTH_503_MAIL_SEND_FAILED(HttpStatus.SERVICE_UNAVAILABLE, "인증 메일을 보내지 못했습니다. 잠시 후 다시 시도해 주세요."),

    // 팀 · 프로젝트
    TEAM_400_INVALID_LOGO(HttpStatus.BAD_REQUEST, "PNG · JPG · WEBP 이미지(5MB 이하)만 올릴 수 있습니다."),
    TEAM_400_INVALID_BRAND_COLOR(HttpStatus.BAD_REQUEST, "색상은 #RRGGBB 형식으로 입력해 주세요."),
    TEAM_400_PUBLIC_EMAIL_DOMAIN(HttpStatus.BAD_REQUEST, "gmail.com 같은 공용 메일 도메인은 팀 도메인으로 쓸 수 없습니다."),
    TEAM_403_NOT_MEMBER(HttpStatus.FORBIDDEN, "이 팀의 멤버가 아닙니다."),
    TEAM_404_MEMBER_NOT_FOUND(HttpStatus.NOT_FOUND, "멤버를 찾을 수 없습니다."),
    TEAM_409_ALREADY_MEMBER(HttpStatus.CONFLICT, "이미 팀 멤버입니다."),
    TEAM_409_LAST_JOB_ADMIN(HttpStatus.CONFLICT, "기획 · 개발 직무에는 관리자가 1명 이상 있어야 합니다."),
    TEAM_409_CANNOT_REVOKE_OWNER(HttpStatus.CONFLICT, "대표 관리자는 대표를 넘긴 뒤 해제할 수 있습니다."),
    TEAM_409_TARGET_NOT_ADMIN(HttpStatus.CONFLICT, "관리자에게만 대표를 넘길 수 있습니다."),
    TEAM_409_OWNER_MUST_TRANSFER(HttpStatus.CONFLICT, "대표를 다른 관리자에게 넘긴 뒤 나갈 수 있습니다."),
    TEAM_400_NAME_MISMATCH(HttpStatus.BAD_REQUEST, "팀 이름이 일치하지 않습니다."),
    INVITE_400_EMAIL_REQUIRED(HttpStatus.BAD_REQUEST, "팀 도메인이 없으면 초대할 이메일을 입력해 주세요."),
    INVITE_400_EMAIL_DOMAIN_MISMATCH(HttpStatus.BAD_REQUEST, "팀 도메인 메일만 초대할 수 있습니다."),
    INVITE_403_EMAIL_MISMATCH(HttpStatus.FORBIDDEN, "초대받은 이메일로 로그인해 주세요."),
    INVITE_403_DOMAIN_MISMATCH(HttpStatus.FORBIDDEN, "팀 도메인 메일 계정으로 로그인해야 합류할 수 있습니다."),
    INVITE_404_NOT_FOUND(HttpStatus.NOT_FOUND, "초대를 찾을 수 없습니다."),
    INVITE_409_PENDING(HttpStatus.CONFLICT, "이미 초대 중인 이메일입니다."),
    INVITE_409_ALREADY_ACCEPTED(HttpStatus.CONFLICT, "이미 수락한 초대입니다."),
    INVITE_410_EXPIRED(HttpStatus.GONE, "만료된 초대 링크입니다."),
    INVITE_503_MAIL_SEND_FAILED(HttpStatus.SERVICE_UNAVAILABLE, "초대 메일을 보내지 못했습니다. 잠시 후 다시 시도해 주세요."),
    PROJECT_404_NOT_FOUND(HttpStatus.NOT_FOUND, "프로젝트를 찾을 수 없습니다."),
    PROJECT_400_NAME_MISMATCH(HttpStatus.BAD_REQUEST, "프로젝트 이름이 일치하지 않습니다."),
    PROJECT_409_NAME_DUPLICATED(HttpStatus.CONFLICT, "이미 있는 프로젝트 이름입니다."),
    PROJECT_409_HIDDEN(HttpStatus.CONFLICT, "숨긴 프로젝트는 숨김 해제 전까지 바꿀 수 없습니다."),
    PROJECT_409_ALREADY_HIDDEN(HttpStatus.CONFLICT, "이미 숨긴 프로젝트입니다."),
    PROJECT_409_NOT_HIDDEN(HttpStatus.CONFLICT, "이미 숨김을 해제한 프로젝트입니다."),
    FILE_413_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "50MB 이하 파일만 올릴 수 있습니다."),
    FILE_415_NOT_PDF(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "PDF 파일만 올릴 수 있습니다."),
    REQ_404_NOT_FOUND(HttpStatus.NOT_FOUND, "요구사항을 찾을 수 없습니다."),
    REQ_409_CONFLICT(HttpStatus.CONFLICT, "다른 요구사항과 충돌합니다."),
    REQ_409_UNDO_EXPIRED(HttpStatus.CONFLICT, "되돌릴 수 있는 시간이 지났습니다."),
    REQ_409_CONTENT_CHANGED(HttpStatus.CONFLICT, "다른 사람이 기획서를 고쳤어요. 다시 불러와 주세요."),
    ISSUE_404_NOT_FOUND(HttpStatus.NOT_FOUND, "이슈를 찾을 수 없습니다."),
    ISSUE_409_ALREADY_DECIDED(HttpStatus.CONFLICT, "이미 결정된 이슈입니다."),
    ISSUE_403_CANNOT_DECIDE(HttpStatus.FORBIDDEN, "이슈를 결정할 권한이 없습니다."),
    ISSUE_409_OPEN_ISSUE_EXISTS(HttpStatus.CONFLICT, "이미 해당 요구사항에 진행 중인 이슈가 있습니다."),
    ISSUE_403_NOT_REQUESTED(HttpStatus.FORBIDDEN, "의견 요청을 받은 사람만 쓸 수 있습니다."),
    ISSUE_409_ALREADY_ANSWERED(HttpStatus.CONFLICT, "이미 의견을 보냈습니다. 수정으로 고쳐 주세요."),
    OPINION_404_NOT_FOUND(HttpStatus.NOT_FOUND, "의견을 찾을 수 없습니다."),
    DOC_404_VERSION_NOT_FOUND(HttpStatus.NOT_FOUND, "버전을 찾을 수 없습니다."),
    DOC_400_INVALID_RANGE(HttpStatus.BAD_REQUEST, "뒤 버전은 앞 버전보다 나중이어야 합니다."),
    DOC_409_NOT_LATEST_VERSION(HttpStatus.CONFLICT, "최신 버전만 분석할 수 있습니다."),
    DOC_409_EXTRACTION_REMAINING(HttpStatus.CONFLICT, "확인할 추출 항목이 남아 있습니다."),
    DOC_409_TABLE_CHECK_PENDING(HttpStatus.CONFLICT, "표로 보이는 구간을 확인해 주세요."),
    DOC_409_ALREADY_ANALYZED(HttpStatus.CONFLICT, "이미 분석을 마친 버전입니다."),
    DOC_409_NOT_ANALYZED(HttpStatus.CONFLICT, "아직 분석이 끝나지 않았습니다."),
    DOC_409_VERSION_CHECK_REMAINING(HttpStatus.CONFLICT, "이전 버전의 새 버전 확인을 먼저 끝내 주세요."),
    DOC_404_MATCH_NOT_FOUND(HttpStatus.NOT_FOUND, "새 버전 확인 항목을 찾을 수 없습니다."),
    DOC_409_MATCH_LOCKED(HttpStatus.CONFLICT, "이미 확인을 완료한 버전입니다."),
    AI_404_JOB_NOT_FOUND(HttpStatus.NOT_FOUND, "AI 작업을 찾을 수 없습니다."),
    AI_409_ALREADY_RUNNING(HttpStatus.CONFLICT, "이 버전의 분석이 이미 진행 중입니다."),
    AI_409_NOT_FAILED(HttpStatus.CONFLICT, "실패한 작업만 다시 시도할 수 있습니다."),
    AI_502_FAILED(HttpStatus.BAD_GATEWAY, "AI 호출에 실패했습니다. 잠시 후 다시 시도해 주세요."),
    DOC_422_PDF_NO_TEXT(HttpStatus.UNPROCESSABLE_CONTENT, "글자를 읽을 수 없는 PDF입니다. 스캔본은 올릴 수 없습니다."),
    DOC_422_PDF_ENCRYPTED(HttpStatus.UNPROCESSABLE_CONTENT, "암호가 걸린 PDF입니다. 암호를 풀고 다시 올려 주세요."),
    MATCH_404_POST_NOT_FOUND(HttpStatus.NOT_FOUND, "공고를 찾을 수 없습니다."),
    MATCH_409_POST_CLOSED(HttpStatus.CONFLICT, "마감된 공고는 고칠 수 없습니다."),
    MATCH_400_PROFILE_REQUIRED(HttpStatus.BAD_REQUEST, "팀 찾기 프로필을 먼저 저장해 주세요."),
    MATCH_404_PROFILE_NOT_FOUND(HttpStatus.NOT_FOUND, "지원용 프로필을 찾을 수 없습니다."),
    MATCH_409_PROFILE_LIMIT(HttpStatus.CONFLICT, "지원용 프로필은 5개까지 만들 수 있습니다."),
    MATCH_400_CONSENT_REQUIRED(HttpStatus.BAD_REQUEST, "개인정보 수집 · 이용에 동의해 주세요."),
    MATCH_401_GITHUB_FAILED(HttpStatus.UNAUTHORIZED, "GitHub 연결에 실패했습니다. 다시 시도해 주세요."),
    MATCH_404_APPLICATION_NOT_FOUND(HttpStatus.NOT_FOUND, "지원서를 찾을 수 없습니다."),
    MATCH_409_ALREADY_APPLIED(HttpStatus.CONFLICT, "이미 지원한 역할입니다."),
    MATCH_409_ALREADY_ACCEPTED(HttpStatus.CONFLICT, "합격한 지원은 취소할 수 없습니다."),
    MATCH_409_INVALID_STAGE(HttpStatus.CONFLICT, "이 단계로 바꿀 수 없습니다."),
    MATCH_404_SLOT_NOT_FOUND(HttpStatus.NOT_FOUND, "면접 시간을 찾을 수 없습니다."),
    MATCH_409_SLOT_ALREADY_TAKEN(HttpStatus.CONFLICT, "이미 면접 시간을 골랐습니다."),
    MATCH_410_SLOT_EXPIRED(HttpStatus.GONE, "지난 면접 시간입니다. 다른 시간을 골라 주세요."),
    MATCH_403_OWN_POST_REPORT(HttpStatus.FORBIDDEN, "우리 팀 공고는 신고할 수 없습니다."),
    MATCH_409_ALREADY_REPORTED(HttpStatus.CONFLICT, "이미 신고한 공고입니다."),
    RULE_404_NOT_FOUND(HttpStatus.NOT_FOUND, "규칙을 찾을 수 없습니다."),
    RULE_409_DUPLICATE(HttpStatus.CONFLICT, "이미 등록된 팀 규칙입니다."),
    FEEDBACK_404_TOPIC_NOT_FOUND(HttpStatus.NOT_FOUND, "주제를 찾을 수 없습니다."),
    FEEDBACK_400_STORE_ID_REQUIRED(HttpStatus.BAD_REQUEST, "자동 수집을 켜려면 앱스토어 앱을 먼저 골라 주세요."),
    FEEDBACK_403_FORM_CLOSED(HttpStatus.FORBIDDEN, "지금은 피드백을 받지 않습니다."),
    FEEDBACK_404_FORM_NOT_FOUND(HttpStatus.NOT_FOUND, "피드백 폼을 찾을 수 없습니다."),
    FEEDBACK_429_TOO_MANY_REQUESTS(HttpStatus.TOO_MANY_REQUESTS, "잠시 뒤 다시 보내 주세요."),
    FEEDBACK_503_APP_STORE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "앱스토어에서 앱을 찾지 못했습니다. 잠시 뒤 다시 시도해 주세요."),
    SCHEDULE_400_RANGE_TOO_LONG(HttpStatus.BAD_REQUEST, "한 번에 6개월까지 조회할 수 있습니다."),
    SCHEDULE_404_EVENT_NOT_FOUND(HttpStatus.NOT_FOUND, "일정을 찾을 수 없습니다."),
    SCHEDULE_409_INTERVIEW_EVENT(HttpStatus.CONFLICT, "면접 일정은 팀원 모집에서 바꿔 주세요."),
    NOTIFICATION_400_LOCKED_TYPE(HttpStatus.BAD_REQUEST, "담당 이슈 알림은 늘 즉시 받으며 바꿀 수 없습니다."),
    TASK_400_ROLE_REQUIRED(HttpStatus.BAD_REQUEST, "담당자의 직무가 여러 개라 담당 직무를 골라 주세요."),
    GITHUB_400_AUTH_FAILED(HttpStatus.BAD_REQUEST, "GitHub 토큰을 확인해 주세요."),
    GITHUB_401_INVALID_SIGNATURE(HttpStatus.UNAUTHORIZED, "웹훅 서명이 맞지 않습니다."),
    GITHUB_404_REPO_NOT_FOUND(HttpStatus.NOT_FOUND, "GitHub 저장소를 찾을 수 없습니다."),
    GITHUB_404_PR_NOT_FOUND(HttpStatus.NOT_FOUND, "PR을 찾을 수 없습니다."),
    GITHUB_404_NOT_CONNECTED(HttpStatus.NOT_FOUND, "연결된 저장소가 없습니다."),
    GITHUB_503_NOT_CONFIGURED(HttpStatus.SERVICE_UNAVAILABLE, "GitHub 연결 설정이 되어 있지 않습니다. 관리자에게 문의해 주세요."),
    GITHUB_503_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "GitHub에 연결하지 못했습니다. 잠시 후 다시 시도해 주세요."),
    FIGMA_400_INVALID_URL(HttpStatus.BAD_REQUEST, "피그마 파일 링크를 넣어 주세요. (디자인 / 프로토타입 / FigJam 가능)"),
    FIGMA_404_LINK_NOT_FOUND(HttpStatus.NOT_FOUND, "Figma 링크를 찾을 수 없습니다."),
    FIGMA_409_DUPLICATED(HttpStatus.CONFLICT, "이미 추가한 링크입니다."),
    FIGMA_409_DUPLICATED_NAME(HttpStatus.CONFLICT, "같은 이름의 링크가 이미 있습니다."),
    TASK_404_NOT_FOUND(HttpStatus.NOT_FOUND, "태스크를 찾을 수 없습니다."),
    TASK_404_PR_LINK_NOT_FOUND(HttpStatus.NOT_FOUND, "연결된 PR이 아닙니다."),
    TASK_409_PR_ALREADY_LINKED(HttpStatus.CONFLICT, "이미 연결된 PR입니다."),
    TASK_409_NOT_GENERATED(HttpStatus.CONFLICT, "AI 첫 태스크를 만든 뒤에 추가할 수 있습니다."),
    TASK_409_ALREADY_GENERATED(HttpStatus.CONFLICT, "이미 첫 태스크를 만들었습니다."),
    TASK_409_NO_DOCUMENT(HttpStatus.CONFLICT, "분석이 끝난 기획서가 없습니다."),
    TASK_409_PR_NOT_MERGED(HttpStatus.CONFLICT, "연결된 PR이 모두 머지되어야 완료할 수 있습니다."),
    TASK_404_BATCH_NOT_FOUND(HttpStatus.NOT_FOUND, "갱신안을 찾을 수 없습니다."),
    TASK_404_ITEM_NOT_FOUND(HttpStatus.NOT_FOUND, "갱신안 항목을 찾을 수 없습니다."),
    TASK_409_BATCH_APPLIED(HttpStatus.CONFLICT, "이미 적용한 갱신안입니다."),
    TASK_409_CHECKS_REMAINING(HttpStatus.CONFLICT, "확인할 항목이 남아 있습니다."),
    TASK_409_UNDO_EXPIRED(HttpStatus.CONFLICT, "되돌릴 수 있는 시간이 지났습니다."),

    // 마이페이지
    USER_400_INVALID_IMAGE(HttpStatus.BAD_REQUEST, "PNG · JPG · WEBP 이미지(5MB 이하)만 올릴 수 있습니다."),

    // 관리자 공지
    NOTICE_403_NOT_OPERATOR(HttpStatus.FORBIDDEN, "Plint 운영자만 공지를 관리할 수 있습니다."),
    NOTICE_404_NOT_FOUND(HttpStatus.NOT_FOUND, "공지를 찾을 수 없습니다."),

    // 계정 보안
    AUTH_404_SESSION_NOT_FOUND(HttpStatus.NOT_FOUND, "로그인한 기기를 찾을 수 없습니다."),
    USER_409_OWNER_TRANSFER_REQUIRED(HttpStatus.CONFLICT, "대표 관리자인 팀이 있습니다. 대표 관리자를 넘긴 뒤 탈퇴할 수 있습니다.");

    // 도메인별 에러는 아래에 주석으로 구분해서 추가 (예: ISSUE_404_NOT_FOUND, ISSUE_409_ALREADY_DECIDED)

    private final HttpStatus status;
    private final String message;

    public String getCode() {
        return name();
    }
}
