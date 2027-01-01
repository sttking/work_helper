package com.daquv.quvi.service.queryguard.gate.similarity;

/**
 * 유사도 판정 입력 계약. ({@link SimilarityService#searchTopK} 입력.)
 *
 * <p><b>입력은 둘뿐</b>이다 — 어느 DbSource 이냐, 어떤 물리 SQL 이냐. 보조 신호를 실어 나르던 자루는
 * 읽는 모델이 없어 제거됐다. {@code dialect} 는 신호가 아니라 그 DbSource 를 읽는 법이다.</p>
 *
 * <p>신호를 다시 들일 때는 야간 pool 적재({@link SafePoolEntry})도 같은 신호를 싣도록 함께 고쳐야
 * 한다 — 질의와 pool 중 한쪽에만 실린 신호는 점수를 일제히 끌어내린다.</p>
 *
 * <p>텍스트 형태만으로는 스캔량을 자릿수로 가르는 리터럴 차이를 볼 수 없다는 관측은 그대로
 * 유효하다 — 다만 그것이 <i>어떤 신호로</i> 메워질지는 열어둔다.</p>
 *
 * @param dbConnectionId 판정 대상 DbSource(최근접 이웃은 "이 DbSource 에서" — per-connection 색인)
 * @param dialect        그 DbSource 의 {@code resolveDialect()} — pool 을 채울 때 이 방언으로 읽는다
 * @param physicalSql    RLS shaping 후 물리 SQL. 비교·보관 단위는 상위 표현이 아니라 실제 DB 에
 *                       실행되는 물리 SQL 이다.
 */
public record SimilarityQuery(long dbConnectionId, String dialect, String physicalSql) {
}
