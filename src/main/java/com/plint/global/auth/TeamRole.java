package com.plint.global.auth;

/**
 * 팀 안의 역할 (관리자 여부로 정해짐). 화면에는 "제안자" 용어를 쓰지 않음
 */
public enum TeamRole {
    OWNER, // 대표 관리자 (팀에 1명)
    ADMIN,
    PROPOSER // 관리자가 아닌 멤버
}
