package com.plint.domain.matching.service;

import java.time.LocalDateTime;
import java.util.List;

import com.plint.domain.invite.entity.TeamInvite;
import com.plint.global.auth.Job;

/**
 * 지원 단계를 바꾼 결과 (MAT-16). 커밋 뒤 지원자 메일에 씀
 *
 * @param invite 합격으로 생기거나 다시 쓰는 팀 초대 (없으면 null)
 * @param email  지원서에 들어간 지원자 이메일
 */
public record StageChange(Long applicationId, String status, Invite invite, String email, String teamName,
                          String role, boolean hasInterview) {

    public Long inviteId() {
        return invite == null ? null : invite.inviteId();
    }

    /**
     * 메일에 쓰는 초대 정보 (다시 쓰는 초대는 만료 · 직무가 새 초대와 다를 수 있어 그대로 담음)
     */
    public record Invite(Long inviteId, String token, LocalDateTime expiresAt, List<Job> jobs) {

        static Invite of(TeamInvite invite) {
            return new Invite(invite.getId(), invite.getToken(), invite.getExpiresAt(), invite.jobList());
        }
    }
}
