package com.plint.domain.github.service;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 브랜치 · PR 제목 · 커밋 메시지에서 태스크 번호(T-08, T-08-1)를 찾음. 대소문자 무시, 앞뒤가 영문 · 숫자면 번호로 보지 않음
 * (예: feature/T-08-signup-form → T-08, fix/t-3-2 → T-03-2, PT-08 → 없음)
 */
public final class TaskLabels {

    private static final Pattern LABEL = Pattern.compile("(?i)(?<![A-Za-z0-9])T-(\\d{1,4})(?:-(\\d{1,3}))?(?![0-9A-Za-z])");

    private TaskLabels() {
    }

    /**
     * @param subNo 세부 태스크 번호 (상위 태스크면 null)
     */
    public record Label(int taskNo, Integer subNo) {
    }

    public static Set<Label> find(String... texts) {
        Set<Label> labels = new LinkedHashSet<>();
        for (String text : texts) {
            if (text == null) {
                continue;
            }
            Matcher matcher = LABEL.matcher(text);
            while (matcher.find()) {
                labels.add(new Label(Integer.parseInt(matcher.group(1)),
                        matcher.group(2) == null ? null : Integer.parseInt(matcher.group(2))));
            }
        }
        return labels;
    }
}
