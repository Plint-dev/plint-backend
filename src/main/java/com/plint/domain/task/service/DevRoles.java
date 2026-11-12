package com.plint.domain.task.service;

import java.util.Collection;
import java.util.List;

/**
 * 태스크를 맡는 개발 직무 (정책서 0-1 · 10j: 태스크는 개발 직무 전용). AI 첫 태스크 · 갱신안의 역할은 이 중에서만
 */
public final class DevRoles {

    public static final List<String> ALL = List.of("FRONTEND", "BACKEND");

    private DevRoles() {
    }

    public static boolean contains(String role) {
        return role != null && ALL.contains(role);
    }

    /**
     * 팀 직무 중 개발 직무만 (AI에 보여 줄 목록)
     */
    public static List<String> of(Collection<String> jobs) {
        return ALL.stream().filter(jobs::contains).toList();
    }
}
