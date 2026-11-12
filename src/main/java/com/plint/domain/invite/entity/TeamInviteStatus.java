package com.plint.domain.invite.entity;

public enum TeamInviteStatus {
    SENT, // 초대 보냄 (수락 전)
    ACCEPTED, // 수락해 팀에 합류함
    EXPIRED, // 3일 동안 수락하지 않음
    CANCELED
}
