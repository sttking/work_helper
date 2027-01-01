package com.daquv.quvi.dto.eval;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quvi.entity.MaskFormat;
import com.fasterxml.jackson.annotation.JsonIgnore;

/**
 * 채점 결과를 사람에게 낼 때 쓰는 Masking 재료 — 열람자(운영자 / 일반 사용자)마다 한 벌.
 *
 * <p>표는 컬럼 판정으로, 문장(답변·불일치 사유)은 값 집합으로 가린다. 둘을 따로 두는 이유: 값 집합은
 * 치환 오탐을 막으려고 짧은 값을 버리므로 표를 그것으로 가리면 짧은 값이 남는다.
 *
 * @param goldPlan gold 표의 컬럼 위치 → Masking Format
 * @param predPlan pred 표의 컬럼 위치 → Masking Format
 * @param values   원본 → 가린 값. <b>원본을 담고 있다</b> — 저장할 때 at-rest 암호화한다.
 * @param turns    멀티턴 케이스의 턴별 표 판정 — 위치가 turnIndex. 단일 턴과 이 재료가 생기기 전에 저장된 결과는 비었다.
 */
public record MaskDisplay(Map<Integer, MaskFormat> goldPlan, Map<Integer, MaskFormat> predPlan,
                          Map<String, String> values, List<TurnPlan> turns) {

    /** 한 턴의 gold·pred 표 판정. */
    public record TurnPlan(Map<Integer, MaskFormat> goldPlan, Map<Integer, MaskFormat> predPlan) {

        public TurnPlan {
            goldPlan = goldPlan == null ? Map.of() : goldPlan;
            predPlan = predPlan == null ? Map.of() : predPlan;
        }

        public static TurnPlan of(MaskDisplay turn) {
            return turn == null ? new TurnPlan(Map.of(), Map.of()) : new TurnPlan(turn.goldPlan(), turn.predPlan());
        }
    }

    public MaskDisplay {
        goldPlan = goldPlan == null ? Map.of() : goldPlan;
        predPlan = predPlan == null ? Map.of() : predPlan;
        values = values == null ? Map.of() : values;
        turns = turns == null ? List.of() : turns;
    }

    public MaskDisplay(Map<Integer, MaskFormat> goldPlan, Map<Integer, MaskFormat> predPlan,
                       Map<String, String> values) {
        this(goldPlan, predPlan, values, List.of());
    }

    @JsonIgnore
    public boolean isEmpty() {
        return goldPlan.isEmpty() && predPlan.isEmpty() && values.isEmpty();
    }

    /** 멀티턴 케이스 — 표는 마지막 턴의 것이고, 문장은 모든 턴의 것이 한 결과에 실린다. */
    public static MaskDisplay merge(MaskDisplay earlier, MaskDisplay later) {
        if (earlier == null) {
            return later;
        }
        if (later == null) {
            return new MaskDisplay(Map.of(), Map.of(), earlier.values());
        }
        Map<String, String> values = new LinkedHashMap<>(earlier.values());
        later.values().forEach(values::putIfAbsent);
        return new MaskDisplay(later.goldPlan(), later.predPlan(), values);
    }

    public MaskDisplay withTurns(List<TurnPlan> turns) {
        return new MaskDisplay(goldPlan, predPlan, values, List.copyOf(turns));
    }

    /** {@code null} — 그 턴의 판정이 남아 있지 않다. 그 턴의 표는 무엇을 가릴지 모르는 표다. */
    public TurnPlan turn(int turnIndex) {
        return turnIndex >= 0 && turnIndex < turns.size() ? turns.get(turnIndex) : null;
    }
}
