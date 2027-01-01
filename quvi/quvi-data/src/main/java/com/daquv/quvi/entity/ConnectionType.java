package com.daquv.quvi.entity;

/**
 * connection의 transport(실행 메커니즘) — db_type(=dialect)와 직교하는 차원.
 * - JDBC: 기본. JdbcTemplate 또는 BigQuery SDK로 직접 실행
 * - PROXY: HTTP gateway(ProxyService)로 SQL을 위임 실행
 */
public enum ConnectionType {
    JDBC, PROXY
}
