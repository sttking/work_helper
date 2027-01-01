package com.daquv.quvi.service.queryguard.gate.similarity;

/**
 * 유사도 모델이 돌려주는 최근접 안전 SQL 이웃 하나. ({@link SimilarityService} 출력 계약 요소.)
 *
 * <p>이 계약은 {@link SimilarityBackend} 의 어떤 모델이 와도 <b>공통으로 만족</b>해야 하는 안정
 * shape 이다 — 모델을 교체해도 게이트가 보는 것은 {@code {sql_id, safe_sql, score}} 뿐이다.</p>
 *
 * @param sqlId   이웃의 {@code quvi_yaja_sql.id} — {@link SafePoolEntry#sqlId} 로 넣어준 것이
 *                그대로 돌아온다.
 * @param safeSql 그 이웃의 물리 SQL. BLOCK 응답은 거부 사실만이 아니라 "이 DB 에서는 이런 형태가
 *                통과한다"는 최근접 안전 대안을 함께 실어 호출자(SQL 을 쓰는 에이전트)가 스스로
 *                교정하게 한다. ⚠️ pool 의 본문은 셰이핑본일 수 있다 — 응답에 실을 때는 게이트가 보일
 *                본문으로 바꾼 것을 쓴다({@code QueryGuardSqlLifecycleService#shownNeighbors}).
 * @param score   유사도 점수(높을수록 가까움). 게이트는 이 값(top-1)을 판정 행에 기록한다 —
 *                차단 여부를 정하는 것은 이 점수가 아니라 판정측의 권고다.
 */
public record Neighbor(long sqlId, String safeSql, double score) {
}
