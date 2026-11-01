package com.plint.domain.team.dto;

import java.util.List;

import com.plint.global.auth.Field;
import com.plint.global.auth.Job;

public record MemberUpdateRequest(
        List<Job> jobs, // 보내지 않으면 그대로
        List<Field> fields // 보내지 않으면 그대로
) {
}
