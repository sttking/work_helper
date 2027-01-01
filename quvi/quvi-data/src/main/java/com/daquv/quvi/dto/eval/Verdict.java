package com.daquv.quvi.dto.eval;

import java.util.Locale;

/**
 * 결과 비교의 판정 — 다섯이다. {@link #UNDECIDABLE} 은 {@link #FAIL} 이 아니고 {@link #GRAIN_MISMATCH}·
 * {@link #RANGE_WIDER} 는 {@link #PASS} 가 아니다.
 *
 * <p>⛔ 소비자(영속·이력·요약·화면)가 이 다섯을 둘로 접으면 판정 축 전체가 무효다 — 접는 것이 허용된
 * 자리는 {@code overallPassed}(= PASS 이고 나머지 축도 통과) 하나뿐이고, 그 옆에 항상 이 값이 같이 실린다.
 */
public enum Verdict {
    PASS,
    /** roll-up 하면 값이 맞는다 — 계산은 틀리지 않았고 묶는 단위만 다르다. 사람이 보는 통. */
    GRAIN_MISMATCH,
    /** pred 가 같은 컬럼의 조회 범위를 넓혀 읽었고, gold 범위로 자르면 값이 맞는다. 사람이 보는 통. */
    RANGE_WIDER,
    /** roll-up 이 원리적으로 성립하지 않아 맞다·틀리다를 말할 수 없다. */
    UNDECIDABLE,
    FAIL;

    /** 어느 쪽이 더 굵은가 — GRAIN_MISMATCH 에만 붙는다. */
    public enum GrainDirection {
        PRED_COARSER, PRED_FINER
    }

    public static Verdict parse(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
