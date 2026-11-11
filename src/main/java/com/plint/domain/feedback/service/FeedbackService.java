package com.plint.domain.feedback.service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.ai.entity.AiJobKind;
import com.plint.domain.ai.entity.AiJobStatus;
import com.plint.domain.ai.repository.AiJobRepository;
import com.plint.domain.feedback.dto.AppSearchResponse;
import com.plint.domain.feedback.dto.FeedbackListResponse;
import com.plint.domain.feedback.dto.FeedbackSettingsRequest;
import com.plint.domain.feedback.dto.FeedbackSettingsResponse;
import com.plint.domain.feedback.dto.FeedbackSettingsUpdateResponse;
import com.plint.domain.feedback.dto.FeedbackTopicsResponse;
import com.plint.domain.feedback.repository.FeedbackRepository;
import com.plint.domain.feedback.repository.FeedbackRepository.Item;
import com.plint.domain.feedback.repository.FeedbackRepository.Settings;
import com.plint.global.auth.TeamMembership;
import com.plint.global.auth.TeamPermission;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.global.util.KstTime;
import com.plint.infra.appstore.AppStoreClient;

/**
 * 사용자 피드백 (FDB-01 ~ 04) · 앱스토어 앱 검색. 목록 · 주제는 프로젝트 팀 멤버 누구나, 설정은 대표 관리자만
 */
@Service
public class FeedbackService {

    static final int MAX_SIZE = 50;
    private static final Set<String> CATEGORIES = Set.of("BUG", "INCONVENIENCE", "SUGGESTION", "POSITIVE");
    private static final Set<String> SOURCES = Set.of("FORM", "APP_STORE", "PLAY_STORE");
    private static final Pattern APP_STORE_ID = Pattern.compile("\\d{1,20}");
    private static final Pattern PACKAGE_NAME = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+");
    private static final int SURGE_MIN = 10;

    private final FeedbackRepository feedbackRepository;
    private final AiJobRepository aiJobRepository;
    private final TeamPermission teamPermission;
    private final AppStoreClient appStoreClient;
    private final String frontendUrl;

    public FeedbackService(FeedbackRepository feedbackRepository, AiJobRepository aiJobRepository,
                           TeamPermission teamPermission, AppStoreClient appStoreClient,
                           @Value("${frontend.url}") String frontendUrl) {
        this.feedbackRepository = feedbackRepository;
        this.aiJobRepository = aiJobRepository;
        this.teamPermission = teamPermission;
        this.appStoreClient = appStoreClient;
        this.frontendUrl = frontendUrl;
    }

    @Transactional(readOnly = true)
    public FeedbackListResponse list(Long userId, Long projectId, Long topicId, List<String> categories,
                                     List<String> sources, int page, int size) {
        teamPermission.requireProjectMember(userId, projectId);
        if (page < 1 || size < 1 || size > MAX_SIZE) {
            throw invalid("page는 1 이상, size는 1 ~ " + MAX_SIZE + "로 보내 주세요.");
        }
        List<String> categoryFilter = values(categories, CATEGORIES, "categories");
        List<String> sourceFilter = values(sources, SOURCES, "sources");
        if (topicId != null && !feedbackRepository.topicInProject(topicId, projectId)) {
            throw new BusinessException(ErrorCode.FEEDBACK_404_TOPIC_NOT_FOUND);
        }
        List<Item> all = feedbackRepository.list(projectId, topicId, categoryFilter, sourceFilter);
        int total = all.size();
        int from = (int) Math.min((page - 1L) * size, total);
        List<FeedbackListResponse.Item> items = all.subList(from, Math.min(from + size, total)).stream()
                .map(item -> new FeedbackListResponse.Item(item.feedbackId(), item.content(), item.category(),
                        item.source(), item.topic(), KstTime.toOffset(item.writtenAt()),
                        item.issueNo() == null ? null : "I-%02d".formatted(item.issueNo())))
                .toList();
        return new FeedbackListResponse(items, page, size, total, (int) Math.ceil(total / (double) size));
    }

    @Transactional(readOnly = true)
    public FeedbackTopicsResponse topics(Long userId, Long projectId) {
        teamPermission.requireProjectMember(userId, projectId);
        List<FeedbackTopicsResponse.Topic> topics = feedbackRepository.topics(projectId).stream()
                .map(topic -> new FeedbackTopicsResponse.Topic(topic.topicId(), topic.name(), topic.count(),
                        topic.last24h() >= SURGE_MIN && topic.last24h() * 7 >= topic.previous7d() * 2))
                .toList();
        boolean classifying = aiJobRepository.existsByProjectIdAndKindAndStatusIn(projectId,
                AiJobKind.FEEDBACK_CLASSIFY, List.of(AiJobStatus.QUEUED, AiJobStatus.RUNNING));
        return new FeedbackTopicsResponse(topics, feedbackRepository.spamCount(projectId), classifying);
    }

    /**
     * 처음 보면 공개 폼 링크를 만들어 둠
     */
    @Transactional
    public FeedbackSettingsResponse settings(Long userId, Long projectId) {
        requireOwner(userId, projectId);
        return response(feedbackRepository.settings(projectId));
    }

    @Transactional
    public FeedbackSettingsUpdateResponse updateSettings(Long userId, Long projectId, FeedbackSettingsRequest request) {
        requireOwner(userId, projectId);
        if (request == null || (request.formReceiving() == null && request.autoCollect() == null
                && request.appStoreId() == null && request.playStoreId() == null)) {
            throw invalid("바꿀 칸을 보내 주세요.");
        }
        Settings current = feedbackRepository.settings(projectId);
        String appStoreId = request.appStoreId() == null ? current.appStoreId() : blankToNull(request.appStoreId());
        String playStoreId = request.playStoreId() == null ? current.playStoreId() : blankToNull(request.playStoreId());
        if (appStoreId != null && !APP_STORE_ID.matcher(appStoreId).matches()) {
            throw invalid("앱스토어 앱 ID는 숫자로 보내 주세요.");
        }
        if (playStoreId != null && (playStoreId.length() > 100 || !PACKAGE_NAME.matcher(playStoreId).matches())) {
            throw invalid("플레이스토어 패키지 이름이 올바르지 않습니다. (예: com.grosery.shop)");
        }
        boolean formReceiving = request.formReceiving() == null ? current.formReceiving() : request.formReceiving();
        boolean autoCollect = request.autoCollect() == null ? current.autoCollect() : request.autoCollect();
        if (autoCollect && appStoreId == null) {
            throw new BusinessException(ErrorCode.FEEDBACK_400_STORE_ID_REQUIRED);
        }
        feedbackRepository.updateSettings(projectId, formReceiving, autoCollect, appStoreId, playStoreId);
        return new FeedbackSettingsUpdateResponse(formReceiving, autoCollect);
    }

    /**
     * 한국 앱스토어에서 앱 이름으로 검색 (사용자가 앱 ID 대신 이름으로 고르게)
     */
    public List<AppSearchResponse> searchApps(String query) {
        String term = query == null ? "" : query.strip();
        if (term.isEmpty() || term.length() > 100) {
            throw invalid("앱 이름을 1 ~ 100자로 입력해 주세요.");
        }
        try {
            return appStoreClient.search(term).stream()
                    .map(app -> new AppSearchResponse(app.appStoreId(), app.name(), app.developer(), app.iconUrl()))
                    .toList();
        } catch (AppStoreClient.AppStoreException e) {
            throw new BusinessException(ErrorCode.FEEDBACK_503_APP_STORE_UNAVAILABLE);
        }
    }

    private FeedbackSettingsResponse response(Settings settings) {
        LocalDateTime collected = settings.lastCollectedAt();
        return new FeedbackSettingsResponse(frontendUrl + "/f/" + settings.formSlug(), settings.formReceiving(),
                settings.autoCollect(), settings.appStoreId(), settings.playStoreId(), KstTime.toOffset(collected));
    }

    private void requireOwner(Long userId, Long projectId) {
        TeamMembership membership = teamPermission.requireProjectMember(userId, projectId);
        if (!membership.isOwner()) {
            throw new BusinessException(ErrorCode.COMMON_403_FORBIDDEN, "대표 관리자만 할 수 있습니다.");
        }
    }

    private static List<String> values(List<String> values, Set<String> allowed, String name) {
        if (values == null) {
            return List.of();
        }
        List<String> cleaned = values.stream().filter(value -> value != null && !value.isBlank()).toList();
        for (String value : cleaned) {
            if (!allowed.contains(value)) {
                throw invalid("%s 값이 올바르지 않습니다: %s".formatted(name, value));
            }
        }
        return cleaned;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.COMMON_400_VALIDATION, message);
    }
}
