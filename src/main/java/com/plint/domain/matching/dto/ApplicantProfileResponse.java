package com.plint.domain.matching.dto;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 지원용 프로필 하나 (MAT-21 ~ 25)
 *
 * @param githubUrl GitHub을 연결했으면 연결한 계정 주소
 */
public record ApplicantProfileResponse(Long profileId, String title, boolean isDefault, List<String> roles,
                                       List<String> skills, String availableHours, String workType,
                                       String portfolioUrl, String githubUrl, OffsetDateTime updatedAt) {
}
