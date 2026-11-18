package com.plint.global.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PlintOperatorTest {

    @Test
    void 운영자_이메일은_대소문자_공백_무시하고_하나만() {
        assertThat(PlintOperator.is("plint.team@gmail.com")).isTrue();
        assertThat(PlintOperator.is("Plint.Team@GMAIL.com")).isTrue();
        assertThat(PlintOperator.is(" plint.team@gmail.com ")).isTrue();
        assertThat(PlintOperator.is("other@gmail.com")).isFalse();
        assertThat(PlintOperator.is("plint.team@gmail.com.evil")).isFalse();
        assertThat(PlintOperator.is(null)).isFalse();
    }
}
