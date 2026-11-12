package com.plint.domain.team.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;

class TeamEmailDomainTest {

    @Test
    void 앞의_골뱅이를_떼고_소문자로_맞춘다() {
        assertThat(TeamEmailDomain.normalize(" @Company.CO.KR ")).isEqualTo("company.co.kr");
        assertThat(TeamEmailDomain.normalize("  ")).isNull();
        assertThat(TeamEmailDomain.normalize(null)).isNull();
    }

    @Test
    void 공용_메일_도메인과_잘못된_형식은_막는다() {
        for (String domain : new String[]{"gmail.com", "NAVER.COM", "@daum.net", "kakao.com", "hanmail.net",
                "outlook.com", "hotmail.com", "icloud.com", "yahoo.com"}) {
            assertThatThrownBy(() -> TeamEmailDomain.normalize(domain))
                    .extracting(e -> ((BusinessException) e).getErrorCode())
                    .isEqualTo(ErrorCode.TEAM_400_PUBLIC_EMAIL_DOMAIN);
        }
        for (String domain : new String[]{"company", "a b.com", "jiwoo@company.com", "-bad.com", "company.c"}) {
            assertThatThrownBy(() -> TeamEmailDomain.normalize(domain))
                    .extracting(e -> ((BusinessException) e).getErrorCode())
                    .isEqualTo(ErrorCode.COMMON_400_VALIDATION);
        }
    }

    @Test
    void 메일의_골뱅이_뒤가_팀_도메인과_같아야_맞다() {
        assertThat(TeamEmailDomain.matches("Jiwoo@Company.com", "company.com")).isTrue();
        assertThat(TeamEmailDomain.matches("jiwoo@dev.company.com", "company.com")).isFalse();
        assertThat(TeamEmailDomain.matches("jiwoo@gmail.com", "company.com")).isFalse();
        assertThat(TeamEmailDomain.matches("jiwoo@company.com", null)).isFalse();
    }
}
