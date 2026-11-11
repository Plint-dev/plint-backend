package com.plint.domain.matching.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import com.plint.domain.matching.dto.StageResponse;

/**
 * 지원 단계 변경 (MAT-16): 단계를 저장(커밋)한 뒤 지원자에게 메일. 메일 실패는 mailSent=false로만 알림
 */
@Service
@RequiredArgsConstructor
public class ApplicationStageService {

    private final ApplicationService applicationService;
    private final ApplicationStageMailService applicationStageMailService;

    public StageResponse changeStage(Long userId, Long applicationId, String status) {
        StageChange change = applicationService.changeStage(userId, applicationId, status);
        boolean mailSent = applicationStageMailService.send(change);
        return new StageResponse(change.applicationId(), change.status(), change.inviteId(), mailSent);
    }
}
