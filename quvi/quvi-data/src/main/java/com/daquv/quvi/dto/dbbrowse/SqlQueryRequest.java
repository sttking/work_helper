package com.daquv.quvi.dto.dbbrowse;

/**
 * SQL 편집기 실행 요청.
 *
 * @param universeSourceId 이 SQL 을 돌릴 소스의 binding. null 이면 서버가 기본 좌표를 고른다 — 지목은
 *                         호출자의 Universe 가 묶은 것이어야 한다.
 * @param sql   사용자가 직접 입력한 SQL. <b>검증 전이다</b> — SELECT 여부·statement 수는 서버가
 *              compile 로 판정한다.
 * @param limit 표시 행 상한. null 이면 기본값, 상한을 넘으면 상한으로 깎인다.
 */
public record SqlQueryRequest(Long universeSourceId, String sql, Integer limit) {
}
