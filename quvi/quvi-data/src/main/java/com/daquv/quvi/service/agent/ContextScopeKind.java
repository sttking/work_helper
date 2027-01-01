package com.daquv.quvi.service.agent;

/**
 * {@link ContextScopeService} 가 태그를 나눠 담는 종류 — text_store 의 fieldName 이 된다.
 *
 * <p>도구는 여기 없다 — 어느 node 가 그 도구를 쓰는가는 node 배선 자체가 말한다. 옛 배포에 남은
 * {@code tools} 필드는 아무도 읽지 않는다(지우지 않는 것은 되돌릴 길을 남기려는 것이다).
 */
public enum ContextScopeKind {
    PROMPT("prompts"),
    RESPONSE_FORMAT("formats"),
    /** universe 소유 custom context — 키는 항목 이름(title). 키가 없거나 비면 universal 이 아니라 기본값이다. */
    CUSTOM_CONTEXT("customContexts"),
    /**
     * universe 소유 custom context 가 실릴 node — 키는 항목 이름(title), 값은 {@code NodeType} 이름.
     * 등록·수정은 빈 값을 적지 않고, 옛 빈 값·없는 키는 기동 이행이 채운다. 키가 없거나 비면 어디에도 실리지 않는다.
     * {@link ContextScopeService#names} 로만 읽고 쓴다.
     */
    CUSTOM_CONTEXT_NODES("customContextNodes");

    private final String field;

    ContextScopeKind(String field) {
        this.field = field;
    }

    public String field() {
        return field;
    }
}
