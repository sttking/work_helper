package com.daquv.quviagent.llm.egress;

/**
 * 한 egress 호출이 닿는 곳의 종류 — 검증 skip 을 줄 수 있는지는 이것이 정한다({@link EgressTls#skips}).
 * 호출자는 반드시 고르며 기본값은 없다: 안 고른 호출이 skip 쪽으로 기울지 않게 한다.
 */
public enum EgressTarget {

    /** 고객 인프라 안의 endpoint(SQL Proxy·MCP server·MCP OAuth·배포가 설정한 바깥 승인 주소, failover 점검에선 내부망 LLM provider 도). 플래그가 켜지면 skip 한다. */
    CUSTOMER_BOUNDARY,

    /** 공인 인터넷으로 가는 곳(client 가 준 event webhook 주소 등). 플래그와 무관하게 검증한다. */
    PUBLIC
}
