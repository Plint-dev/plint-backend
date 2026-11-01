package com.plint.domain.team.dto;

import java.util.List;

import com.plint.global.auth.Field;
import com.plint.global.auth.Job;

public record MemberUpdateResponse(
        Long memberId,
        List<Job> jobs,
        List<Field> fields
) {
}
