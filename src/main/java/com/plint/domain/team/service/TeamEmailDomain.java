package com.plint.domain.team.service;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;

/**
 * 팀 도메인 규칙. 팀 합류는 이메일 @ 뒤 도메인으로 확인 (이메일 가입 · Google 가입 모두 같음)
 */
public final class TeamEmailDomain {

    /**
     * 누구나 만들 수 있는 공용 메일 도메인. 팀 도메인으로 등록할 수 없음 (목록은 여기 한 곳에서만 관리)
     */
    public static final Set<String> PUBLIC_DOMAINS = Set.of(
            "gmail.com", "googlemail.com", "naver.com", "daum.net", "hanmail.net", "kakao.com",
            "nate.com", "outlook.com", "hotmail.com", "live.com", "msn.com", "icloud.com", "me.com",
            "yahoo.com", "yahoo.co.kr", "proton.me", "protonmail.com");

    private static final int MAX_LENGTH = 253;
    private static final Pattern FORMAT = Pattern.compile(
            "^(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}$");

    private TeamEmailDomain() {
    }

    /**
     * 팀 만들기 · 설정에서 받은 값. 비우면 null(도메인 없음), 앞의 @는 떼고 소문자로 맞춤
     */
    public static String normalize(String input) {
        if (input == null || input.isBlank()) {
            return null;
        }
        String domain = input.trim().toLowerCase(Locale.ROOT);
        if (domain.startsWith("@")) {
            domain = domain.substring(1);
        }
        if (domain.length() > MAX_LENGTH || !FORMAT.matcher(domain).matches()) {
            throw new BusinessException(ErrorCode.COMMON_400_VALIDATION, "팀 도메인은 company.com 형식으로 써 주세요.");
        }
        if (PUBLIC_DOMAINS.contains(domain)) {
            throw new BusinessException(ErrorCode.TEAM_400_PUBLIC_EMAIL_DOMAIN);
        }
        return domain;
    }

    /**
     * 이메일의 @ 뒤 (소문자)
     */
    public static String of(String email) {
        int at = email.lastIndexOf('@');
        return email.substring(at + 1).toLowerCase(Locale.ROOT);
    }

    public static boolean matches(String email, String teamDomain) {
        return email != null && teamDomain != null && of(email).equals(teamDomain);
    }
}
