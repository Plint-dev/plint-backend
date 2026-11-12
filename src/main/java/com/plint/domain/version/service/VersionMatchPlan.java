package com.plint.domain.version.service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.plint.domain.document.repository.DocumentChunkRepository.ChunkText;
import com.plint.domain.version.repository.VersionMatchRepository.Revision;

/**
 * 새 버전 매칭 계산 (DB · AI 없이).
 * ① 안 바뀐 문단(섹션 · 글이 같은 조각)의 요구사항은 그대로 옮기고, 바뀐 문단만 다시 추출
 * ② 다시 뽑은 문장과 남은 옛 문장을 유사도 높은 순으로 1:1 짝지음
 */
public final class VersionMatchPlan {

    /** 이 이상이면 같은 요구사항을 고친 것으로 봄 */
    public static final double SAME_THRESHOLD = 0.9;
    /** 이 미만이면 짝짓지 않음 (새 문장 · 지운 문장) */
    public static final double NEW_THRESHOLD = 0.6;
    /** 중간 구간은 LLM에 묻고, 확신이 이 미만이면 사람 확인 (지시문의 "애매하면 0.7 아래"와 맞춤) */
    public static final double CONFIDENT = 0.7;
    /** 짧은 쪽 글자 중 앞 · 뒤가 그대로 겹치는 비율이 이 이상이면 일부만 고친 것 */
    static final double LOCAL_EDIT_OVERLAP = 0.8;
    /** 이보다 짧은 문장은 몇 글자만 같아도 비율이 높아져 규칙으로 정하지 않음 */
    static final int LOCAL_EDIT_MIN_LENGTH = 6;

    private VersionMatchPlan() {
    }

    /**
     * @param revision 옛 문장
     * @param start    새 버전에서의 위치
     */
    public record Carried(Revision revision, Integer start, Integer end) {
    }

    /**
     * @param carried       안 바뀐 문단에 있어 그대로 옮길 옛 문장
     * @param changedChunks 다시 추출할 새 조각 번호(seq)
     * @param oldPool       짝을 다시 찾아야 하는 옛 문장 (바뀌었거나 지워진 문단)
     */
    public record Carry(List<Carried> carried, Set<Integer> changedChunks, List<Revision> oldPool) {
    }

    public static Carry carry(List<ChunkText> oldChunks, List<ChunkText> newChunks, List<Revision> oldRevisions) {
        // 같은 섹션 · 같은 글의 조각을 앞에서부터 하나씩 짝지음 (같은 글이 여러 번 나와도 순서대로)
        Map<String, List<ChunkText>> unusedOld = new LinkedHashMap<>();
        for (ChunkText chunk : oldChunks) {
            unusedOld.computeIfAbsent(key(chunk), k -> new ArrayList<>()).add(chunk);
        }
        Map<Integer, Integer> shiftByOldSeq = new HashMap<>();
        Set<Integer> changed = new HashSet<>();
        for (ChunkText chunk : newChunks) {
            List<ChunkText> candidates = unusedOld.get(key(chunk));
            if (candidates == null || candidates.isEmpty()) {
                changed.add(chunk.seq());
                continue;
            }
            ChunkText old = candidates.removeFirst();
            shiftByOldSeq.put(old.seq(), chunk.start() - old.start());
        }

        List<Carried> carried = new ArrayList<>();
        List<Revision> pool = new ArrayList<>();
        for (Revision revision : oldRevisions) {
            // 위치가 없는 문장은 원문에서 찾을 수 없어 다시 짝지을 수도 없으므로 그대로 옮김 (지운 것으로 보지 않음)
            if (revision.start() == null || revision.end() == null) {
                carried.add(new Carried(revision, null, null));
                continue;
            }
            Integer shift = shift(revision, oldChunks, shiftByOldSeq);
            if (shift == null) {
                pool.add(revision);
            } else {
                carried.add(new Carried(revision, revision.start() + shift, revision.end() + shift));
            }
        }
        return new Carry(carried, changed, pool);
    }

    // 문장이 걸친 옛 조각이 모두 안 바뀌었고 같은 만큼 밀렸을 때만 그 밀린 양 (여러 조각에 걸쳐도 됨)
    private static Integer shift(Revision revision, List<ChunkText> oldChunks, Map<Integer, Integer> shiftByOldSeq) {
        Integer shift = null;
        boolean overlaps = false;
        for (ChunkText chunk : oldChunks) {
            if (chunk.end() <= revision.start() || revision.end() <= chunk.start()) {
                continue;
            }
            overlaps = true;
            Integer chunkShift = shiftByOldSeq.get(chunk.seq());
            if (chunkShift == null || (shift != null && !shift.equals(chunkShift))) {
                return null;
            }
            shift = chunkShift;
        }
        return overlaps ? shift : null;
    }

    // 위치 차이로 옮기므로 글은 공백까지 같아야 같은 조각으로 봄
    private static String key(ChunkText chunk) {
        return chunk.sectionPath() + "\u0000" + chunk.text();
    }

    public record Pair(int oldIndex, int newIndex, double similarity) {
    }

    /**
     * @param pairs     유사도 NEW_THRESHOLD 이상으로 짝지은 것 (높은 순)
     * @param unpairedOld 짝이 없는 옛 문장 번호 (지움)
     * @param unpairedNew 짝이 없는 새 문장 번호 (새로 생김)
     */
    public record Pairing(List<Pair> pairs, List<Integer> unpairedOld, List<Integer> unpairedNew) {
    }

    /**
     * 옛 문장 · 새 문장 임베딩을 서로 비교해 유사도 높은 짝부터 1:1로 (한쪽이 이미 쓰였으면 건너뜀)
     */
    public static Pairing pair(List<float[]> oldVectors, List<float[]> newVectors) {
        List<Pair> all = new ArrayList<>();
        for (int i = 0; i < oldVectors.size(); i++) {
            for (int j = 0; j < newVectors.size(); j++) {
                double similarity = cosine(oldVectors.get(i), newVectors.get(j));
                if (similarity >= NEW_THRESHOLD) {
                    all.add(new Pair(i, j, similarity));
                }
            }
        }
        all.sort(Comparator.comparingDouble(Pair::similarity).reversed()
                .thenComparingInt(Pair::oldIndex).thenComparingInt(Pair::newIndex));
        Set<Integer> usedOld = new HashSet<>();
        Set<Integer> usedNew = new HashSet<>();
        List<Pair> chosen = new ArrayList<>();
        for (Pair pair : all) {
            if (!usedOld.contains(pair.oldIndex()) && !usedNew.contains(pair.newIndex())) {
                usedOld.add(pair.oldIndex());
                usedNew.add(pair.newIndex());
                chosen.add(pair);
            }
        }
        List<Integer> unpairedOld = new ArrayList<>();
        for (int i = 0; i < oldVectors.size(); i++) {
            if (!usedOld.contains(i)) {
                unpairedOld.add(i);
            }
        }
        List<Integer> unpairedNew = new ArrayList<>();
        for (int j = 0; j < newVectors.size(); j++) {
            if (!usedNew.contains(j)) {
                unpairedNew.add(j);
            }
        }
        return new Pairing(chosen, unpairedOld, unpairedNew);
    }

    /**
     * 한쪽이 다른 쪽의 절 · 조건 일부를 지우거나 덧붙이거나 바꾼 것인지 (LLM에 묻지 않고 SAME_EDITED).
     * 공백 · 문장부호를 빼고 짧은 쪽 글자 중 앞에서부터 같은 길이 + 뒤에서부터 같은 길이의 비율로 봄
     * (예: "안내 화면은 두지 않고, 파일럿은 운영자가 직접 안내한다." → "안내 화면은 두지 않는다.")
     */
    public static boolean isLocalEdit(String oldText, String newText) {
        String a = letters(oldText);
        String b = letters(newText);
        String shorter = a.length() <= b.length() ? a : b;
        String longer = shorter == a ? b : a;
        if (shorter.length() < LOCAL_EDIT_MIN_LENGTH) {
            return false;
        }
        int prefix = 0;
        while (prefix < shorter.length() && shorter.charAt(prefix) == longer.charAt(prefix)) {
            prefix++;
        }
        int suffix = 0;
        while (suffix < shorter.length() - prefix
                && shorter.charAt(shorter.length() - 1 - suffix) == longer.charAt(longer.length() - 1 - suffix)) {
            suffix++;
        }
        return (prefix + suffix) >= LOCAL_EDIT_OVERLAP * shorter.length();
    }

    private static String letters(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder letters = new StringBuilder(text.length());
        text.codePoints().filter(Character::isLetterOrDigit).forEach(letters::appendCodePoint);
        return letters.toString();
    }

    static double cosine(float[] a, float[] b) {
        if (a == null || b == null || a.length == 0 || a.length != b.length) {
            return 0;
        }
        double dot = 0;
        double normA = 0;
        double normB = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            normA += a[i] * a[i];
            normB += b[i] * b[i];
        }
        return normA == 0 || normB == 0 ? 0 : dot / (Math.sqrt(normA) * Math.sqrt(normB));
    }
}
