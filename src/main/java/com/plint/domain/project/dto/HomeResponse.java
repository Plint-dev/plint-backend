package com.plint.domain.project.dto;

import java.time.LocalDate;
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
        Recruiting recruiting          // 모집 중인 공고가 없으면 null
) {

    public record Headline(String kind, int count) {
    }

    public record Onboarding(boolean show, List<String> done, int total) {
    }

    /**
     * 결정할 이슈 (결정 기한이 가까운 순 3개)
     *
     * @param options           AI 참고 선택지 수 (아직 안 만들었으면 0)
     * @param answeredOpinions  답이 온 의견 수
     * @param requestedOpinions 요청한 의견 수 (0이면 의견을 요청하지 않음)
     * @param blockedTasks      걸린 요구사항의 시작 못 한 태스크 수
     */
    public record IssueToDecide(Long issueId, String label, String title, String issueType, String detectType,
                                String severity, LocalDate deadline, int options, int answeredOpinions,
                                int requestedOpinions, int blockedTasks) {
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

    public record Recruiting(int openPosts, int newApplicants, int interviewsToday) {
    }
}
