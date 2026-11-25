package com.plint.domain.matching.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.plint.domain.matching.dto.JobPostDetailResponse.MatchDetail;
import com.plint.domain.matching.service.JobPostMatch.Post;
import com.plint.domain.matching.service.JobPostMatch.Profile;

class JobPostMatchTest {

    private final Post post = new Post(List.of("QA", "BACKEND"), List.of("테스트 설계", "Postman"), "ONLINE");

    @Test
    void 세_조건이_모두_맞으면_3개() {
        Profile profile = new Profile(List.of("QA"), List.of("postman ", "SQL"), "BOTH");

        MatchDetail detail = JobPostMatch.detail(post, profile);

        assertThat(detail).isEqualTo(new MatchDetail(true, true, true));
        assertThat(JobPostMatch.count(detail)).isEqualTo(3);
    }

    @Test
    void 조건별로_따로_따진다() {
        Profile profile = new Profile(List.of("DESIGN"), List.of("Figma"), "OFFLINE");

        assertThat(JobPostMatch.detail(post, profile)).isEqualTo(new MatchDetail(false, false, false));
        assertThat(JobPostMatch.detail(post, Profile.EMPTY)).isEqualTo(new MatchDetail(false, false, false));
        // 공고에 기술이 없으면 기술은 맞음, 공고가 BOTH면 진행 방식도 맞음
        Post open = new Post(List.of("QA"), List.of(), "BOTH");
        assertThat(JobPostMatch.detail(open, profile)).isEqualTo(new MatchDetail(false, true, true));
    }
}
