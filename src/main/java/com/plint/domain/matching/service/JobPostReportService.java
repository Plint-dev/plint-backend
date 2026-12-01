package com.plint.domain.matching.service;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.matching.dto.JobPostReportAdminListResponse;
import com.plint.domain.matching.dto.JobPostReportRequest;
import com.plint.domain.matching.dto.JobPostReportResponse;
import com.plint.domain.matching.repository.JobPostReportRepository;
import com.plint.domain.matching.repository.JobPostReportRepository.Target;
import com.plint.domain.matching.repository.JobPostRepository;
import com.plint.domain.notification.service.OperatorNotifier;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.global.security.PlintOperator;
import com.plint.global.util.AdminSearch;

/**
 * 모집 공고 신고 (MAT-26). 로그인한 사람 누구나, 한 공고에 한 번만. 우리 팀 공고는 신고할 수 없음.
 * 신고한 사실은 공고 팀에 알리지 않음
 */
@Service
@RequiredArgsConstructor
public class JobPostReportService {

    static final int REASON_LIMIT = 500;
    private static final String DRAFT = "DRAFT";
    private static final int MAX_SIZE = 20;
    private static final Set<String> POST_STATUSES = Set.of("DRAFT", "OPEN", "CLOSED");
    private static final Set<String> SORTS = Set.of("LATEST", "MOST_REPORTED");

    private final JobPostRepository jobPostRepository;
    private final JobPostReportRepository jobPostReportRepository;
    private final OperatorNotifier operatorNotifier;

    @Transactional
    public JobPostReportResponse report(Long userId, Long postId, JobPostReportRequest request) {
        String reason = request == null || request.reason() == null || request.reason().isBlank()
                ? null : request.reason().strip();
        if (reason != null && reason.length() > REASON_LIMIT) {
            throw new BusinessException(ErrorCode.COMMON_400_VALIDATION,
                    "신고 사유는 %d자까지 쓸 수 있습니다.".formatted(REASON_LIMIT));
        }
        Target target = jobPostReportRepository.findTarget(postId)
                .orElseThrow(() -> new BusinessException(ErrorCode.MATCH_404_POST_NOT_FOUND));
        boolean member = jobPostRepository.isActiveMember(userId, target.teamId());
        // 임시 저장한 공고는 팀 밖에는 없는 공고 (상세 조회와 같게)
        if (DRAFT.equals(target.status()) && !member) {
            throw new BusinessException(ErrorCode.MATCH_404_POST_NOT_FOUND);
        }
        if (member) {
            throw new BusinessException(ErrorCode.MATCH_403_OWN_POST_REPORT);
        }
        Long reportId = jobPostReportRepository.insert(postId, userId, reason)
                .orElseThrow(() -> new BusinessException(ErrorCode.MATCH_409_ALREADY_REPORTED));
        operatorNotifier.newReport(postId);
        return new JobPostReportResponse(reportId);
    }

    /**
     * Plint 운영자만. 최신순, page는 1부터 · size 최대 20
     */
    @Transactional(readOnly = true)
    public JobPostReportAdminListResponse adminList(Long userId, int page, int size, String keyword, String status,
                                                     LocalDate from, LocalDate to, String sort) {
        if (!PlintOperator.is(jobPostReportRepository.email(userId).orElse(null))) {
            throw new BusinessException(ErrorCode.COMMON_403_FORBIDDEN, "Plint 운영자만 볼 수 있습니다.");
        }
        if (page < 1 || size < 1 || size > MAX_SIZE) {
            throw new BusinessException(ErrorCode.COMMON_400_VALIDATION,
                    "page는 1 이상, size는 1 ~ " + MAX_SIZE + "로 보내 주세요.");
        }
        if (status != null && !POST_STATUSES.contains(status)) {
            throw new BusinessException(ErrorCode.COMMON_400_VALIDATION, "status는 DRAFT / OPEN / CLOSED 중에서 보내 주세요.");
        }
        if (!SORTS.contains(sort)) {
            throw new BusinessException(ErrorCode.COMMON_400_VALIDATION, "sort는 LATEST / MOST_REPORTED 중에서 보내 주세요.");
        }
        AdminSearch search = AdminSearch.of(keyword, from, to);
        List<JobPostReportAdminListResponse.Item> items = jobPostReportRepository.adminPage(search, status,
                        "MOST_REPORTED".equals(sort), (page - 1) * size, size)
                .stream()
                .map(row -> new JobPostReportAdminListResponse.Item(row.reportId(), row.postId(), row.postTitle(),
                        row.teamName(), row.postStatus(), row.reportCount(), row.reason(), row.reporterEmail(),
                        row.createdAt()))
                .toList();
        long total = jobPostReportRepository.count(search, status);
        int totalPages = (int) ((total + size - 1) / size);
        return new JobPostReportAdminListResponse(items, page, size, total, totalPages, page < totalPages);
    }
}
