package com.plint.domain.issue.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.issue.service.IssueOptionGenerator.Generated;
import com.plint.domain.issue.service.IssueOptionsPrompt.Input;
import com.plint.infra.ai.ClaudeClient;

/**
 * 실제 Claude로 참고 선택지 확인 (돈이 나감, ./gradlew aiCostTest --tests '*IssueOptionLiveTest')
 */
@Tag("ai-cost")
class IssueOptionLiveTest {

    @Test
    void 실제_AI로_충돌_이슈의_참고_선택지를_만든다() throws IOException {
        Generated generated = generator().generate(new Input("I-05", "가입 30초 이내 ↔ 2단계 인증 필수", "POLICY",
                "CONTRADICTION", "가입을 30초 안에 끝내는 것과 가입 때 SMS 2단계 인증 필수가 함께 성립하기 어려워요.", null,
                List.of("R-03 회원가입은 30초 이내에 완료할 수 있어야 한다.", "R-07 가입 시 SMS 2단계 인증을 필수로 한다."),
                null, null,
                List.of("I-02 가입 단계 줄이기 (승인): 1차 오픈 목표는 가입 이탈을 줄이는 것이라서")));

        print(generated);
        check(generated);
    }

    @Test
    void 실제_AI로_문장을_골라_올린_제안_이슈의_참고_선택지를_만든다() throws IOException {
        Generated generated = generator().generate(new Input("I-09", "픽업 취소 기한을 늘리자는 제안", "PLANNING", null,
                null, "점심 픽업 고객이 오전에 일정이 바뀌는 경우가 많아서 2시간 전은 너무 빠듯해요.",
                List.of("R-12 결제한 주문은 픽업 2시간 전까지 앱에서 무료로 취소할 수 있다."),
                "결제한 주문은 픽업 2시간 전까지 앱에서 무료로 취소할 수 있다.",
                "결제한 주문은 픽업 30분 전까지 앱에서 무료로 취소할 수 있다.", List.of()));

        print(generated);
        check(generated);
    }

    private static void check(Generated generated) {
        assertThat(generated.options()).hasSizeBetween(2, 3)
                .allSatisfy(option -> {
                    assertThat(option.pros()).isNotEmpty();
                    assertThat(option.cons()).isNotEmpty();
                });
        assertThat(generated.perspectives()).isNotEmpty();
    }

    private static void print(Generated generated) {
        generated.perspectives().forEach(p -> System.out.printf("[%s] %s / 위험: %s%n", p.view(), p.position(), p.risk()));
        char order = 'A';
        for (IssueOptionGenerator.Option option : generated.options()) {
            System.out.printf("%c. %s%n   + %s%n   - %s%n", order++, option.title(), option.pros(), option.cons());
        }
    }

    private static IssueOptionGenerator generator() throws IOException {
        return new IssueOptionGenerator(new ClaudeClient(env("ANTHROPIC_API_KEY"), "claude-haiku-5-5"), new ObjectMapper());
    }

    private static String env(String key) throws IOException {
        for (String line : Files.readAllLines(Path.of(".env"))) {
            if (line.startsWith(key + "=")) {
                return line.substring(key.length() + 1).trim();
            }
        }
        throw new IllegalStateException(key + " 없음");
    }
}
