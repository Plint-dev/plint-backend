package com.plint.global.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;

// 메인 클래스가 아닌 별도 설정에 두어야 @WebMvcTest에서 JPA 오류가 나지 않음
@Configuration
@EnableJpaAuditing
public class JpaConfig {
}
