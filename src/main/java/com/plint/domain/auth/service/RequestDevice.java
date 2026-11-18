package com.plint.domain.auth.service;

import java.util.Locale;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 로그인한 기기 요약 (로그인 기기 목록에 보여 줌). 지금 요청의 User-Agent · IP로 만듦
 *
 * @param name 예: "Chrome · macOS" (알 수 없으면 "알 수 없는 기기")
 */
record RequestDevice(String name, String ip) {

    private static final String UNKNOWN = "알 수 없는 기기";

    static RequestDevice current() {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)) {
            return new RequestDevice(UNKNOWN, null);
        }
        HttpServletRequest request = attributes.getRequest();
        return new RequestDevice(describe(request.getHeader(HttpHeaders.USER_AGENT)), request.getRemoteAddr());
    }

    static String describe(String userAgent) {
        if (userAgent == null || userAgent.isBlank()) {
            return UNKNOWN;
        }
        String ua = userAgent.toLowerCase(Locale.ROOT);
        String browser = ua.contains("edg/") ? "Edge"
                : ua.contains("whale/") ? "Whale"
                : ua.contains("samsungbrowser/") ? "Samsung Internet"
                : ua.contains("chrome/") || ua.contains("crios/") ? "Chrome"
                : ua.contains("firefox/") || ua.contains("fxios/") ? "Firefox"
                : ua.contains("safari/") ? "Safari"
                : null;
        String os = ua.contains("iphone") || ua.contains("ipad") ? "iOS"
                : ua.contains("android") ? "Android"
                : ua.contains("mac os x") || ua.contains("macintosh") ? "macOS"
                : ua.contains("windows") ? "Windows"
                : ua.contains("linux") ? "Linux"
                : null;
        if (browser == null && os == null) {
            return UNKNOWN;
        }
        return browser == null ? os : os == null ? browser : browser + " · " + os;
    }
}
