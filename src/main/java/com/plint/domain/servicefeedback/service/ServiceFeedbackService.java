package com.plint.domain.servicefeedback.service;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.notification.service.OperatorNotifier;
import com.plint.domain.servicefeedback.dto.MyServiceFeedbackResponse;
import com.plint.domain.servicefeedback.dto.ServiceFeedbackAdminListResponse;
import com.plint.domain.servicefeedback.dto.ServiceFeedbackCreateRequest;
import com.plint.domain.servicefeedback.dto.ServiceFeedbackCreateResponse;
import com.plint.domain.servicefeedback.repository.ServiceFeedbackRepository;
import com.plint.domain.servicefeedback.repository.ServiceFeedbackRepository.Row;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.global.security.PlintOperator;
import com.plint.global.util.AdminSearch;
import com.plint.global.util.KstTime;

/**
 * Plint 서비스 피드백. 로그인한 사람 누구나 마이페이지에서 보내고 내가 보낸 것만 보며,
 * 모두가 보낸 피드백은 Plint 운영자({@link PlintOperator})만 봄
 */
@Service
@RequiredArgsConstructor
public class ServiceFeedbackService {

    // 마이페이지 목록에 보이는 최근 피드백 수
    private static final int MY_LIMIT = 50;
    private static final int MAX_SIZE = 20;
    private static final Set<String> KINDS = Set.of("INCONVENIENT", "BUG", "SUGGESTION", "ETC");
    private static final Set<String> SORTS = Set.of("LATEST", "OLDEST");

    private final ServiceFeedbackRepository serviceFeedbackRepository;
    private final OperatorNotifier operatorNotifier;

    @Transactional
    public ServiceFeedbackCreateResponse create(Long userId, ServiceFeedbackCreateRequest request) {
        Long feedbackId = serviceFeedbackRepository.insert(userId, request.kind(), request.content().strip());
        operatorNotifier.newFeedback(feedbackId, request.kind());
        return new ServiceFeedbackCreateResponse(feedbackId);
    }

    @Transactional(readOnly = true)
    public List<MyServiceFeedbackResponse> mine(Long userId) {
        return serviceFeedbackRepository.mine(userId, MY_LIMIT).stream()
                .map(row -> new MyServiceFeedbackResponse(row.serviceFeedbackId(), row.kind(), row.content(),
                        kst(row.createdAt())))
                .toList();
    }

    @Transactional(readOnly = true)
    /**
     * @param kind null이면 모든 종류
     * @param sort LATEST(최신순) / OLDEST(오래된순)
     */
    public ServiceFeedbackAdminListResponse adminList(Long userId, int page, int size, String kind, String sort,
                                                      String email, LocalDate from, LocalDate to) {
        if (!PlintOperator.is(serviceFeedbackRepository.email(userId).orElse(null))) {
            throw new BusinessException(ErrorCode.COMMON_403_FORBIDDEN, "Plint 운영자만 볼 수 있습니다.");
        }
        if (page < 1 || size < 1 || size > MAX_SIZE) {
            throw new BusinessException(ErrorCode.COMMON_400_VALIDATION,
                    "page는 1 이상, size는 1 ~ " + MAX_SIZE + "로 보내 주세요.");
        }
        if (kind != null && !KINDS.contains(kind)) {
            throw new BusinessException(ErrorCode.COMMON_400_VALIDATION,
                    "kind는 INCONVENIENT / BUG / SUGGESTION / ETC 중에서 보내 주세요.");
        }
        if (!SORTS.contains(sort)) {
            throw new BusinessException(ErrorCode.COMMON_400_VALIDATION, "sort는 LATEST / OLDEST 중에서 보내 주세요.");
        }
        AdminSearch search = AdminSearch.of(email, from, to);
        List<ServiceFeedbackAdminListResponse.Item> items = serviceFeedbackRepository.allPage(kind, search,
                        "LATEST".equals(sort),
                        (page - 1) * size, size)
                .stream()
                .map(ServiceFeedbackService::toItem)
                .toList();
        long total = serviceFeedbackRepository.count(kind, search);
        int totalPages = (int) ((total + size - 1) / size);
        return new ServiceFeedbackAdminListResponse(items, page, size, total, totalPages, page < totalPages);
    }

    private static ServiceFeedbackAdminListResponse.Item toItem(Row row) {
        return new ServiceFeedbackAdminListResponse.Item(row.serviceFeedbackId(), row.kind(), row.content(),
                row.userEmail(), kst(row.createdAt()));
    }

    private static OffsetDateTime kst(OffsetDateTime time) {
        return time.atZoneSameInstant(KstTime.ZONE).toOffsetDateTime();
    }
}
