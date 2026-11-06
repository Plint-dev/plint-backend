package com.plint.domain.feedback.service;

import java.time.Duration;
import java.time.OffsetDateTime;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.feedback.repository.FeedbackRepository;
import com.plint.domain.feedback.repository.FeedbackRepository.Settings;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;

/**
 * 공개 폼으로 피드백 받기 (FDB-05, 로그인 없이). IP당 분당 5회. 분류 · 스팸 판단은 1시간마다 도는 AI 분류에서
 */
@Service
@RequiredArgsConstructor
public class FeedbackFormService {

    static final int LIMIT_PER_MINUTE = 5;
    private static final int MIN_LENGTH = 5;
    private static final int MAX_LENGTH = 2000;
    private static final String RATE_KEY = "feedback:form:";

    private final FeedbackRepository feedbackRepository;
    private final StringRedisTemplate redisTemplate;

    @Transactional
    public void submit(String slug, String content, String ip) {
        Long count = redisTemplate.opsForValue().increment(RATE_KEY + ip);
        if (count != null && count == 1) {
            redisTemplate.expire(RATE_KEY + ip, Duration.ofMinutes(1));
        }
        if (count != null && count > LIMIT_PER_MINUTE) {
            throw new BusinessException(ErrorCode.FEEDBACK_429_TOO_MANY_REQUESTS);
        }
        Settings settings = feedbackRepository.findBySlug(slug)
                .orElseThrow(() -> new BusinessException(ErrorCode.FEEDBACK_404_FORM_NOT_FOUND));
        if (!settings.formReceiving()) {
            throw new BusinessException(ErrorCode.FEEDBACK_403_FORM_CLOSED);
        }
        String text = content == null ? "" : content.replace("\0", "").strip();
        if (text.length() < MIN_LENGTH || text.length() > MAX_LENGTH) {
            throw new BusinessException(ErrorCode.COMMON_400_VALIDATION,
                    "피드백은 %d ~ %d자로 입력해 주세요.".formatted(MIN_LENGTH, MAX_LENGTH));
        }
        feedbackRepository.insert(settings.projectId(), "FORM", null, text, OffsetDateTime.now());
    }
}
