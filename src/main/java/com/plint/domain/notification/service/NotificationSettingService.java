package com.plint.domain.notification.service;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.notification.dto.NotificationSettingsRequest;
import com.plint.domain.notification.dto.NotificationSettingsResponse;
import com.plint.domain.notification.repository.NotificationSettingRepository;
import com.plint.domain.notification.repository.NotificationSettingRepository.TeamTimes;
import com.plint.domain.notification.service.NotificationCatalog.Type;
import com.plint.global.auth.TeamPermission;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;

/**
 * 팀 알림 설정 (TEAM-17 · 18). 관리자 누구나 (정책서 0-1 · 15c). 저장한 적 없는 종류는 기본값
 */
@Service
@RequiredArgsConstructor
public class NotificationSettingService {

    static final int MAX_DIGEST_TIMES = 3;
    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");
    private static final Set<String> MODES = Set.of(NotificationCatalog.INSTANT, NotificationCatalog.DIGEST,
            NotificationCatalog.OFF);

    private final NotificationSettingRepository notificationSettingRepository;
    private final TeamPermission teamPermission;

    @Transactional(readOnly = true)
    public NotificationSettingsResponse get(Long userId, Long teamId) {
        teamPermission.requireAdmin(userId, teamId);
        Map<String, String> saved = notificationSettingRepository.modes(teamId);
        List<NotificationSettingsResponse.Item> items = NotificationCatalog.TYPES.stream()
                .map(type -> new NotificationSettingsResponse.Item(type.type(), type.group(),
                        type.locked() ? type.defaultMode() : saved.getOrDefault(type.type(), type.defaultMode()),
                        type.locked()))
                .toList();
        TeamTimes times = notificationSettingRepository.times(teamId);
        List<String> digestTimes = times.digestTimes().isEmpty() ? NotificationCatalog.DEFAULT_DIGEST_TIMES
                : times.digestTimes().stream().map(HH_MM::format).toList();
        boolean dnd = times.dndStart() != null && times.dndEnd() != null;
        return new NotificationSettingsResponse(items, digestTimes, new NotificationSettingsResponse.Dnd(dnd,
                dnd ? HH_MM.format(times.dndStart()) : null, dnd ? HH_MM.format(times.dndEnd()) : null));
    }

    @Transactional
    public void save(Long userId, Long teamId, NotificationSettingsRequest request) {
        teamPermission.requireAdmin(userId, teamId);
        if (request == null) {
            throw invalid("알림 설정을 보내 주세요.");
        }
        List<NotificationSettingsRequest.Item> items = request.items() == null ? List.of() : request.items();
        Set<String> types = new HashSet<>();
        for (NotificationSettingsRequest.Item item : items) {
            Type type = item == null ? null : NotificationCatalog.find(item.type())
                    .orElseThrow(() -> invalid("알림 종류가 올바르지 않습니다: " + item.type()));
            if (type == null || item.mode() == null || !MODES.contains(item.mode())) {
                throw invalid("mode는 INSTANT / DIGEST / OFF 중에서 보내 주세요.");
            }
            if (!types.add(type.type())) {
                throw invalid("같은 알림 종류를 두 번 보냈습니다: " + type.type());
            }
            if (type.locked() && !type.defaultMode().equals(item.mode())) {
                throw new BusinessException(ErrorCode.NOTIFICATION_400_LOCKED_TYPE);
            }
        }
        TeamTimes current = notificationSettingRepository.times(teamId);
        // 요약 시간을 안 보내면 지금 값 그대로 (저장한 적 없으면 기본값)
        List<String> digestTimes = request.digestTimes() != null ? digestTimes(request.digestTimes())
                : current.digestTimes().isEmpty() ? NotificationCatalog.DEFAULT_DIGEST_TIMES
                : current.digestTimes().stream().map(HH_MM::format).toList();
        LocalTime dndStart = current.dndStart();
        LocalTime dndEnd = current.dndEnd();
        if (request.dnd() != null) {
            if (request.dnd().enabled() == null) {
                throw invalid("dnd.enabled를 보내 주세요. (켜기 true / 끄기 false)");
            }
            if (request.dnd().enabled()) {
                dndStart = time(request.dnd().start(), "방해 금지 시작 시간");
                dndEnd = time(request.dnd().end(), "방해 금지 끝 시간");
                if (dndStart.equals(dndEnd)) {
                    throw invalid("방해 금지 시작 · 끝 시간이 같습니다.");
                }
            } else {
                dndStart = null;
                dndEnd = null;
            }
        }
        for (NotificationSettingsRequest.Item item : items) {
            if (!NotificationCatalog.find(item.type()).orElseThrow().locked()) {
                notificationSettingRepository.saveMode(teamId, item.type(), item.mode());
            }
        }
        notificationSettingRepository.saveTimes(teamId, digestTimes, dndStart, dndEnd);
    }

    // 1~3개, 중복 없이, 시간 순으로 저장
    private static List<String> digestTimes(List<String> requested) {
        if (requested == null || requested.isEmpty()) {
            throw invalid("요약 메일 받을 시간을 최소 1개 이상 설정해 주세요.");
        }
        if (requested.size() > MAX_DIGEST_TIMES) {
            throw invalid("요약 메일 시간은 최대 3개까지 설정할 수 있습니다.");
        }
        Set<LocalTime> times = new LinkedHashSet<>();
        for (String value : requested) {
            if (!times.add(time(value, "요약 메일 시간"))) {
                throw invalid("이미 설정된 시간입니다.");
            }
        }
        return times.stream().sorted().map(HH_MM::format).toList();
    }

    private static LocalTime time(String value, String name) {
        try {
            return LocalTime.parse(value == null ? "" : value, HH_MM);
        } catch (DateTimeParseException e) {
            throw invalid("%s은 HH:mm 형식으로 보내 주세요.".formatted(name));
        }
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.COMMON_400_VALIDATION, message);
    }
}
