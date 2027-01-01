package com.daquv.quvi.service.sl.branch;

import com.daquv.quvi.entity.PrSelectedEntry;
import com.daquv.quvi.util.Hashes;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 부분 merge 선택 집합 ↔ diff 항목 키 대조.
 *
 * <p>선택의 <b>저장 표현</b>이 바뀌어도(원문 → 고정폭 지문) 호출부가 바뀌지 않도록 대조를
 * 여기 한 곳에 모은다. 그래서 <b>저장 표현을 평문 키로 되돌리는 API 를 의도적으로 두지 않는다</b> —
 * 지문은 되돌릴 수 없으므로 그런 API 가 있으면 지문 전환 시 그 호출부가 전부 막힌다. 대조 방향은 항상
 * "diff 가 만들어 준 평문 키를 이 선택 집합에 비춰본다" 한 방향이다.
 *
 * <p>라벨은 <b>사람에게 보여주기 위한 것일 뿐 identity 가 아니다</b>.
 * 라벨로 항목을 매칭하지 말 것.
 */
public final class PrSelectionMatcher {

    /** 에러 메시지에 실을 라벨의 표시 상한. expression identity 는 SQL 본문 전체라 그대로 실으면 못 읽는다. */
    private static final int LABEL_DISPLAY_LIMIT = 120;

    /** 대조용 토큰 집합. 원소는 고정폭 지문이거나 지문 없는 행의 자리 토큰이다({@link #UNMATCHABLE_PREFIX}). */
    private final Set<String> matchTokens;
    /** 대조 토큰 → 표시용 라벨. 미발견 보고에만 쓴다. */
    private final Map<String, String> labelByToken;

    private PrSelectionMatcher(Set<String> matchTokens, Map<String, String> labelByToken) {
        this.matchTokens = matchTokens;
        this.labelByToken = labelByToken;
    }

    /** 호출자가 직접 고른 평문 키 — 비-PR 부분 merge, 승인자 재선택 경로. */
    public static PrSelectionMatcher ofPlainKeys(Collection<String> entryKeys) {
        Set<String> tokens = new LinkedHashSet<>();
        Map<String, String> labels = new LinkedHashMap<>();
        if (entryKeys != null) {
            for (String key : entryKeys) {
                if (key == null) continue;
                String token = tokenOf(key);
                tokens.add(token);
                labels.putIfAbsent(token, key);
            }
        }
        return new PrSelectionMatcher(tokens, labels);
    }

    /**
     * PR 이 open 시점에 고정해 둔 선택. 지문이 없는 행(v2.6.0 이전)은 어느 키와도 맞지 않는다 — 그 행의 원문 칸은 이제
     * 라벨이라 대조하면 라벨로 매칭하게 된다. 그런 행을 든 열린 PR 은 기동 때 취소된다({@code PrSelectionTransitionClose}).
     */
    public static PrSelectionMatcher ofStored(List<PrSelectedEntry> stored) {
        Set<String> tokens = new LinkedHashSet<>();
        Map<String, String> labels = new LinkedHashMap<>();
        if (stored != null) {
            for (PrSelectedEntry e : stored) {
                if (e == null) continue;
                String token = e.getEntryKeyHash() != null
                        ? e.getEntryKeyHash()
                        : UNMATCHABLE_PREFIX + e.getEntryKey();
                tokens.add(token);
                labels.putIfAbsent(token, e.getEntryKey());
            }
        }
        return new PrSelectionMatcher(tokens, labels);
    }

    /**
     * 평문 키 → 대조 토큰 (고정폭 지문).
     *
     * <p><b>정규화를 끼워 넣지 말 것.</b> 매칭은 문자열 완전 일치여야 한다 — 리터럴 밖 공백만 다른 두
     * expression 은 서로 다른 항목이고, 정규화하면 둘이 한 토큰으로 뭉쳐 하나를 고르면 둘 다 반영된다
     * ("지문은 매칭 의미를 바꾸지 않는다. 원문이 다르면 지문도 달라야 한다").
     *
     * <p>지문 규칙을 바꾸면 열려 있는 PR 의 선택이 전부 무효가 된다 — 바꿔야 한다면 열린 PR 을 강제
     * 종료하는 마이그레이션이 함께 가야 한다.
     */
    public static String tokenOf(String entryKey) {
        if (entryKey == null) return null;
        return Hashes.sha256Hex(entryKey);
    }

    /**
     * 지문 없는 행의 자리 토큰 — 지문(64자 hex)과 겹치지 않아 어떤 diff 키와도 맞지 않고, 선택 수와 미발견 보고에는 남는다.
     * 빼 버리면 그 선택이 조용히 사라져 나머지만 merge 된다.
     */
    private static final String UNMATCHABLE_PREFIX = "unfingerprinted:";

    public boolean isEmpty() {
        return matchTokens.isEmpty();
    }

    public int size() {
        return matchTokens.size();
    }

    public boolean contains(String plainKey) {
        return plainKey != null && matchTokens.contains(tokenOf(plainKey));
    }

    public Set<String> selectedAmong(Collection<String> diffEntryKeys) {
        Set<String> selected = new LinkedHashSet<>();
        if (diffEntryKeys == null) return selected;
        for (String key : diffEntryKeys) {
            if (contains(key)) {
                selected.add(key);
            }
        }
        return selected;
    }

    /**
     * freeze 가 걸린 정상 흐름에서는 <b>항상 비어 있어야 한다</b> — 비지 않았다면 선택 시점과
     * 지금의 diff 가 어긋난 것이다.
     */
    public List<String> unmatchedLabels(Collection<String> diffEntryKeys) {
        Set<String> present = new LinkedHashSet<>();
        if (diffEntryKeys != null) {
            for (String key : diffEntryKeys) {
                if (key == null) continue;
                present.add(tokenOf(key));
            }
        }
        List<String> labels = new ArrayList<>();
        for (String token : matchTokens) {
            if (!present.contains(token)) {
                labels.add(display(labelByToken.get(token)));
            }
        }
        return labels;
    }

    /**
     * PR merge 부분집합 검증용 — 승인은 제안을 줄일 수는 있어도 <b>늘릴 수 없다</b>.
     */
    public List<String> keysNotSelected(Collection<String> plainKeys) {
        List<String> labels = new ArrayList<>();
        if (plainKeys == null) return labels;
        Set<String> seen = new LinkedHashSet<>();
        for (String key : plainKeys) {
            if (key == null) continue;
            if (!contains(key) && seen.add(key)) {
                labels.add(display(key));
            }
        }
        return labels;
    }

    private static String display(String label) {
        if (label == null) return "(unknown)";
        String oneLine = label.replaceAll("\\s+", " ").trim();
        return oneLine.length() <= LABEL_DISPLAY_LIMIT
                ? oneLine
                : oneLine.substring(0, LABEL_DISPLAY_LIMIT) + "…";
    }
}
