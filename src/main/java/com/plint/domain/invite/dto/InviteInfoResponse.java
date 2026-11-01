package com.plint.domain.invite.dto;

import java.time.OffsetDateTime;
import java.util.List;

import com.plint.global.auth.Field;
import com.plint.global.auth.Job;

public record InviteInfoResponse(
        String teamName,
        String teamLogoUrl,
        String invitedBy, // 대표 관리자 이름
        String email, // 링크만 만든 초대면 null
        List<Job> jobs,
        List<Field> fields,
        OffsetDateTime expiresAt,
        boolean accountExists // 이 이메일로 가입한 계정이 있으면 로그인, 없으면 가입 화면으로
) {
}
