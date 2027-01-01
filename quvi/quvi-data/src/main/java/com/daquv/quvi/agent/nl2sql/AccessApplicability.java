package com.daquv.quvi.agent.nl2sql;

import com.daquv.quvi.dto.query.SqlExecutionOption;
import com.daquv.quvi.entity.DbSource;

/**
 * Access Rule(권한 모양) 셰이핑이 이번 실행에서 실제로 적용되는지 판정하는 단일 소스.
 *
 * <p>적용 여부는 <b>transport(PROXY/JDBC)와 무관</b>하게 실행 옵션으로만 정한다 —
 * {@code NO_EXECUTION / EXECUTE} 에서 셰이핑하고, connection/option null 은 미적용. literal 기반 규칙은 셰이핑돼야 실행 경로(JDBC 직결·PROXY gateway 위임 모두)에서
 * 실제로 강제되기 때문이다.
 *
 * <p>transport 별 차이는 "적용하느냐"가 아니라 <b>placeholder({@code {{var}}}) 를 어떻게 다루느냐</b>에
 * 있고, 그 분기는 이 게이트가 아니라 {@code AccessShapingService.shape} 가 담당한다. 판정 축은 "실행
 * 모드인가"가 아니라 <b>값을 채울 filler 가 있는가</b>다. filler 는 셋이다: <b>quvi-data 자신</b>(이번
 * 요청이 그 이름의 속성을 실어 온 경우 — transport 무관하게 가장 먼저 채운다), {@code NO_EXECUTION}
 * hand-off 를 받은 호출자, 그리고 PROXY 실행 모드에서 SQL 을 위임받은 게이트웨이. 셋 중 아무도 못
 * 채운 조합 — JDBC 직결 × 실행 모드({@code EXECUTE}) — 에서만 미필터 실행 대신
 * fail-closed 한다. literal 조각은 placeholder 가 없어 어느 모드에서든 실행된다.
 *
 * <p>참고: agent 의 Access Rule 인지는 이 게이트와 분리돼 있다 — {@code GetTableSchema} 응답의 규칙 표시
 * ({@code AccessDisclosure.ofTable})는 DbSource 타입과 무관하게 실린다.
 */
public final class AccessApplicability {

    private AccessApplicability() {}

    public static boolean appliesTo(DbSource conn, SqlExecutionOption option) {
        // 적용은 transport 무관 — 실행 옵션만 본다. PROXY/JDBC 차이는 placeholder 처리
        // (AccessShapingService.shape)에서 분기한다. (옛 PROXY→NO_EXECUTION-only 게이트는
        // PROXY 이 실행 모드로 돌 때 RLS 를 조용히 빠뜨리던 우회였다.)
        return conn != null && option != null;
    }
}
