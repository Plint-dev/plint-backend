package com.plint.domain.requirement.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RequirementExtractorTest {

    @Test
    void 섹션_제목은_경로의_맨_위_제목이다() {
        assertThat(RequirementExtractor.sectionTitle("반찬앱 > 2. 주문 > 2.1 취소", "반찬앱")).isEqualTo("2. 주문");
        assertThat(RequirementExtractor.sectionTitle("반찬앱 > 2. 주문", "반찬앱")).isEqualTo("2. 주문");
    }

    @Test
    void 첫_제목_앞_글은_기획서_제목이다() {
        assertThat(RequirementExtractor.sectionTitle("반찬앱", "반찬앱")).isEqualTo("반찬앱");
    }

    @Test
    void 프로젝트_이름에_구분자가_있어도_맨_위_제목을_찾는다() {
        assertThat(RequirementExtractor.sectionTitle("A > B 앱 > 1. 개요 > 1.1 목적", "A > B 앱")).isEqualTo("1. 개요");
    }
}
