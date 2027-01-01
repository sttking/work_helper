package com.daquv.quvi.entity;

/**
 * 저장된 SQL 을 누가 만들었나.
 *
 * <p>{@link #REPORT} 는 보고서 저장이 dataset 마다 자동 생성한 것이라 사용자에게 보이지 않고,
 * {@link #USER} 는 사용자가 DB 화면에서 직접 이름 붙여 저장한 것이라 목록에 뜬다. {@link #ENDPOINT} 는
 * Data Endpoint 가 파라미터째 들고 있는 것이라 그 endpoint 와 함께 살고 지고, 어느 목록에도 뜨지 않는다.
 * 한 테이블에 셋이 함께 사는 대신 조회에서 갈린다.
 */
public enum SavedSqlSource {
    REPORT,
    USER,
    ENDPOINT
}
