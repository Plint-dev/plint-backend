package com.plint;

import java.util.TimeZone;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import com.plint.global.util.KstTime;

@SpringBootApplication
public class PlintApplication {

    public static void main(String[] args) {
        // 서버 시간대(도커는 보통 UTC)와 상관없이 LocalDateTime.now() · 생성 시각을 한국 시간으로 맞춤
        TimeZone.setDefault(TimeZone.getTimeZone(KstTime.ZONE));
        SpringApplication.run(PlintApplication.class, args);
    }
}
