package com.plint.domain.invite.dto;

import java.util.List;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.plint.global.auth.Field;
import com.plint.global.auth.Job;

public record TeamInviteCreateRequest(
        @Email @Size(max = 255) String email, // 비우면 링크만 만듦 (팀 도메인이 있을 때만, 그 도메인 메일 계정이 수락)
        List<Job> jobs,
        List<Field> fields,
        @NotNull Boolean sendMail // email이 없으면 무시
) {
}
