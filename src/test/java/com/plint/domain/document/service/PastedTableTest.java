package com.plint.domain.document.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.plint.domain.document.service.PastedTable.Line;
import com.plint.domain.document.service.PastedTable.Result;

class PastedTableTest {

    @Test
    void 머리글_쌍으로_시작한_키_값_풀림은_두_쌍부터_표로_합친다() {
        Result result = PastedTable.detect("""
                항목
                내용
                버전
                1.3
                기준 플랫폼
                모바일(iOS·Android) 앱 우선
                본문 문장이다.
                """);

        assertThat(result.tables()).singleElement().extracting(PastedTable.Table::original)
                .isEqualTo("항목\n내용\n버전\n1.3\n기준 플랫폼\n모바일(iOS·Android) 앱 우선");
        assertThat(result.lines()).containsExactly(
                new Line("버전: 1.3", 0),
                new Line("기준 플랫폼: 모바일(iOS·Android) 앱 우선", 0),
                new Line("본문 문장이다.", null));
    }

    @Test
    void 머리글이_없으면_세_쌍부터_표로_본다() {
        Result two = PastedTable.detect("요금\n9,900원\n기간\n30일");
        assertThat(two.tables()).isEmpty();

        Result three = PastedTable.detect("요금\n9,900원\n기간\n30일\n해지:\n언제든 가능");
        assertThat(three.lines()).containsExactly(
                new Line("요금: 9,900원", 0), new Line("기간: 30일", 0), new Line("해지: 언제든 가능", 0));
    }

    @Test
    void 탭이나_두_칸_이상_공백으로_나뉜_줄이_이어지면_칸을_이어_쓴다() {
        Result result = PastedTable.detect("요금제\t기본\t프로\n월 가격\t9,900원\t19,900원\n부가세 별도");

        assertThat(result.lines()).containsExactly(
                new Line("요금제 | 기본 | 프로", 0), new Line("월 가격 | 9,900원 | 19,900원", 0),
                new Line("부가세 별도", null));
        assertThat(PastedTable.detect("이름  전화\n홍길동  010-1234-5678").tables()).hasSize(1);
    }

    @Test
    void 일반_목록과_제목과_문단은_잡지_않는다() {
        assertThat(PastedTable.detect("""
                1. 개요
                꽃 정기 구독 앱이다.
                2. 회원
                - 이메일로 가입한다
                - 소셜 로그인을 지원한다
                - 탈퇴하면 30일 뒤 지운다
                """).tables()).isEmpty();
    }

    @Test
    void 소제목_아래_문장이_이어지는_글은_표가_아니다() {
        assertThat(PastedTable.detect("""
                로그인
                사용자는 이메일과 비밀번호로 로그인한다.
                회원가입
                사용자는 휴대폰 인증 후 가입할 수 있다.
                비밀번호 찾기
                가입한 이메일로 재설정 링크를 보낸다.
                """).tables()).isEmpty();
    }

    @Test
    void 짧은_낱말만_나열된_메뉴는_표가_아니다() {
        assertThat(PastedTable.detect("홈\n검색\n장바구니\n마이페이지\n설정\n알림").tables()).isEmpty();
    }

    @Test
    void 같은_키가_되풀이되면_표가_아니다() {
        assertThat(PastedTable.detect("단계\n1단계 가입\n단계\n2단계 결제\n단계\n3단계 배송").tables()).isEmpty();
    }

    @Test
    void 빈_줄에서_끊긴다() {
        assertThat(PastedTable.detect("요금\n9,900원\n\n기간\n30일\n\n해지\n언제든").tables()).isEmpty();
    }
}
