package com.plint.global.auth;

/**
 * 팀 직무 (DB team_member_jobs.job과 같은 값). 한 멤버가 여러 개 가질 수 있음
 */
public enum Job {
    PLANNER,
    FRONTEND,
    BACKEND,
    DESIGN,
    QA;

    /**
     * 화면 · 메일에 쓰는 이름
     */
    public String displayName() {
        return switch (this) {
            case PLANNER -> "기획";
            case FRONTEND -> "프론트엔드";
            case BACKEND -> "백엔드";
            case DESIGN -> "디자인";
            case QA -> "QA";
        };
    }

    public boolean isDeveloper() {
        return this == FRONTEND || this == BACKEND;
    }
}
