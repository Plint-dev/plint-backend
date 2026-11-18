package com.plint.global.security;

import java.util.Locale;

/**
 * Plint 운영자. 관리자 공지를 올리고 고치고 지울 수 있는 사람은 이 계정 하나뿐
 */
public final class PlintOperator {

    public static final String EMAIL = "plint.service@gmail.com";

    private PlintOperator() {
    }

    /**
     * 대소문자 무시, 앞뒤 공백 무시
     */
    public static boolean is(String email) {
        return email != null && EMAIL.equals(email.strip().toLowerCase(Locale.ROOT));
    }
}
