package com.plint.domain.notification.service;

import java.util.List;
import java.util.Map;
import java.util.Objects;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.notification.dto.NotificationListResponse;
import com.plint.domain.notification.dto.NotificationReadRequest;
import com.plint.domain.notification.dto.NotificationReadResponse;
import com.plint.domain.notification.repository.NotificationRepository;
import com.plint.domain.notification.repository.NotificationRepository.Row;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.global.util.KstTime;

/**
 * 내 알림 목록 (NOTI-01) · 읽음 (NOTI-02). 제목 · 이동 링크는 알림 종류(NotificationTypes)와 payload로 만듦
 */
@Service
@RequiredArgsConstructor
public class NotificationService {

    private static final int MAX_SIZE = 100;

    private final NotificationRepository notificationRepository;

    @Transactional(readOnly = true)
    public NotificationListResponse mine(Long userId, boolean unreadOnly, int page, int size) {
        if (page < 1) {
            throw invalid("page는 1부터 보내 주세요.");
        }
        if (size < 1 || size > MAX_SIZE) {
            throw invalid("size는 1~" + MAX_SIZE + " 사이로 보내 주세요.");
        }
        long total = notificationRepository.count(userId, unreadOnly);
        List<NotificationListResponse.Item> items = notificationRepository
                .mine(userId, unreadOnly, (page - 1) * size, size).stream()
                .map(NotificationService::item)
                .toList();
        int totalPages = (int) ((total + size - 1) / size);
        int unread = (int) (unreadOnly ? total : notificationRepository.count(userId, true));
        return new NotificationListResponse(unread, items, page, size, total, totalPages, page < totalPages);
    }

    @Transactional
    public NotificationReadResponse read(Long userId, NotificationReadRequest request) {
        List<Long> ids = request == null || request.ids() == null ? List.of()
                : request.ids().stream().filter(Objects::nonNull).distinct().toList();
        notificationRepository.markRead(userId, ids);
        return new NotificationReadResponse((int) notificationRepository.count(userId, true));
    }

    private static NotificationListResponse.Item item(Row row) {
        NotificationTypes.Spec spec = NotificationTypes.find(row.type()).orElse(null);
        String title = spec == null ? "새 알림이 있어요" : spec.title().apply(row.payload());
        Map<String, Object> link = spec == null ? Map.of() : NotificationTypes.link(spec, row.teamId(), row.payload());
        return new NotificationListResponse.Item(row.notificationId(), row.type(), title, link, row.read(),
                row.createdAt() == null ? null : row.createdAt().atZoneSameInstant(KstTime.ZONE).toOffsetDateTime());
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.COMMON_400_VALIDATION, message);
    }
}
