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

    public boolean isDeveloper() {
        return this == FRONTEND || this == BACKEND;
    }
}
