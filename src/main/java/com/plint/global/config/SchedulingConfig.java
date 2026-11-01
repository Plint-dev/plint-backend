package com.plint.global.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 정해진 시각에 도는 작업 (초대 만료 등)
 */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
