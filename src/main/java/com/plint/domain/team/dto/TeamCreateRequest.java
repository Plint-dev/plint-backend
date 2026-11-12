package com.plint.domain.team.dto;

import java.util.List;

import jakarta.validation.constraints.Size;

import com.plint.global.auth.Job;

public record TeamCreateRequest(
        @Size(max = 50, message = "팀 이름은 50자까지 쓸 수 있습니다.") String name, // 비우면 "이름의 팀"
        List<Job> jobs,          // 비우면 PLANNER
        TeamCreateNext next,     // 만든 뒤 갈 화면, 비우면 UPLOAD_DOCUMENT
        String emailDomain       // 팀 도메인 (예: company.com), 비우면 없음. 공용 메일 도메인은 안 됨
) {
}
