package com.plint.domain.document.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.document.service.ExtractionChecks.Action;
import com.plint.domain.document.service.ExtractionChecks.Change;
import com.plint.global.error.BusinessException;

class ExtractionChecksTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    private static final String STORED = """
            {"type": "doc",
             "attrs": {"extractionChecks": [
               {"index": 1, "kind": "TABLE", "originalPage": 1, "status": "PENDING"},
               {"index": 2, "kind": "TWO_COLUMN", "originalPage": 2, "status": "PENDING"}]},
             "content": [{"type": "paragraph", "attrs": {"extractionCheck": 1},
                          "content": [{"type": "text", "text": "a | b | c"}]}]}
            """;

    @Test
    void 확인_전_항목_수를_센다() {
        assertThat(ExtractionChecks.pending(STORED, objectMapper)).isEqualTo(2);
        assertThat(ExtractionChecks.pending("{\"type\": \"doc\", \"content\": []}", objectMapper)).isZero();
    }

    @Test
    void 처리한_항목의_상태를_바꾸고_다시_고치기면_확인_전으로_돌린다() {
        String confirmed = ExtractionChecks.apply(STORED, null,
                List.of(new Change(1, Action.CONFIRM), new Change(2, Action.EDIT)), objectMapper);
        assertThat(statuses(confirmed)).containsExactly("CONFIRMED", "EDITED");
        assertThat(ExtractionChecks.pending(confirmed, objectMapper)).isZero();

        String reopened = ExtractionChecks.apply(confirmed, null, List.of(new Change(2, Action.REOPEN)), objectMapper);
        assertThat(statuses(reopened)).containsExactly("CONFIRMED", "PENDING");
    }

    @Test
    void 고친_원문을_보내도_확인_항목_목록은_저장된_것을_이어_쓴다() {
        JsonNode edited = objectMapper.readTree("""
                {"type": "doc", "attrs": {"extractionChecks": []},
                 "content": [{"type": "paragraph", "attrs": {"extractionCheck": 1},
                              "content": [{"type": "text", "text": "요금 | 기본 | 프로"}]}]}
                """);

        String content = ExtractionChecks.apply(STORED, edited, List.of(new Change(1, Action.EDIT)), objectMapper);

        JsonNode doc = objectMapper.readTree(content);
        assertThat(statuses(content)).containsExactly("EDITED", "PENDING");
        assertThat(doc.path("content").get(0).path("content").get(0).path("text").asString()).isEqualTo("요금 | 기본 | 프로");
        assertThat(doc.path("content").get(0).path("attrs").path("extractionCheck").asInt()).isEqualTo(1);
    }

    @Test
    void 없는_항목이나_잘못된_원문은_400() {
        assertThatThrownBy(() -> ExtractionChecks.apply(STORED, null, List.of(new Change(9, Action.CONFIRM)), objectMapper))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> ExtractionChecks.apply(STORED, null, List.of(new Change(null, Action.CONFIRM)), objectMapper))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> ExtractionChecks.apply(STORED, objectMapper.readTree("{\"type\": \"paragraph\"}"),
                List.of(), objectMapper))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void 처리_목록에_null이_있으면_400() {
        List<Change> changes = new java.util.ArrayList<>();
        changes.add(null);

        assertThatThrownBy(() -> ExtractionChecks.apply(STORED, null, changes, objectMapper))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void 글_안의_NUL_문자만_빼고_역슬래시_u0000_글자는_그대로_둔다() {
        JsonNode edited = objectMapper.createObjectNode()
                .put("type", "doc")
                .set("content", objectMapper.createArrayNode().add(objectMapper.createObjectNode()
                        .put("type", "paragraph")
                        .set("content", objectMapper.createArrayNode().add(objectMapper.createObjectNode()
                                .put("type", "text")
                                .put("text", "널\0문자, 글자로 쓴 \\u0000")))));

        String content = ExtractionChecks.apply(STORED, edited, List.of(), objectMapper);

        String text = objectMapper.readTree(content).path("content").get(0).path("content").get(0).path("text").asString();
        assertThat(text).isEqualTo("널문자, 글자로 쓴 \\u0000");
    }

    private List<String> statuses(String content) {
        return objectMapper.readTree(content).path("attrs").path("extractionChecks").valueStream()
                .map(check -> check.path("status").asString())
                .toList();
    }
}
