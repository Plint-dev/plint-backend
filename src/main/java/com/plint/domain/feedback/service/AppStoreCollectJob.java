package com.plint.domain.feedback.service;

import java.time.Duration;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.plint.domain.feedback.repository.FeedbackRepository;
import com.plint.domain.feedback.repository.FeedbackRepository.Settings;
import com.plint.domain.notification.repository.NotificationRepository;
import com.plint.global.util.KstTime;
import com.plint.infra.appstore.AppStoreClient;
import com.plint.infra.appstore.AppStoreClient.Review;

/**
 * 스토어 리뷰 자동 수집 (매일 03:00). 지금은 앱스토어(한국)만, 구글 플레이는 후기능 (WBS 12.1).
 * 마지막 수집 뒤에 쓴 리뷰만 저장하고, 새 리뷰가 있으면 바로 AI 분류를 시작. 실패하면 대표 관리자에게 AUTO_COLLECT_FAILED 알림
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AppStoreCollectJob {

    private final FeedbackRepository feedbackRepository;
    private final AppStoreClient appStoreClient;
    private final FeedbackClassifyWorker feedbackClassifyWorker;
    private final NotificationRepository notificationRepository;
    private final JdbcClient jdbcClient;

    static final Duration LATE_REVIEW_OVERLAP = Duration.ofDays(2);

    @Scheduled(cron = "0 0 3 * * *", zone = "Asia/Seoul")
    public void collectAll() {
        feedbackRepository.autoCollectTargets().forEach(this::collect);
    }

    /**
     * @return 새로 저장한 리뷰 수 (실패하면 -1)
     */
    public int collect(Settings settings) {
        try {
            // 피드에 늦게 올라오는 리뷰도 놓치지 않게 마지막 수집보다 조금 앞부터 읽음 (이미 저장한 리뷰는 건너뜀)
            List<Review> reviews = appStoreClient.reviewsAfter(settings.appStoreId(),
                    settings.lastCollectedAt() == null ? null
                            : settings.lastCollectedAt().minus(LATE_REVIEW_OVERLAP).atZone(KstTime.ZONE).toOffsetDateTime());
            int saved = 0;
            for (Review review : reviews) {
                if (feedbackRepository.insert(settings.projectId(), "APP_STORE", review.externalId(), review.content(),
                        review.writtenAt().withOffsetSameInstant(ZoneOffset.UTC))) {
                    saved++;
                }
            }
            feedbackRepository.markCollected(settings.projectId());
            log.info("앱스토어 리뷰 수집: projectId={} saved={}", settings.projectId(), saved);
            if (saved > 0) {
                feedbackClassifyWorker.start(settings.projectId());
            }
            return saved;
        } catch (AppStoreClient.AppStoreException e) {
            log.warn("앱스토어 리뷰 수집 실패: projectId={} {}", settings.projectId(), e.getMessage());
            notifyFailed(settings.projectId());
            return -1;
        } catch (RuntimeException e) {
            // DB 오류 등으로 한 프로젝트가 실패해도 나머지 프로젝트는 계속 수집
            log.error("앱스토어 리뷰 수집 실패: projectId={}", settings.projectId(), e);
            notifyFailed(settings.projectId());
            return -1;
        }
    }

    private void notifyFailed(Long projectId) {
        jdbcClient.sql("""
                        SELECT tm.user_id, tm.team_id FROM team_members tm JOIN projects p ON p.team_id = tm.team_id
                        WHERE p.project_id = :projectId AND tm.is_owner AND tm.status = 'ACTIVE'
                        """)
                .param("projectId", projectId)
                .query((rs, rowNum) -> new long[]{rs.getLong("user_id"), rs.getLong("team_id")})
                .optional()
                .ifPresent(owner -> notificationRepository.save(owner[0], owner[1], "AUTO_COLLECT_FAILED",
                        Map.of("projectId", projectId, "source", "APP_STORE")));
    }
}
