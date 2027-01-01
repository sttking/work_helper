package com.daquv.quvi.service.federation;

import com.daquv.quvi.service.sql.SqlExecutor;

/**
 * 소스가 갈린 한 문장을 조각으로 나눠 돌리는 길 — 보고서·Data Endpoint·알림 조건이 쓰는 실행 코어
 * ({@link FederationQueryExecutor#executeShapedStreaming})가 단일 소스 경로에 앞서 묻는다. 구현은 Federation SQL 모듈이다.
 */
public interface FederationSqlPath {

    /**
     * @param versionId 저장된 문장의 DB Source 로 푼 version({@link FederationQueryExecutor#versionOf}) — 실행하는 사람이
     *                  지금 고른 Universe 의 것이 아니다. 나누기 판정과 조각의 관문이 모두 이것을 쓴다. null 이면 나누지 않는다
     * @param sink      받는 batch 는 이미 역매핑을 지났다 — 계약은 {@link FederationQueryExecutor#executeShapedStreaming} 과 같다
     */
    Attempt stream(String rawSql, Long versionId, String workflowId, String userId, SqlExecutor.RowBatchHandler sink);

    /**
     * @param ran          나눠 돌린 결과. null 이면 단일 소스 경로의 몫이다
     * @param splitProblem 나누려다 나누지 못한 까닭 — 단일 소스 경로가 소스가 갈려 거부할 때에만 사유에 붙는다
     */
    record Attempt(FederationQueryExecutor.ShapedStream ran, String splitProblem) {
        public static final Attempt NOT_FEDERATION_SQL = new Attempt(null, null);
    }
}
