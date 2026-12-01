package com.plint.domain.notice.service;

import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.notice.dto.NoticeAdminDetailResponse;
import com.plint.domain.notice.dto.NoticeAdminListResponse;
import com.plint.domain.notice.dto.NoticeCreateRequest;
import com.plint.domain.notice.dto.NoticeCreateResponse;
import com.plint.domain.notice.dto.NoticeDetailResponse;
import com.plint.domain.notice.dto.NoticeHiddenResponse;
import com.plint.domain.notice.dto.NoticeListResponse;
import com.plint.domain.notice.repository.NoticeRepository;
import com.plint.domain.notice.repository.NoticeRepository.Row;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.global.security.PlintOperator;
import com.plint.global.util.AdminSearch;
import com.plint.global.util.KstTime;

/**
 * 관리자 공지 (NOTICE-01 ~ 08). 서비스 전체 공지라 팀과 관계없이 로그인한 사람 누구나 보고(숨긴 공지 빼고),
 * 올리기 · 고치기 · 숨기기 · 지우기와 운영자 화면 조회는 Plint 운영자({@link PlintOperator})만
 */
@Service
@RequiredArgsConstructor
public class NoticeService {

    private static final Set<String> ADMIN_KINDS = Set.of("MAINTENANCE", "UPDATE", "NOTICE");

    // 이 기간 안에 올렸고 읽지 않았으면 N 표시
    static final Duration NEW_PERIOD = Duration.ofDays(7);
    private static final int MAX_SIZE = 10;

    private final NoticeRepository noticeRepository;

    @Transactional
    public NoticeCreateResponse create(Long userId, NoticeCreateRequest request) {
        checkOperator(userId);
        return new NoticeCreateResponse(noticeRepository.insert(request.kind(), request.title().strip(),
                request.content().strip(), userId));
    }

    /**
     * 숨긴 공지도 고칠 수 있음. 숨김 상태 · 읽음 기록은 그대로 둠
     */
    @Transactional
    public NoticeAdminDetailResponse update(Long userId, Long noticeId, NoticeCreateRequest request) {
        checkOperator(userId);
        if (noticeRepository.update(noticeId, request.kind(), request.title().strip(), request.content().strip()) == 0) {
            throw new BusinessException(ErrorCode.NOTICE_404_NOT_FOUND);
        }
        return toAdminDetail(noticeRepository.find(noticeId).orElseThrow());
    }

    /**
     * 숨기면 사용자 화면(목록 · N · 상세)에서만 빠지고 운영자 화면에는 남음
     */
    @Transactional
    public NoticeHiddenResponse updateHidden(Long userId, Long noticeId, boolean hidden) {
        checkOperator(userId);
        if (noticeRepository.updateHidden(noticeId, hidden) == 0) {
            throw new BusinessException(ErrorCode.NOTICE_404_NOT_FOUND);
        }
        return new NoticeHiddenResponse(noticeId, hidden);
    }

    /**
     * 읽음 기록도 같이 지워짐 (FK cascade)
     */
    @Transactional
    public void delete(Long userId, Long noticeId) {
        checkOperator(userId);
        if (noticeRepository.delete(noticeId) == 0) {
            throw new BusinessException(ErrorCode.NOTICE_404_NOT_FOUND);
        }
    }

    /**
     * 사용자 화면용. 운영자가 불러도 숨긴 공지는 빠짐
     */
    @Transactional(readOnly = true)
    public NoticeListResponse list(Long userId, int page, int size) {
        checkPage(page, size);
        OffsetDateTime newSince = OffsetDateTime.now().minus(NEW_PERIOD);
        List<NoticeListResponse.Item> items = noticeRepository.visiblePage(userId, (page - 1) * size, size).stream()
                .map(row -> new NoticeListResponse.Item(row.noticeId(), row.kind(), row.title(), kst(row.createdAt()),
                        row.read(), !row.read() && !row.createdAt().isBefore(newSince)))
                .toList();
        long total = noticeRepository.countVisible();
        int totalPages = (int) ((total + size - 1) / size);
        return new NoticeListResponse(noticeRepository.countUnreadSince(userId, newSince), items, page, size, total,
                totalPages, page < totalPages);
    }

    /**
     * 상세를 열면 읽음. 숨긴 공지는 운영자가 열어도 404
     */
    @Transactional
    public NoticeDetailResponse detail(Long userId, Long noticeId) {
        Row row = noticeRepository.find(noticeId)
                .filter(found -> !found.hidden())
                .orElseThrow(() -> new BusinessException(ErrorCode.NOTICE_404_NOT_FOUND));
        noticeRepository.markRead(noticeId, userId);
        return new NoticeDetailResponse(row.noticeId(), row.kind(), row.title(), row.content(), kst(row.createdAt()),
                kst(row.updatedAt()));
    }

    /**
     * 운영자 화면용 목록. 숨긴 공지 포함
     */
    @Transactional(readOnly = true)
    public NoticeAdminListResponse adminList(Long userId, int page, int size, String keyword, String kind,
                                             Boolean hidden, LocalDate from, LocalDate to) {
        checkOperator(userId);
        checkPage(page, size);
        if (kind != null && !ADMIN_KINDS.contains(kind)) {
            throw new BusinessException(ErrorCode.COMMON_400_VALIDATION,
                    "kind는 MAINTENANCE / UPDATE / NOTICE 중에서 보내 주세요.");
        }
        AdminSearch search = AdminSearch.of(keyword, from, to);
        List<NoticeAdminListResponse.Item> items = noticeRepository.allPage(search, kind, hidden,
                        (page - 1) * size, size).stream()
                .map(row -> new NoticeAdminListResponse.Item(row.noticeId(), row.kind(), row.title(), row.hidden(),
                        kst(row.createdAt()), kst(row.updatedAt())))
                .toList();
        long total = noticeRepository.countAll(search, kind, hidden);
        int totalPages = (int) ((total + size - 1) / size);
        return new NoticeAdminListResponse(items, page, size, total, totalPages, page < totalPages);
    }

    /**
     * 운영자 화면용 상세 (수정 화면). 숨긴 공지 포함, 읽음 처리 안 함
     */
    @Transactional(readOnly = true)
    public NoticeAdminDetailResponse adminDetail(Long userId, Long noticeId) {
        checkOperator(userId);
        return noticeRepository.find(noticeId)
                .map(NoticeService::toAdminDetail)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOTICE_404_NOT_FOUND));
    }

    private static void checkPage(int page, int size) {
        if (page < 1 || size < 1 || size > MAX_SIZE) {
            throw new BusinessException(ErrorCode.COMMON_400_VALIDATION,
                    "page는 1 이상, size는 1 ~ " + MAX_SIZE + "로 보내 주세요.");
        }
    }

    private void checkOperator(Long userId) {
        if (!PlintOperator.is(noticeRepository.email(userId).orElse(null))) {
            throw new BusinessException(ErrorCode.NOTICE_403_NOT_OPERATOR);
        }
    }

    private static NoticeAdminDetailResponse toAdminDetail(Row row) {
        return new NoticeAdminDetailResponse(row.noticeId(), row.kind(), row.title(), row.content(), row.hidden(),
                kst(row.createdAt()), kst(row.updatedAt()));
    }

    private static OffsetDateTime kst(OffsetDateTime time) {
        return time == null ? null : time.atZoneSameInstant(KstTime.ZONE).toOffsetDateTime();
    }
}
