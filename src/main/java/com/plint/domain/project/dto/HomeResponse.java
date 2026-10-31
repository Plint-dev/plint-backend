package com.plint.domain.project.dto;

import java.util.List;

/**
 * 홈 화면 한 번에. 역할 · 직무에 해당하지 않는 칸은 null
 */
public record HomeResponse(
        Headline headline,
        Onboarding onboarding,
        VersionCheck versionCheck,     // 관리자 기획만
        List<Object> issuesToDecide,   // 관리자만
        List<Object> myOpinionRequests,
        List<Object> myTasks,          // 개발 직무만
        ChangeNotice changeNotice,     // 안 읽은 결정 완료 알림이 없으면 null
        Recruiting recruiting          // 모집 중인 공고가 없으면 null
) {

    public record Headline(String kind, int count) {
    }

    public record Onboarding(boolean show, List<String> done, int total) {
    }

    public record VersionCheck(int remaining, String from, String to) {
    }

    public record ChangeNotice(Long notificationId, String label, String text) {
    }

    public record Recruiting(int openPosts, int newApplicants, int interviewsToday) {
    }
}
