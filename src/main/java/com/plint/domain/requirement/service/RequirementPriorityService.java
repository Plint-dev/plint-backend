package com.plint.domain.requirement.service;

import java.util.Set;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.requirement.dto.PriorityUpdateResponse;
import com.plint.domain.requirement.repository.RequirementQueryRepository;
import com.plint.domain.requirement.repository.RequirementQueryRepository.Basic;
import com.plint.global.auth.Job;
import com.plint.global.auth.TeamPermission;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;

/**
 * 요구사항 우선순위 변경 (REQ-03). 관리자 기획자가 고르면 AI 추천(회색)이 확정값이 됨
 */
@Service
@RequiredArgsConstructor
public class RequirementPriorityService {

    private static final Set<String> PRIORITIES = Set.of("MUST", "SHOULD", "COULD", "EXCLUDED");

    private final RequirementQueryRepository requirementQueryRepository;
    private final TeamPermission teamPermission;
    private final JdbcClient jdbcClient;

    @Transactional
    public PriorityUpdateResponse update(Long userId, Long requirementId, String priority) {
        Basic requirement = requirementQueryRepository.basic(requirementId)
                .orElseThrow(() -> new BusinessException(ErrorCode.REQ_404_NOT_FOUND));
        Long teamId = teamPermission.requireProjectMember(userId, requirement.projectId()).teamId();
        teamPermission.requireAdminWithAnyJob(userId, teamId, Job.PLANNER);
        if (!PRIORITIES.contains(priority)) {
            throw new BusinessException(ErrorCode.COMMON_400_VALIDATION,
                    "priority는 MUST / SHOULD / COULD / EXCLUDED 중에서 보내 주세요.");
        }
        jdbcClient.sql("UPDATE requirements SET priority = :priority, priority_confirmed = true WHERE requirement_id = :id")
                .param("priority", priority)
                .param("id", requirementId)
                .update();
        return new PriorityUpdateResponse(requirementId, priority, true);
    }
}
