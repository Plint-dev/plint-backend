package com.plint.domain.team.dto;

/**
 * 대표 관리자가 멤버 줄에서 할 수 있는 동작
 */
public enum MemberAction {
    EDIT_JOBS,
    GRANT_ADMIN,
    REVOKE_ADMIN,
    TRANSFER_OWNER,
    REMOVE
}
