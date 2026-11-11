package com.plint.domain.invite.service;

import java.util.List;

import com.plint.global.auth.Job;

/**
 * 대표 관리자가 초대 수락자를 승인함 (TEAM-15). 커밋 뒤 본인에게 승인 메일
 */
public record MemberApproved(Long teamId, Long userId, Long ownerId, List<Job> jobs) {
}
