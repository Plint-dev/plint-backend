package com.plint.domain.project.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.project.dto.ProjectHiddenResponse;
import com.plint.domain.project.repository.ProjectManageRepository;
import com.plint.global.auth.Job;
import com.plint.global.auth.TeamPermission;
import com.plint.global.auth.TeamPermission.ProjectState;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;

/**
 * 프로젝트 숨김 · 숨김 해제 · 삭제. 프로젝트를 만드는 사람(관리자 + 기획 직무)만
 */
@Service
@RequiredArgsConstructor
public class ProjectManageService {

    private final TeamPermission teamPermission;
    private final ProjectManageRepository projectManageRepository;

    @Transactional
    public ProjectHiddenResponse hide(Long userId, Long projectId) {
        ProjectState project = requireManager(userId, projectId);
        if (project.hidden()) {
            throw new BusinessException(ErrorCode.PROJECT_409_ALREADY_HIDDEN);
        }
        projectManageRepository.setHidden(projectId, true);
        return new ProjectHiddenResponse(projectId, true);
    }

    @Transactional
    public ProjectHiddenResponse unhide(Long userId, Long projectId) {
        ProjectState project = requireManager(userId, projectId);
        if (!project.hidden()) {
            throw new BusinessException(ErrorCode.PROJECT_409_NOT_HIDDEN);
        }
        projectManageRepository.setHidden(projectId, false);
        return new ProjectHiddenResponse(projectId, false);
    }

    /**
     * 이름을 그대로 입력해야 삭제 (앞뒤 공백은 무시). 숨긴 프로젝트도 삭제 가능
     */
    @Transactional
    public void delete(Long userId, Long projectId, String name) {
        ProjectState project = requireManager(userId, projectId);
        if (!project.name().strip().equals(name.strip())) {
            throw new BusinessException(ErrorCode.PROJECT_400_NAME_MISMATCH);
        }
        projectManageRepository.delete(projectId);
    }

    private ProjectState requireManager(Long userId, Long projectId) {
        ProjectState project = teamPermission.projectState(projectId);
        teamPermission.requireAdminWithAnyJob(userId, project.teamId(), Job.PLANNER);
        return project;
    }
}
