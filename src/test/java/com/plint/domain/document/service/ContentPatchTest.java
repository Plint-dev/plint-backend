package com.plint.domain.document.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.document.service.ContentPatch.Replacement;
import com.plint.domain.document.service.ContentPatch.Result;

class ContentPatchTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void 한_문단_안의_문장을_바꾸고_뒤_위치를_민다() {
        String content = doc("1. 회원", "가입은 30초 안에 끝난다. SMS 인증을 필수로 한다.", "2. 결제", "카드로만 결제한다.");
        String plain = plain(content);
        int start = plain.indexOf("SMS");
        int end = plain.indexOf("한다.", start) + 3;
        int after = plain.indexOf("카드로만");

        Result result = ContentPatch.apply(content,
                List.of(new Replacement(1L, start, end, "인증은 결제할 때만 요구한다.")), objectMapper);

        String newPlain = plain(result.content());
        assertThat(newPlain).isEqualTo("1. 회원\n가입은 30초 안에 끝난다. 인증은 결제할 때만 요구한다.\n2. 결제\n카드로만 결제한다.");
        int[] range = result.ranges().get(1L);
        assertThat(newPlain.substring(range[0], range[1])).isEqualTo("인증은 결제할 때만 요구한다.");
        // 앞 위치는 그대로, 뒤 위치는 길이 차이만큼
        assertThat(result.mapStart(0)).isZero();
        assertThat(newPlain.substring(result.mapStart(after), result.mapEnd(after + "카드로만 결제한다.".length())))
                .isEqualTo("카드로만 결제한다.");
    }

    @Test
    void 여러_줄에_걸친_문장은_첫_문단으로_합치고_문단_attrs는_살린다() {
        String content = """
                {"type": "doc", "content": [
                  {"type": "paragraph", "attrs": {"extractionCheck": 1}, "content": [
                    {"type": "text", "text": "주문은 픽업 2시간 전까지 "}, {"type": "text", "marks": [{"type": "bold"}], "text": "취소할"}]},
                  {"type": "paragraph", "content": [{"type": "text", "text": "수 있다. 환불은 3일 안에 된다."}]}
                ]}
                """;
        String plain = plain(content);
        int end = plain.indexOf("있다.") + 3;

        Result result = ContentPatch.apply(content, List.of(new Replacement(1L, 0, end, "주문은 픽업 1시간 전까지 취소할 수 있다.")),
                objectMapper);

        JsonNode nodes = objectMapper.readTree(result.content()).path("content");
        assertThat(nodes).hasSize(1);
        assertThat(nodes.get(0).path("attrs").path("extractionCheck").asInt()).isEqualTo(1);
        assertThat(plain(result.content())).isEqualTo("주문은 픽업 1시간 전까지 취소할 수 있다. 환불은 3일 안에 된다.");
    }

    @Test
    void 구간_중간의_제목은_지우지_않고_그_앞까지만_바꾼다() {
        String content = doc("가입은 30초 안에 끝난다.", "2. 결제", "카드로만 결제한다.");
        String plain = plain(content);

        Result result = ContentPatch.apply(content,
                List.of(new Replacement(1L, 0, plain.length(), "가입은 1분 안에 끝난다.")), objectMapper);

        assertThat(plain(result.content())).isEqualTo("가입은 1분 안에 끝난다.\n2. 결제\n카드로만 결제한다.");
    }

    @Test
    void 겹치는_구간은_하나로_합치고_같은_블록의_떨어진_구간은_사이_글을_둔다() {
        String content = doc("가입은 30초 안에 끝난다. SMS 인증을 필수로 한다. 탈퇴는 즉시 된다.", "카드로만 결제한다.");
        String plain = plain(content);
        int sms = plain.indexOf("SMS");
        int quit = plain.indexOf("탈퇴");

        Result overlap = ContentPatch.apply(content, List.of(
                new Replacement(2L, sms, quit - 1, "인증은 결제 때만."),
                new Replacement(1L, 0, quit - 1, "가입은 1분 안에.")), objectMapper);
        assertThat(plain(overlap.content())).startsWith("가입은 1분 안에. 인증은 결제 때만. 탈퇴는 즉시 된다.");
        assertThat(overlap.ranges().get(1L)).isEqualTo(overlap.ranges().get(2L));

        Result apart = ContentPatch.apply(content, List.of(
                new Replacement(1L, 0, sms - 1, "가입은 1분 안에 끝난다."),
                new Replacement(2L, quit, plain.indexOf("\n"), "탈퇴는 7일 뒤 된다.")), objectMapper);
        assertThat(plain(apart.content()))
                .isEqualTo("가입은 1분 안에 끝난다. SMS 인증을 필수로 한다. 탈퇴는 7일 뒤 된다.\n카드로만 결제한다.");
    }

    @Test
    void 여러_구간을_바꾸면_각각의_새_위치를_돌려준다() {
        String content = doc("가입은 30초 안에 끝난다.", "카드로만 결제한다.", "환불은 3일 안에 된다.");
        String plain = plain(content);
        int card = plain.indexOf("카드");
        int refund = plain.indexOf("환불");

        Result result = ContentPatch.apply(content, List.of(
                new Replacement(3L, refund, plain.length(), "환불은 즉시 된다."),
                new Replacement(1L, 0, card - 1, "가입은 1분.")), objectMapper);

        String newPlain = plain(result.content());
        Map<Long, int[]> ranges = result.ranges();
        assertThat(newPlain.substring(ranges.get(1L)[0], ranges.get(1L)[1])).isEqualTo("가입은 1분.");
        assertThat(newPlain.substring(ranges.get(3L)[0], ranges.get(3L)[1])).isEqualTo("환불은 즉시 된다.");
        assertThat(newPlain.substring(result.mapStart(card), result.mapEnd(card + "카드로만 결제한다.".length())))
                .isEqualTo("카드로만 결제한다.");
    }

    @Test
    void 원문_밖이나_제목_위치는_찾을_수_없다() {
        String content = doc("1. 회원", "가입은 30초 안에 끝난다.");

        assertThatThrownBy(() -> ContentPatch.apply(content, List.of(new Replacement(1L, 0, 3, "바꾼 문장")), objectMapper))
                .isInstanceOf(ContentPatch.PatchException.class);
        assertThatThrownBy(() -> ContentPatch.apply(content, List.of(new Replacement(1L, 500, 510, "바꾼 문장")), objectMapper))
                .isInstanceOf(ContentPatch.PatchException.class);
    }

    private String doc(String... lines) {
        return EditorContent.fromText(String.join("\n", lines), objectMapper).json();
    }

    private String plain(String content) {
        return DocumentSegmenter.segment(content, "반찬앱", objectMapper).plainText();
    }
}
