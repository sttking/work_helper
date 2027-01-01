package com.daquv.quvi.service.sl;

/**
 * SQL 분석이 돌려준 references.columns 의 한 항목 — (table, column) 쌍.
 * table 은 이름 해소가 alias 를 풀어 돌려준 물리 table 식별자 (fragment 에선 null 일 수 있음).
 */
public record ColumnRef(String table, String column) {}
