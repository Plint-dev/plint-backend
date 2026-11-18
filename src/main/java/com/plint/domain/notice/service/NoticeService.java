package com.plint.domain.notice.service;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.notice.dto.NoticeCreateRequest;
import com.plint.domain.notice.dto.NoticeCreateResponse;
import com.plint.domain.notice.dto.NoticeDetailResponse;
import com.plint.domain.notice.dto.NoticeListResponse;
import com.plint.domain.notice.repository.NoticeRepository;
import com.plint.domain.notice.repository.NoticeRepository.Row;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.global.util.KstTime;

/**
 * 관리자 공지 (NOTICE-01 ~ 03). 서비스 전체 공지라 팀과 관계없이 로그인한 사람 누구나 보고, 올리기는 Plint 운영자만
 */
@Service
public class NoticeService {

    // 이 기간 안에 올렸고 읽지 않았으면 N 표시
    static final Duration NEW_PERIOD = Duration.ofDays(7);
    private static final int MAX_SIZE = 50;

    private final NoticeRepository noticeRepository;
    private final Set<String> operatorEmails;

    public NoticeService(NoticeRepository noticeRepository,
                         @Value("${plint.operator-emails:}") String operatorEmails) {
        this.noticeRepository = noticeRepository;
        this.operatorEmails = Arrays.stream(operatorEmails.split(","))
                .map(email -> email.strip().toLowerCase(Locale.ROOT))
                .filter(email -> !email.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    @Transactional
    public NoticeCreateResponse create(Long userId, NoticeCreateRequest request) {
        String email = noticeRepository.email(userId).map(value -> value.toLowerCase(Locale.ROOT)).orElse("");
        if (!operatorEmails.contains(email)) {
            throw new BusinessException(ErrorCode.NOTICE_403_NOT_OPERATOR);
        }
        return new NoticeCreateResponse(noticeRepository.insert(request.kind(), request.title().strip(),
                request.content().strip(), userId));
    }

    @Transactional(readOnly = true)
    public NoticeListResponse list(Long userId, int page, int size) {
        if (page < 1 || size < 1 || size > MAX_SIZE) {
            throw new BusinessException(ErrorCode.COMMON_400_VALIDATION,
                    "page는 1 이상, size는 1 ~ " + MAX_SIZE + "로 보내 주세요.");
        }
        OffsetDateTime newSince = OffsetDateTime.now().minus(NEW_PERIOD);
        List<NoticeListResponse.Item> items = noticeRepository.page(userId, (page - 1) * size, size).stream()
                .map(row -> new NoticeListResponse.Item(row.noticeId(), row.kind(), row.title(), kst(row),
                        row.read(), !row.read() && !row.createdAt().isBefore(newSince)))
                .toList();
        long total = noticeRepository.count();
        int totalPages = (int) ((total + size - 1) / size);
        return new NoticeListResponse(noticeRepository.countUnreadSince(userId, newSince), items, page, size, total,
                totalPages, page < totalPages);
    }

    /**
     * 상세를 열면 읽음
     */
    @Transactional
    public NoticeDetailResponse detail(Long userId, Long noticeId) {
        Row row = noticeRepository.find(noticeId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOTICE_404_NOT_FOUND));
        noticeRepository.markRead(noticeId, userId);
        return new NoticeDetailResponse(row.noticeId(), row.kind(), row.title(), row.content(), kst(row));
    }

    private static OffsetDateTime kst(Row row) {
        return row.createdAt().atZoneSameInstant(KstTime.ZONE).toOffsetDateTime();
    }
}
