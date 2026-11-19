package com.plint.domain.document.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import com.plint.domain.document.service.DocumentSegmenter.Chunk;
import com.plint.domain.document.service.DocumentSegmenter.Segmented;
import com.plint.domain.document.service.DocumentSegmenter.Sentence;

class DocumentSegmenterTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void 번호_제목을_섹션_경로로_만든다() {
        Segmented result = segment("""
                1. 개요
                반찬 픽업 예약 앱이다.
                2. 주문
                2.1 결제
                카드로만 결제할 수 있다.
                2.2 취소
                픽업 2시간 전까지 취소할 수 있다.
                """);

        // 2.1 · 2.2는 같은 최상위 섹션(2. 주문)이라 짧으면 한 조각으로 이어 붙임
        assertThat(result.chunks()).extracting(Chunk::sectionPath)
                .containsExactly("반찬앱 > 1. 개요", "반찬앱 > 2. 주문");
        assertThat(sentences(result)).containsExactly(
                "반찬 픽업 예약 앱이다.", "카드로만 결제할 수 있다.", "픽업 2시간 전까지 취소할 수 있다.");
    }

    @Test
    void 섹션_하나만_있으면_전체_경로를_쓴다() {
        Segmented result = segment("""
                2. 주문
                2.1 결제
                카드로만 결제할 수 있다.
                """);

        // "2. 주문"(제목만) + "2.1 결제" → 같은 최상위라 합쳐져 최상위 경로
        assertThat(result.chunks()).hasSize(1);
        assertThat(result.chunks().getFirst().sectionPath()).isEqualTo("반찬앱 > 2. 주문");
    }

    @Test
    void 문장으로_끝나는_번호_줄은_제목이_아니다() {
        assertThat(DocumentSegmenter.headingLevel("1. 개요")).isEqualTo(1);
        assertThat(DocumentSegmenter.headingLevel("2.3.1 알림 설정")).isEqualTo(3);
        assertThat(DocumentSegmenter.headingLevel("## 서비스 목표")).isEqualTo(2);
        assertThat(DocumentSegmenter.headingLevel("제2장 회원")).isEqualTo(1);
        assertThat(DocumentSegmenter.headingLevel("1. 결제는 카드만 가능하다.")).isZero();
        assertThat(DocumentSegmenter.headingLevel("1. 결제는 카드만 가능함")).isZero();
        assertThat(DocumentSegmenter.headingLevel("결제 후 2시간 안에 취소할 수 있다")).isZero();
    }

    @Test
    void 여러_줄에_걸친_문장은_하나로_잇고_목록은_항목마다_나눈다() {
        Segmented result = segment("""
                1. 정책
                예약은 이용 24시간 전까지
                취소할 수 있으며 이후에는 취소 버튼을 숨긴다. 환불은 3일 안에 한다.
                - 게스트는 조회만 한다
                - 관리자는 모두 볼 수 있다
                """);

        assertThat(sentences(result)).containsExactly(
                "예약은 이용 24시간 전까지 취소할 수 있으며 이후에는 취소 버튼을 숨긴다.",
                "환불은 3일 안에 한다.",
                "- 게스트는 조회만 한다",
                "- 관리자는 모두 볼 수 있다");
    }

    @Test
    void 문장_위치는_원문_글과_맞는다() {
        Segmented result = segment("""
                # 개요
                결제는 1.5초 안에 끝나야 한다. 실패하면 다시 시도한다.
                """);

        for (Chunk chunk : result.chunks()) {
            assertThat(result.plainText().substring(chunk.start(), chunk.end())).isEqualTo(chunk.text());
            for (Sentence sentence : chunk.sentences()) {
                assertThat(result.plainText().substring(sentence.start(), sentence.end()).replace('\n', ' '))
                        .isEqualTo(sentence.text());
            }
        }
        // 소수점은 문장 끝이 아님, 마크다운 # 은 경로에서 뺌
        assertThat(sentences(result)).containsExactly("결제는 1.5초 안에 끝나야 한다.", "실패하면 다시 시도한다.");
        assertThat(result.chunks().getFirst().sectionPath()).isEqualTo("반찬앱 > 개요");
    }

    @Test
    void 긴_섹션은_한도_안에서_문단_경계로_나눈다() {
        StringBuilder text = new StringBuilder("1. 정책\n");
        for (int i = 0; i < 200; i++) {
            text.append("정책 문장 ").append(i).append("번은 아주 길게 쓴 규칙이라 줄이 길어진다.\n");
        }

        Segmented result = segment(text.toString());

        assertThat(result.chunks()).hasSizeGreaterThan(1);
        assertThat(result.chunks()).allSatisfy(chunk -> {
            assertThat(chunk.sectionPath()).isEqualTo("반찬앱 > 1. 정책");
            assertThat(chunk.text().length()).isLessThanOrEqualTo(DocumentSegmenter.CHUNK_LIMIT);
        });
        assertThat(sentences(result)).hasSize(200);
    }

    @Test
    void 첫_제목_전의_글은_문서_제목_경로() {
        Segmented result = segment("""
                반찬앱 기획서 v1
                작성자 한서윤
                1. 개요
                픽업 예약 앱이다.
                """);

        assertThat(result.chunks()).extracting(Chunk::sectionPath)
                .containsExactly("반찬앱", "반찬앱 > 1. 개요");
    }

    @Test
    void 표_확인_항목의_행은_마침표가_없어도_줄마다_한_문장() {
        Segmented result = segment("""
                1. 요금
                요금은 아래와 같다
                요금제\t기본\t프로
                월 가격\t9,900원\t19,900원
                부가세는 별도
                """);

        assertThat(sentences(result)).containsExactly(
                "요금은 아래와 같다", "요금제 | 기본 | 프로", "월 가격 | 9,900원 | 19,900원", "부가세는 별도");
    }

    @Test
    void 분석에서_뺀_항목은_위치는_남고_조각과_문장에서_빠진다() {
        String json = EditorContent.fromText("""
                1. 요금
                요금은 아래와 같다.
                요금제\t기본\t프로
                월 가격\t9,900원\t19,900원
                부가세는 별도다.
                """, objectMapper).json();
        String excluded = json.replace("\"status\":\"PENDING\"", "\"status\":\"EXCLUDED\"");

        Segmented result = DocumentSegmenter.segment(excluded, "반찬앱", objectMapper);

        assertThat(result.plainText()).contains("요금제 | 기본 | 프로");
        assertThat(sentences(result)).containsExactly("요금은 아래와 같다.", "부가세는 별도다.");
        // 뺀 글을 감싸지 않게 앞뒤가 다른 조각
        assertThat(result.chunks()).hasSize(2);
        assertThat(result.chunks()).noneMatch(chunk -> chunk.text().contains("요금제"));
        Sentence last = result.chunks().getLast().sentences().getFirst();
        assertThat(result.plainText().substring(last.start(), last.end())).isEqualTo("부가세는 별도다.");
        assertThat(DocumentSegmenter.layout(excluded, "반찬앱", objectMapper).checkRanges()).containsKey(1);
    }

    private Segmented segment(String text) {
        return DocumentSegmenter.segment(EditorContent.fromText(text, objectMapper).json(), "반찬앱", objectMapper);
    }

    private static List<String> sentences(Segmented result) {
        return result.chunks().stream().flatMap(chunk -> chunk.sentences().stream()).map(Sentence::text).toList();
    }
}
