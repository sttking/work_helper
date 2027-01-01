package com.daquv.quvi.dto.eval;

public enum ClassifyAxis {
    HETEROGENEOUS,
    HOMOGENEOUS,
    FEATURE_COVERAGE,
    /**
     * 멀티턴 여부 — followUpTurns 후속 턴 수로 그룹핑. 분석 없이 즉시
     * short-circuit(HOMOGENEOUS 와 동일 성격).
     */
    MULTITURN,
    /** Pass 단계(Effort Preset) — 저장된 값으로 묶는다. 분석 없이 즉시. */
    PASS_LEVEL
}
