package com.daquv.quvi.entity;

/**
 * 상태 전이의 사유. 강등이 <b>정해진 귀결</b>("재검증에서 안전 라벨을 잃은 항목은 safe pool 에서
 * 강등된다")이므로 왜 옮겼는지가 남아야 그 명제를 검증할 수 있다 — ⛔ 강등을 행 삭제로 처리하면
 * 근거가 사라진다.
 */
public enum QueryGuardStateChangeReason {

    /** 게이트가 유사도 미달로 차단 → BLOCKED. */
    GATE_BLOCK,

    /**
     * 게이트가 통과시켜 이 SQL 을 처음 알게 됨 → PENDING. <b>실행 전</b>이라 아직 어느 pool 도 아니다.
     * 실행이 끝나야 {@link #LIVE_PASS}/{@link #LIVE_TIMEOUT} 로 갈린다.
     *
     * <p>PENDING 으로 가는 유일한 경로다 — 통과한 SQL 은 실행되므로 실측이 반드시 뒤따른다.</p>
     */
    GATE_PASS,

    /** 게이트를 통과해 라이브 실행이 <b>끝났고</b> 그 소요시간이 임계 안이었음 → CANDIDATE. */
    LIVE_PASS,

    /**
     * 라이브 실행이 임계를 넘겼음 → BLOCKED. 게이트는 통과시켰으나 실측이 반증한 경우다.
     * SAFE 항목에는 적용하지 않는다 — 라이브는 부하·락 경합으로 흔들리므로 SAFE 강등은
     * 통제된 야간 재검증이 소유한다({@link #NIGHT_DEMOTION}).
     */
    LIVE_TIMEOUT,

    /** 야간 재실측이 정상 → SAFE (실측 앵커). */
    NIGHT_PROMOTION,

    /** 야간 재검증이 timeout → SAFE 에서 강등. */
    NIGHT_DEMOTION,

    /** 야간 재실측에서 candidate 가 timeout → BLOCKED. */
    NIGHT_TIMEOUT,

    /**
     * 야간 실측 직전 실행 관문이 <b>문장을 거부</b>했음 → SAFE 에서 강등. timeout 과 가르는 이유:
     * 이쪽은 느려서가 아니라 실행해선 안 될 문장이 안전 풀에 있었다는 뜻이라, 같은 사유로 묶으면
     * "재검증에서 안전 라벨을 잃었다"는 명제가 검증 불가가 된다.
     *
     * <p>⚠️ 판정 자체가 실패한 경우(분석기 장애)는 여기 해당하지 않는다 — 그때는 강등하지 않는다.</p>
     */
    NIGHT_GATE_REJECT,

    /** 게이트가 Guard Rule 위반으로 거절 → REFUSED. 유사도 차단({@link #GATE_BLOCK})과 갈라 남긴다 — 느린 증거가 아니다. */
    GATE_RULE_REFUSE,

    /**
     * 야간 실측 직전 켜진 Guard Rule 이 SAFE·CANDIDATE 항목을 거절 → REFUSED. timeout({@link #NIGHT_DEMOTION})으로 적으면 규칙
     * 위반이 느린 증거로 읽힌다.
     */
    NIGHT_RULE_REJECT,

    /** 운영자가 직접 안전으로 등록 (escape hatch 겸 cold-start seed). */
    HUMAN_INJECTION,

    /**
     * 운영자가 SAFE 를 직접 내림 → BLOCKED. "느리다"는 선언이라 실측 없이도 판정측에 느린 증거로 실린다.
     * 판정은 이 사유 하나로 내린다 — 행의 상태를 곁들여 유추하지 않는다.
     */
    HUMAN_DECLARE_SLOW,

    /** 운영자가 차단 항목을 재실측 대상으로 되돌림 → CANDIDATE. 안전 선언이 아니라 "다시 재보라"는 요청이다. */
    HUMAN_REQUEUE,

    /**
     * 폐기 — {@link #HUMAN_DECLARE_SLOW}(→ BLOCKED)와 {@link #HUMAN_REQUEUE}(→ CANDIDATE)로 갈랐다.
     * 저장된 이력은 changeset {@code v2.11.8-split-human-resolve-declare-slow} /
     * {@code v2.11.8-split-human-resolve-requeue} 가 to_state 로 되메운다.
     *
     * <p>⛔ 어떤 코드 경로도 이 값을 더 쓰지 않는다. 상수가 남아 있는 이유는 하나 — 되메우기 전의 이력 행이
     * 그대로 역직렬화되게 하려는 것뿐이다({@code @Enumerated(EnumType.STRING)} 은 모르는 값에 예외를 던진다).</p>
     */
    @Deprecated
    HUMAN_RESOLVE
}
