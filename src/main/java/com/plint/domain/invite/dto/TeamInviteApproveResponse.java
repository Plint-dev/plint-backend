package com.plint.domain.invite.dto;

import com.plint.domain.team.entity.TeamMemberStatus;

public record TeamInviteApproveResponse(
        Long memberId,
        TeamMemberStatus memberStatus,
        String role // 새 멤버는 제안자(PROPOSER)로 시작
) {
}
