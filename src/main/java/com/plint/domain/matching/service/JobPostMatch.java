package com.plint.domain.matching.service;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import com.plint.domain.matching.dto.JobPostDetailResponse.MatchDetail;

/**
 * 공고 조건과 내 팀 찾기 프로필 비교 (역할 · 기술 · 진행 방식)
 * <ul>
 *     <li>역할: 공고 모집 역할 중 하나가 내 역할에 있으면</li>
 *     <li>기술: 공고에 기술이 없거나, 하나라도 내 기술에 있으면 (대소문자 · 앞뒤 공백 무시)</li>
 *     <li>진행 방식: 같거나 어느 한쪽이 BOTH면</li>
 * </ul>
 */
public final class JobPostMatch {

    public static final int TOTAL = 3;
    private static final String BOTH = "BOTH";

    private JobPostMatch() {
    }

    public record Profile(List<String> roles, List<String> skills, String workType) {

        public static final Profile EMPTY = new Profile(List.of(), List.of(), null);
    }

    public record Post(List<String> roles, List<String> skills, String workType) {
    }

    public static MatchDetail detail(Post post, Profile profile) {
        return new MatchDetail(role(post, profile), skills(post, profile), workType(post, profile));
    }

    public static int count(MatchDetail detail) {
        int matched = 0;
        for (boolean ok : new boolean[]{detail.role(), detail.skills(), detail.workType()}) {
            matched += ok ? 1 : 0;
        }
        return matched;
    }

    static boolean role(Post post, Profile profile) {
        return post.roles().stream().anyMatch(profile.roles()::contains);
    }

    static boolean skills(Post post, Profile profile) {
        return post.skills().isEmpty() || overlaps(post.skills(), profile.skills());
    }

    static boolean workType(Post post, Profile profile) {
        if (post.workType() == null || profile.workType() == null) {
            return false;
        }
        return post.workType().equals(profile.workType()) || BOTH.equals(post.workType())
                || BOTH.equals(profile.workType());
    }

    /**
     * 기술 이름이 하나라도 겹치는지 (대소문자 · 앞뒤 공백 무시)
     */
    public static boolean overlaps(Collection<String> a, Collection<String> b) {
        Set<String> normalized = normalize(a);
        return normalize(b).stream().anyMatch(normalized::contains);
    }

    private static Set<String> normalize(Collection<String> values) {
        return values.stream()
                .filter(value -> value != null && !value.isBlank())
                .map(value -> value.strip().toLowerCase(Locale.ROOT))
                .collect(Collectors.toSet());
    }
}
