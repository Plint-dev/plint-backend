package com.plint.domain.matching.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.plint.domain.matching.dto.JobPostDetailResponse.MatchDetail;
import com.plint.domain.matching.service.JobPostMatch.Post;
import com.plint.domain.matching.service.JobPostMatch.Profile;

class JobPostMatchTest {

    private final Post post = new Post(List.of("QA", "BACKEND"), List.of("테스트 설계", "Postman"), 10, "ONLINE");

    @Test
    void 네_조건이_모두_맞으면_4개() {
        Profile profile = new Profile(List.of("QA"), List.of("postman ", "SQL"), "주 12시간 · 평일 저녁", "BOTH");

        MatchDetail detail = JobPostMatch.detail(post, profile);

        assertThat(detail).isEqualTo(new MatchDetail(true, true, true, true));
        assertThat(JobPostMatch.count(detail)).isEqualTo(4);
    }

    @Test
    void 조건별로_따로_따진다() {
        Profile profile = new Profile(List.of("DESIGN"), List.of("Figma"), "주 8시간", "OFFLINE");

        assertThat(JobPostMatch.detail(post, profile)).isEqualTo(new MatchDetail(false, false, false, false));
        assertThat(JobPostMatch.detail(post, Profile.EMPTY)).isEqualTo(new MatchDetail(false, false, false, false));
        // 공고에 기술이 없으면 기술은 맞음, 공고가 BOTH면 진행 방식도 맞음
        Post open = new Post(List.of("QA"), List.of(), 10, "BOTH");
        assertThat(JobPostMatch.detail(open, profile)).isEqualTo(new MatchDetail(false, true, false, true));
    }

    @Test
    void 가능_시간은_주_N시간을_먼저_읽고_없으면_첫_숫자() {
        assertThat(JobPostMatch.weeklyHours("주 12시간 · 평일 저녁, 주말")).isEqualTo(12);
        assertThat(JobPostMatch.weeklyHours("평일 2시간씩, 주15시간")).isEqualTo(15);
        assertThat(JobPostMatch.weeklyHours("10시간 정도")).isEqualTo(10);
        assertThat(JobPostMatch.weeklyHours("평일 저녁")).isNull();
        assertThat(JobPostMatch.weeklyHours(null)).isNull();
    }
}
