package com.plint.domain.user.service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.sql.Array;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.plint.domain.user.dto.AccountResponse;
import com.plint.domain.user.dto.HomeSettingsResponse;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.infra.storage.FileStorage;

/**
 * 마이페이지 계정 (AUTH-13 ~ 16): 이름 · 프로필 이미지 · 홈 칸 구성
 */
@Service
@RequiredArgsConstructor
public class AccountService {

    // 홈 4칸 중 관리자 공지를 뺀 3칸에 넣을 수 있는 정보
    static final List<String> WIDGETS = List.of("WEEK_ISSUES", "PROJECT_ISSUES", "MY_REQUESTS", "MY_TASKS",
            "ISSUES_TO_DECIDE", "RECRUITING");
    static final List<String> DEFAULT_WIDGETS = List.of("WEEK_ISSUES", "PROJECT_ISSUES", "MY_REQUESTS");
    private static final int WIDGET_SLOTS = 3;
    private static final long MAX_IMAGE_BYTES = 5L * 1024 * 1024;
    private static final Map<String, String> IMAGE_TYPES = Map.of(
            "image/png", "png", "image/jpeg", "jpg", "image/webp", "webp");
    private static final Duration IMAGE_URL_VALIDITY = Duration.ofHours(1);

    private final JdbcClient jdbcClient;
    private final FileStorage fileStorage;

    @Transactional
    public AccountResponse rename(Long userId, String name) {
        String trimmed = name.strip();
        if (trimmed.isEmpty()) {
            throw new BusinessException(ErrorCode.COMMON_400_VALIDATION, "이름을 입력해 주세요.");
        }
        jdbcClient.sql("UPDATE users SET name = :name, updated_at = now() WHERE user_id = :userId")
                .param("name", trimmed)
                .param("userId", userId)
                .update();
        return new AccountResponse(trimmed, profileImageUrl(userId));
    }

    /**
     * 이미지 바이트의 앞부분(매직 넘버)으로 종류를 확인하고 사용자마다 새 위치에 저장 (옛 링크는 만료되며 사라짐)
     */
    @Transactional
    public AccountResponse uploadProfileImage(Long userId, MultipartFile file) {
        if (file == null || file.isEmpty() || file.getSize() > MAX_IMAGE_BYTES) {
            throw new BusinessException(ErrorCode.USER_400_INVALID_IMAGE);
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        String extension = Optional.ofNullable(detect(bytes)).map(IMAGE_TYPES::get)
                .orElseThrow(() -> new BusinessException(ErrorCode.USER_400_INVALID_IMAGE));
        String key = "users/%d/profile-%s.%s".formatted(userId, UUID.randomUUID(), extension);
        fileStorage.save(key, bytes);
        jdbcClient.sql("UPDATE users SET profile_image_key = :key, updated_at = now() WHERE user_id = :userId")
                .param("key", key)
                .param("userId", userId)
                .update();
        return new AccountResponse(name(userId), fileStorage.temporaryUrl(key, IMAGE_URL_VALIDITY));
    }

    @Transactional
    public AccountResponse removeProfileImage(Long userId) {
        jdbcClient.sql("UPDATE users SET profile_image_key = NULL, updated_at = now() WHERE user_id = :userId")
                .param("userId", userId)
                .update();
        return new AccountResponse(name(userId), null);
    }

    /**
     * @return 프로필 이미지 임시 링크 (없으면 null)
     */
    @Transactional(readOnly = true)
    public String profileImageUrl(Long userId) {
        return jdbcClient.sql("SELECT profile_image_key FROM users WHERE user_id = :userId")
                .param("userId", userId)
                .query(String.class)
                .optional()
                .map(key -> fileStorage.temporaryUrl(key, IMAGE_URL_VALIDITY))
                .orElse(null);
    }

    @Transactional(readOnly = true)
    public HomeSettingsResponse homeSettings(Long userId) {
        List<String> saved = jdbcClient.sql("SELECT home_widgets FROM users WHERE user_id = :userId")
                .param("userId", userId)
                .query((rs, rowNum) -> {
                    Array array = rs.getArray("home_widgets");
                    return array == null ? null : List.of((String[]) array.getArray());
                })
                .optional()
                .orElse(null);
        return new HomeSettingsResponse(saved == null ? DEFAULT_WIDGETS : saved, WIDGETS);
    }

    @Transactional
    public HomeSettingsResponse saveHomeSettings(Long userId, List<String> widgets) {
        if (widgets.size() != WIDGET_SLOTS || !WIDGETS.containsAll(widgets)
                || new HashSet<>(widgets).size() != widgets.size()) {
            throw new BusinessException(ErrorCode.COMMON_400_VALIDATION,
                    "홈 칸은 " + String.join(" / ", WIDGETS) + " 중 서로 다른 " + WIDGET_SLOTS + "개를 보내 주세요.");
        }
        jdbcClient.sql("UPDATE users SET home_widgets = CAST(:widgets AS text[]), updated_at = now() WHERE user_id = :userId")
                .param("widgets", "{" + String.join(",", widgets) + "}")
                .param("userId", userId)
                .update();
        return new HomeSettingsResponse(widgets, WIDGETS);
    }

    private String name(Long userId) {
        return jdbcClient.sql("SELECT name FROM users WHERE user_id = :userId")
                .param("userId", userId)
                .query(String.class)
                .single();
    }

    // PNG · JPEG · WEBP 파일 앞부분
    private static String detect(byte[] bytes) {
        if (bytes.length >= 8 && (bytes[0] & 0xFF) == 0x89 && bytes[1] == 'P' && bytes[2] == 'N' && bytes[3] == 'G') {
            return "image/png";
        }
        if (bytes.length >= 3 && (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xD8 && (bytes[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        if (bytes.length >= 12 && bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
                && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P') {
            return "image/webp";
        }
        return null;
    }
}
