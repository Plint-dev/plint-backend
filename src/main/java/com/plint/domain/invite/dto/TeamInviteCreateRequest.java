package com.plint.domain.invite.dto;

import java.util.List;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.plint.global.auth.Field;
import com.plint.global.auth.Job;

public record TeamInviteCreateRequest(
        @Email @Size(max = 255) String email, // 비우면 링크를 연 누구나 수락할 수 있는 초대
        List<Job> jobs,
        List<Field> fields,
        @NotNull Boolean sendMail // email이 없으면 무시
) {
}
