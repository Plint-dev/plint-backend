package com.plint.domain.notification.service;

import java.util.List;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.notification.dto.HomeRequestsResponse;
import com.plint.domain.notification.repository.NotificationRepository;
import com.plint.domain.notification.repository.NotificationRepository.Row;
import com.plint.global.auth.TeamPermission;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.global.util.KstTime;

/**
 * 홈 "내 요청 건" (NOTI-03). 알림에서 안 읽은 요청만 모아 보여 주고, 읽음은 열었을 때 알림 읽음(NOTI-02)으로
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class HomeRequestService {

    private static final int MAX_SIZE = 50;
    private static final Map<String, String> KINDS = Map.of(
            "OPINION_REQUESTED", "OPINION_REQUEST",
            "ISSUE_ASSIGNED", "ISSUE_ASSIGNED",
            "TASK_UPDATE_CREATED", "TASK_UPDATE");
    private static final List<String> TYPES = List.copyOf(KINDS.keySet());

    private final NotificationRepository notificationRepository;
    private final TeamPermission teamPermission;

    public HomeRequestsResponse mine(Long userId, Long projectId, int size) {
        teamPermission.requireProjectMember(userId, projectId);
        if (size < 1 || size > MAX_SIZE) {
            throw new BusinessException(ErrorCode.COMMON_400_VALIDATION, "size는 1~" + MAX_SIZE + " 사이로 보내 주세요.");
        }
        List<HomeRequestsResponse.Item> items = notificationRepository.unreadInProject(userId, projectId, TYPES, size)
                .stream()
                .map(HomeRequestService::item)
                .toList();
        return new HomeRequestsResponse(notificationRepository.countUnreadInProject(userId, projectId, TYPES), items);
    }

    private static HomeRequestsResponse.Item item(Row row) {
        NotificationTypes.Spec spec = NotificationTypes.find(row.type()).orElseThrow();
        return new HomeRequestsResponse.Item(row.notificationId(), KINDS.get(row.type()),
                spec.title().apply(row.payload()), description(row), row.createdAt().atZoneSameInstant(KstTime.ZONE)
                .toOffsetDateTime(), NotificationTypes.link(spec, row.teamId(), row.payload()));
    }

    private static String description(Row row) {
        Map<String, Object> payload = row.payload();
        if ("TASK_UPDATE_CREATED".equals(row.type())) {
            Object counts = payload.get("counts");
            if (counts instanceof Map<?, ?> map) {
                return "추가 %s · 수정 %s · 삭제 %s".formatted(count(map, "add"), count(map, "modify"), count(map, "delete"));
            }
            return null;
        }
        Object label = payload.get("label");
        Object title = payload.get("title");
        return label == null || title == null ? null : label + " " + title;
    }

    private static Object count(Map<?, ?> counts, String key) {
        Object value = counts.get(key);
        return value == null ? 0 : value;
    }
}
