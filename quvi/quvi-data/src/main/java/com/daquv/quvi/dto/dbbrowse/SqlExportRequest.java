package com.daquv.quvi.dto.dbbrowse;

/**
 * SQL 조회 결과 내려받기 요청.
 *
 * <p>{@link TableExportRequest} 와 달리 필터·정렬이 없다 — 조건은 이미 SQL 안에 있고, 임의 SELECT 라
 * 밖에서 컬럼을 지목해 조건을 얹을 대상이 없다.
 *
 * @param universeSourceId SQL 을 되돌릴 소스의 binding. 화면에 결과를 낸 그 소스여야 한다 — 다른
 *                         소스로 보내면 파일과 화면이 다른 데이터가 된다.
 * @param sql    화면이 <b>실제로 실행한</b> SQL. 검증 전이다({@link SqlQueryRequest} 와 같다).
 * @param format {@code "csv"} 또는 {@code "xlsx"}({@code "excel"} 별칭 허용). 비면 csv.
 */
public record SqlExportRequest(Long universeSourceId, String sql, String format) {
}
