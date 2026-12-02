package com.plint.global.config;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.header.writers.DelegatingRequestMatcherHeaderWriter;
import org.springframework.security.web.header.writers.StaticHeadersWriter;
import org.springframework.security.web.header.writers.frameoptions.XFrameOptionsHeaderWriter;
import org.springframework.security.web.util.matcher.NegatedRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

import com.plint.global.security.SecurityErrorHandler;
import com.plint.global.security.jwt.JwtAuthenticationFilter;
import com.plint.global.security.jwt.JwtTokenProvider;

@Configuration
@RequiredArgsConstructor
public class SecurityConfig {

    // /api/v1/auth/** 중에서도 로그인한 회원만 부르는 경로
    private static final String[] AUTH_REQUIRED_URLS = {
            "/api/v1/auth/logout",
            "/api/v1/auth/sessions", // 로그인한 기기 목록 · 다른 기기 모두 로그아웃 (AUTH-17 · 18)
            "/api/v1/auth/sessions/**", // 기기 하나 로그아웃 (AUTH-18)
            "/api/v1/auth/password" // 비밀번호 변경 (AUTH-22). 재설정(/password/reset/**)은 로그인 없이
    };

    private static final String[] PUBLIC_URLS = {
            "/api/v1/auth/**",
            "/api/v1/public/**", // 공개 피드백 폼 (로그인 없이, IP당 분당 5회)
            "/api/v1/webhooks/github", // GitHub 웹훅 (토큰 대신 X-Hub-Signature-256 서명으로 확인)
            "/swagger-ui.html",
            "/swagger-ui/**",
            "/v3/api-docs/**",
            "/error"
    };

    // 로그인 전에 보는 초대 링크 정보 (수락은 로그인 필요),
    // 서명한 임시 파일 링크 (서명 · 만료는 LocalFileController가 확인),
    // GitHub이 부르는 프로필 연결 콜백 (회원은 state로 확인)
    private static final String[] PUBLIC_GET_URLS = {"/api/v1/invites/*", "/api/v1/files",
            "/api/v1/me/profile/github/callback"};

    // 서명한 임시 파일 링크: 프론트 화면 안(iframe)에 원본 PDF를 띄울 수 있게 프론트 주소만 허용
    private static final String FILES_URL = "/api/v1/files";

    private final SecurityErrorHandler securityErrorHandler;
    private final JwtTokenProvider jwtTokenProvider;

    @Value("${frontend.url}")
    private String frontendUrl;

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        // JWT 사용 → 세션 · CSRF · 기본 로그인 화면 끔
        http
                .csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .headers(headers -> headers
                        .frameOptions(frame -> frame.disable())
                        .addHeaderWriter(new DelegatingRequestMatcherHeaderWriter(new NegatedRequestMatcher(files()),
                                new XFrameOptionsHeaderWriter(XFrameOptionsHeaderWriter.XFrameOptionsMode.DENY)))
                        .addHeaderWriter(new DelegatingRequestMatcherHeaderWriter(files(),
                                new StaticHeadersWriter("Content-Security-Policy",
                                        "frame-ancestors 'self' " + frontendUrl))))
                .addFilterBefore(new JwtAuthenticationFilter(jwtTokenProvider),
                        UsernamePasswordAuthenticationFilter.class)
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(AUTH_REQUIRED_URLS).authenticated()
                        .requestMatchers(PUBLIC_URLS).permitAll()
                        .requestMatchers(HttpMethod.GET, PUBLIC_GET_URLS).permitAll()
                        .anyRequest().authenticated()
                )
                .exceptionHandling(exception -> exception
                        .authenticationEntryPoint(securityErrorHandler)
                        .accessDeniedHandler(securityErrorHandler)
                );
        return http.build();
    }

    private static RequestMatcher files() {
        return request -> FILES_URL.equals(request.getRequestURI());
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
