package com.plint.domain.feedback.service;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import com.plint.domain.feedback.repository.FeedbackRepository.Unclassified;

/**
 * 피드백 분류: 여러 건을 한 번에 보내 스팸 여부 · 분류 · 주제를 받는 지시문 · 답 모양. 주제는 기존 주제를 먼저 씀
 */
final class FeedbackClassifyPrompt {

    // 개인정보: AI로 보내기 전에 이메일 · 전화번호를 가림
    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern PHONE = Pattern.compile(
            "(\\+82[-\\s]?|0)(1[016789]|2|[3-6][1-5])[-.\\s]?\\d{3,4}[-.\\s]?\\d{4}");

    private FeedbackClassifyPrompt() {
    }

    static final String SYSTEM = """
            너는 서비스 사용자가 남긴 피드백(공개 폼 · 앱 리뷰)을 분류하는 담당자다. 입력은 기존 주제 목록과 번호가 붙은 피드백 여러 개다.

            spam: 서비스와 상관없는 광고 · 홍보 · 의미 없는 글자 · 욕설만 있는 글이면 true. 짧거나 불친절해도 서비스 이야기면 스팸이 아니다.
            category (spam이면 NONE)
            - BUG: 기능이 안 되거나 오류 · 결제 문제 등 고장
            - INCONVENIENCE: 동작은 하지만 쓰기 불편하거나 느리거나 번거로움
            - SUGGESTION: 새 기능 · 개선 요청
            - POSITIVE: 칭찬 · 만족
            topic: 피드백이 다루는 주제를 짧은 명사구로 (예: "결제 오류", "가입이 번거로움", "알림 설정").
              기존 주제 중 같은 이야기가 있으면 그 이름을 글자 그대로 쓴다. 없을 때만 새 이름을 15자 안으로 만든다.
              비슷한 피드백끼리는 같은 이름을 쓴다. spam이면 빈 문자열.
            feedback: 입력의 피드백 번호. 모든 피드백에 대해 하나씩 답한다.
            """;

    static final Map<String, Object> SCHEMA = Map.of(
            "type", "object",
            "additionalProperties", false,
            "required", List.of("results"),
            "properties", Map.of(
                    "results", Map.of(
                            "type", "array",
                            "items", Map.of(
                                    "type", "object",
                                    "additionalProperties", false,
                                    "required", List.of("feedback", "spam", "category", "topic"),
                                    "properties", Map.of(
                                            "feedback", Map.of("type", "integer"),
                                            "spam", Map.of("type", "boolean"),
                                            "category", Map.of("type", "string", "enum",
                                                    List.of("BUG", "INCONVENIENCE", "SUGGESTION", "POSITIVE", "NONE")),
                                            "topic", Map.of("type", "string"))))));

    static String user(List<String> topics, List<Unclassified> feedbacks) {
        StringBuilder text = new StringBuilder("[기존 주제]\n");
        if (topics.isEmpty()) {
            text.append("(없음)\n");
        }
        topics.forEach(topic -> text.append("- ").append(topic).append('\n'));
        text.append("\n[피드백]\n");
        for (int i = 0; i < feedbacks.size(); i++) {
            text.append('[').append(i + 1).append("] ").append(mask(feedbacks.get(i).content()).replaceAll("\\s+", " "))
                    .append('\n');
        }
        return text.toString();
    }

    static String mask(String content) {
        return PHONE.matcher(EMAIL.matcher(content).replaceAll("[이메일]")).replaceAll("[전화번호]");
    }
}
