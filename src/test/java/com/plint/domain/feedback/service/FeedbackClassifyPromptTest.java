package com.plint.domain.feedback.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.plint.domain.feedback.repository.FeedbackRepository.Unclassified;

class FeedbackClassifyPromptTest {

    @Test
    void AI로_보내기_전에_이메일과_전화번호를_가린다() {
        String user = FeedbackClassifyPrompt.user(List.of("결제 오류"), List.of(new Unclassified(1L,
                "환불 연락 주세요 doyun.lim@example.com 010-1234-5678 / +82 10 9876 5432 / 02-123-4567\n주문 번호 20261106")));

        assertThat(user).contains("[이메일]", "[전화번호]", "주문 번호 20261106", "- 결제 오류")
                .doesNotContain("doyun.lim@example.com", "010-1234-5678", "9876 5432", "02-123-4567");
    }
}
