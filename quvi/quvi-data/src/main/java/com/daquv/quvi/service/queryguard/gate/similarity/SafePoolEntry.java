package com.daquv.quvi.service.queryguard.gate.similarity;

/**
 * pool 교체 입력 원소 — 이력 SQL 한 건. ({@link SimilarityService#replaceSafePool}.)
 *
 * <p>이름은 "safe" 지만 실리는 것은 게이트의 <b>이력</b>이다: SAFE 행(빠른 기준점)과 timeout 실측이 있는
 * BLOCKED 행(느린 증거). 어느 쪽인지는 상태가 아니라 {@link #timedOut} 이 말한다 — 판정측(
 * {@code wlknn})은 quvi-data 의 상태를 모르고 실측만 본다.</p>
 *
 * @param sqlId {@code quvi_yaja_sql.id} — 검색 결과 {@link Neighbor#sqlId} 로 되돌아오는 것과 같은
 *              id 공간이다 — pool 은 별도 테이블이 아니라 {@code quvi_yaja_sql} 의 상태값이다.
 * @param physicalSql 그 항목의 물리 SQL 텍스트(text_store 에서 결합해 넘김)
 * @param executionTimeMs 최신 실측 소요(ms). 실측이 없으면 null.
 * @param timedOut 최신 실측이 timeout 이었나. 실측이 없으면 null — ⛔ 관측이 없는 행에 {@code false} 를
 *                 채우지 말 것: 판정측에는 "빠르다고 관측됨"으로 읽히는데 실제로는 아무것도 모르는 행이다
 *                 (측정 없음과 빠름은 wire 에서 같은 계급(FAST)이지만, 그것은 판정측의 해석이지 quvi-data 가
 *                 지어낸 사실이어선 안 된다).
 */
public record SafePoolEntry(long sqlId, String physicalSql, Long executionTimeMs, Boolean timedOut) {

    /** 실측 없는 항목 — wire 에 {@code last_measured} 를 싣지 않는다. */
    public SafePoolEntry(long sqlId, String physicalSql) {
        this(sqlId, physicalSql, null, null);
    }

    /** 실측이 하나라도 있나 — {@code last_measured} 를 만들지 말지의 판정. */
    public boolean hasMeasurement() {
        return executionTimeMs != null || Boolean.TRUE.equals(timedOut);
    }
}
