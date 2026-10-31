package com.plint.global.auth;

import java.util.Set;

/**
 * 팀에서 승인된(ACTIVE) 멤버의 권한 정보
 */
public record TeamMembership(
        Long teamId,
        Long memberId,
        boolean isAdmin,
        boolean isOwner,
        Set<Job> jobs
) {

    public boolean hasJob(Job job) {
        return jobs.contains(job);
    }

    public boolean isPlanner() {
        return hasJob(Job.PLANNER);
    }

    public boolean isDeveloper() {
        return jobs.stream().anyMatch(Job::isDeveloper);
    }
}
