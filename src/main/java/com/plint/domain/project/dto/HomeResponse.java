package com.plint.domain.project.dto;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * 홈 화면 한 번에. 역할 · 직무에 해당하지 않는 칸은 null
 */
public record HomeResponse(
        Headline headline,
        Onboarding onboarding,
        VersionCheck versionCheck,     // 관리자 기획만
        List<IssueToDecide> issuesToDecide,   // 관리자만
        List<OpinionRequest> myOpinionRequests,
        List<Object> myTasks,          // 개발 직무만
        ChangeNotice changeNotice,     // 안 읽은 결정 완료 알림이 없으면 null
        Recruiting recruiting,         // 모집 중인 공고가 없으면 null
        Summary summary,
        Progress progress
) {

    /**
     * 요약 (02c)
     *
     * @param openIssues   결정 전 이슈 수 (전체)
     * @param blockedTasks 결정 대기 이슈에 걸려 막힌 열린 태스크 수
     * @param newOpinions  내가 요청한 의견 중 새로 도착한 (안 읽은) 수
     */
    public record Summary(int openIssues, int blockedTasks, int newOpinions) {
    }

    /**
     * 팀 진행 상황 (02c)
     *
     * @param resolvedIssues 결정 · 반영 · 닫힘으로 끝난 이슈 수
     * @param totalTasks     취소한 태스크는 빼고 셈
     */
    public record Progress(int resolvedIssues, int totalIssues, int doneTasks, int totalTasks) {
    }

    public record Headline(String kind, int count) {
    }

    /**
     * @param documentName       첫 기획서 이름 (PDF 파일 이름, 붙여넣었으면 null). 기획서가 없으면 null
     * @param documentUploadedAt 첫 기획서를 올린 날
     * @param invitedCount       보낸 초대 수
     */
    public record Onboarding(boolean show, List<String> done, int total, String documentName,
                             LocalDate documentUploadedAt, int invitedCount) {
    }

    /**
     * 결정할 이슈 (결정 기한이 가까운 순 3개)
     *
     * @param options           AI 참고 선택지 수 (아직 안 만들었으면 0)
     * @param answeredOpinions  답이 온 의견 수
     * @param requestedOpinions 요청한 의견 수 (0이면 의견을 요청하지 않음)
     * @param blockedTasks      걸린 요구사항의 시작 못 한 태스크 수
     * @param section           기획서 위치 (걸린 요구사항의 최신 섹션, 없으면 null)
     * @param waitingFor        아직 의견을 안 쓴 사람 이름
     */
    public record IssueToDecide(Long issueId, String label, String title, String issueType, String detectType,
                                String severity, LocalDate deadline, int options, int answeredOpinions,
                                int requestedOpinions, int blockedTasks, String section, List<String> waitingFor) {
    }

    /**
     * 나에게 온 의견 요청 (결정 전 이슈만, 아직 안 쓴 것 먼저)
     *
     * @param requester 요청한 관리자
     */
    public record OpinionRequest(Long opinionId, Long issueId, String label, String title, String requester,
                                 LocalDate deadline, boolean answered) {
    }

    public record VersionCheck(int remaining, String from, String to) {
    }

    public record ChangeNotice(Long notificationId, String label, String text) {
    }

    /**
     * @param nextInterview 확정된 다음 면접 (없으면 null)
     */
    public record Recruiting(int openPosts, int newApplicants, int interviewsToday, NextInterview nextInterview) {
    }

    /**
     * @param role      지원 직무
     * @param mode      면접 방식 (ONLINE / OFFLINE)
     * @param attendees 면접 일정을 만든 팀 사람 (면접관)
     */
    public record NextInterview(OffsetDateTime startAt, String applicantName, String role, String mode,
                                String location, List<String> attendees) {
    }
}
