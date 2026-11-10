package com.plint.domain.matching.service;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.plint.domain.matching.dto.JobPostDetailResponse.MatchDetail;

/**
 * 공고 조건과 내 팀 찾기 프로필 비교 (역할 · 기술 · 가능 시간 · 진행 방식)
 * <ul>
 *     <li>역할: 공고 모집 역할 중 하나가 내 역할에 있으면</li>
 *     <li>기술: 공고에 기술이 없거나, 하나라도 내 기술에 있으면 (대소문자 · 앞뒤 공백 무시)</li>
 *     <li>가능 시간: 프로필 글의 "주 N시간"(없으면 첫 숫자) N이 공고 주당 시간 이상이면. 숫자가 없으면 안 맞음</li>
 *     <li>진행 방식: 같거나 어느 한쪽이 BOTH면</li>
 * </ul>
 */
public final class JobPostMatch {

    public static final int TOTAL = 4;
    private static final String BOTH = "BOTH";
    private static final Pattern WEEKLY_HOURS = Pattern.compile("주\\s*(\\d{1,3})\\s*시간");
    private static final Pattern FIRST_NUMBER = Pattern.compile("(\\d{1,3})");

    private JobPostMatch() {
    }

    public record Profile(List<String> roles, List<String> skills, String availableHours, String workType) {

        public static final Profile EMPTY = new Profile(List.of(), List.of(), null, null);
    }

    public record Post(List<String> roles, List<String> skills, Integer hoursPerWeek, String workType) {
    }

    public static MatchDetail detail(Post post, Profile profile) {
        return new MatchDetail(role(post, profile), skills(post, profile), hours(post, profile), workType(post, profile));
    }

    public static int count(MatchDetail detail) {
        int matched = 0;
        for (boolean ok : new boolean[]{detail.role(), detail.skills(), detail.hours(), detail.workType()}) {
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

    static boolean hours(Post post, Profile profile) {
        Integer available = weeklyHours(profile.availableHours());
        return available != null && post.hoursPerWeek() != null && available >= post.hoursPerWeek();
    }

    static boolean workType(Post post, Profile profile) {
        if (post.workType() == null || profile.workType() == null) {
            return false;
        }
        return post.workType().equals(profile.workType()) || BOTH.equals(post.workType())
                || BOTH.equals(profile.workType());
    }

    /**
     * "주 12시간 · 평일 저녁" → 12. 숫자가 없으면 null
     */
    static Integer weeklyHours(String availableHours) {
        if (availableHours == null) {
            return null;
        }
        Matcher weekly = WEEKLY_HOURS.matcher(availableHours);
        if (weekly.find()) {
            return Integer.parseInt(weekly.group(1));
        }
        Matcher number = FIRST_NUMBER.matcher(availableHours);
        return number.find() ? Integer.parseInt(number.group(1)) : null;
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
