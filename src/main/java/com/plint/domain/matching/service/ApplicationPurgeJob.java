package com.plint.domain.matching.service;

import java.time.LocalDate;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.matching.repository.ApplicationRepository;
import com.plint.global.util.KstTime;

/**
 * 삭제 예정일(불합격 확정 또는 공고 마감 중 늦은 날 + 30일)이 지난 지원서를 매일 새벽 삭제 (메모 · 면접 시간 포함)
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ApplicationPurgeJob {

    private final ApplicationRepository applicationRepository;

    @Scheduled(cron = "0 30 3 * * *", zone = "Asia/Seoul")
    @Transactional
    public void purge() {
        int deleted = applicationRepository.purge(LocalDate.now(KstTime.ZONE));
        if (deleted > 0) {
            log.info("보관 기간이 지난 지원서 {}건 삭제", deleted);
        }
    }
}
