package com.plint.domain.requirement.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.document.repository.DocumentChunkRepository.StoredSentence;
import com.plint.domain.requirement.repository.ConflictCandidateRepository.Judgment;
import com.plint.domain.requirement.repository.ConflictCandidateRepository.Pair;
import com.plint.domain.requirement.repository.ConflictCandidateRepository.Side;
import com.plint.infra.ai.AiCallException;
import com.plint.infra.ai.ClaudeClient;

class ConflictJudgeTest {

    private final ClaudeClient claudeClient = mock(ClaudeClient.class);
    private final ConflictJudge judge = new ConflictJudge(claudeClient, new ObjectMapper(), 10, 2);

    @Test
    void 쌍_번호로_답을_맞추고_근거는_입력에_있는_문장_번호만_남긴다() {
        List<Pair> pairs = List.of(pair(1, 11, 12), pair(2, 21, 22));
        answer("""
                {"judgments": [
                  {"pair": 2, "type": "NONE", "severity": "NONE", "reason": "", "sentences": []},
                  {"pair": 1, "type": "NUMERIC", "severity": "HIGH", "reason": "취소 기한이 2시간과 24시간으로 다르다.", "sentences": [11, 99, 12]}
                ]}
                """);

        List<Judgment> judgments = judge.judge(pairs);

        assertThat(judgments).containsExactlyInAnyOrder(
                new Judgment(1L, "NUMERIC", "HIGH", "요구사항 11 ↔ 요구사항 12", "취소 기한이 2시간과 24시간으로 다르다.",
                        List.of(11, 12)),
                new Judgment(2L, "NONE", null, null, null, List.of()));
    }

    @Test
    void 원문_문장과_우선순위를_번호와_함께_보낸다() {
        answer("{\"judgments\": []}");

        judge.judge(List.of(pair(1, 11, 12)));

        ArgumentCaptor<String> user = ArgumentCaptor.forClass(String.class);
        verify(claudeClient, times(2)).askJson(anyString(), user.capture(), anyMap(), anyLong());
        assertThat(user.getAllValues().getFirst())
                .contains("[쌍 1]", "A (섹션: 2. 주문, 우선순위: MUST): 요구사항 11", "  [11] 원문 11", "[12] 원문 12");
    }

    @Test
    void 근거_번호가_엉뚱하면_양쪽_원문_전체를_근거로_하고_심각도가_없으면_LOW() {
        answer("""
                {"judgments": [{"pair": 1, "type": "CONTRADICTION", "severity": "NONE", "reason": "부딪힌다.", "sentences": [99]}]}
                """);

        assertThat(judge.judge(List.of(pair(1, 11, 12))))
                .containsExactly(new Judgment(1L, "CONTRADICTION", "LOW", "요구사항 11 ↔ 요구사항 12", "부딪힌다.", List.of(11, 12)));
    }

    @Test
    void AI가_만든_제목을_쓰고_너무_길면_자른다() {
        answer("{\"judgments\": [{\"pair\": 1, \"type\": \"NUMERIC\", \"severity\": \"HIGH\", "
                + "\"title\": \"2시간 전 취소 ↔ 24시간 전까지만\", \"reason\": \"다르다.\", \"sentences\": [11]},"
                + "{\"pair\": 2, \"type\": \"NUMERIC\", \"severity\": \"HIGH\", "
                + "\"title\": \"" + "가".repeat(250) + "\", \"reason\": \"다르다.\", \"sentences\": [21]}]}");

        List<Judgment> judgments = judge.judge(List.of(pair(1, 11, 12), pair(2, 21, 22)));

        assertThat(judgments).filteredOn(j -> j.candidateId() == 1L).singleElement()
                .extracting(Judgment::title).isEqualTo("2시간 전 취소 ↔ 24시간 전까지만");
        assertThat(judgments).filteredOn(j -> j.candidateId() == 2L).singleElement()
                .satisfies(j -> assertThat(j.title()).hasSize(200).endsWith("…"));
    }

    @Test
    void 쌍을_묶음으로_나눠_보낸다() {
        List<Pair> pairs = new ArrayList<>();
        for (int i = 1; i <= 25; i++) {
            pairs.add(pair(i, i * 10, i * 10 + 1));
        }
        when(claudeClient.askJson(anyString(), anyString(), anyMap(), anyLong())).thenAnswer(invocation -> {
            String user = invocation.getArgument(1);
            int count = user.split("\\[쌍 ").length - 1;
            List<String> items = new ArrayList<>();
            for (int n = 1; n <= count; n++) {
                items.add(none(n));
            }
            return "{\"judgments\": [" + String.join(",", items) + "]}";
        });

        assertThat(judge.judge(pairs)).hasSize(25);
        verify(claudeClient, times(3)).askJson(anyString(), anyString(), anyMap(), anyLong());
    }

    @Test
    void 답에서_빠진_쌍만_한_번_더_물어본다() {
        // 처음엔 1번 쌍만 답하고, 다시 물을 때는 빠진 쌍 하나만 보내므로 그 쌍이 1번
        answer("{\"judgments\": [" + none(1) + "]}");

        List<Judgment> judgments = judge.judge(List.of(pair(1, 11, 12), pair(2, 21, 22)));

        assertThat(judgments).extracting(Judgment::candidateId).containsExactlyInAnyOrder(1L, 2L);
        ArgumentCaptor<String> user = ArgumentCaptor.forClass(String.class);
        verify(claudeClient, times(2)).askJson(anyString(), user.capture(), anyMap(), anyLong());
        assertThat(user.getAllValues().get(1)).contains("요구사항 21").doesNotContain("요구사항 11");
    }

    @Test
    void 다시_물어도_빠지면_판정하지_않은_채로_둔다() {
        // 없는 번호로만 답함
        answer("{\"judgments\": [" + none(7) + "]}");

        assertThat(judge.judge(List.of(pair(1, 11, 12)))).isEmpty();
        verify(claudeClient, times(2)).askJson(anyString(), anyString(), anyMap(), anyLong());
    }

    @Test
    void 같은_쌍에_두_번_답하면_처음_답만_쓴다() {
        answer("""
                {"judgments": [
                  {"pair": 1, "type": "AMBIGUOUS", "severity": "MEDIUM", "reason": "범위가 불분명하다.", "sentences": [11]},
                  {"pair": 1, "type": "NONE", "severity": "NONE", "reason": "", "sentences": []}
                ]}
                """);

        assertThat(judge.judge(List.of(pair(1, 11, 12))))
                .containsExactly(new Judgment(1L, "AMBIGUOUS", "MEDIUM", "요구사항 11 ↔ 요구사항 12", "범위가 불분명하다.", List.of(11)));
    }

    @Test
    void 답을_JSON으로_못_읽으면_빠진_것으로_보고_다시_물어본다() {
        when(claudeClient.askJson(anyString(), anyString(), anyMap(), anyLong()))
                .thenReturn("not json")
                .thenReturn("{\"judgments\": [" + none(1) + "]}");

        assertThat(judge.judge(List.of(pair(1, 11, 12)))).hasSize(1);
    }

    @Test
    void 호출이_실패하면_전체_실패() {
        when(claudeClient.askJson(anyString(), anyString(), anyMap(), anyLong()))
                .thenThrow(new AiCallException("AI 답이 끝까지 오지 않음"));

        assertThatThrownBy(() -> judge.judge(List.of(pair(1, 11, 12)))).isInstanceOf(AiCallException.class);
    }

    @Test
    void 쌍이_없으면_부르지_않는다() {
        assertThat(judge.judge(List.of())).isEmpty();
        verify(claudeClient, never()).askJson(anyString(), anyString(), anyMap(), anyLong());
    }

    private void answer(String json) {
        when(claudeClient.askJson(anyString(), anyString(), anyMap(), anyLong())).thenReturn(json);
    }

    private static String none(int pair) {
        return "{\"pair\": " + pair + ", \"type\": \"NONE\", \"severity\": \"NONE\", \"title\": \"\", \"reason\": \"\", "
                + "\"sentences\": []}";
    }

    // 후보 id, A 문장 번호, B 문장 번호
    private static Pair pair(long id, int a, int b) {
        return new Pair(id, side(a), side(b));
    }

    private static Side side(int seq) {
        return new Side((long) seq, "요구사항 " + seq, "2. 주문", "MUST",
                List.of(new StoredSentence(seq, "원문 " + seq, 0, 10)));
    }
}
