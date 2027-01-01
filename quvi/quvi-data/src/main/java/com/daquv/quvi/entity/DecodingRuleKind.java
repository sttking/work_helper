package com.daquv.quvi.entity;

/**
 * Decoding Rule 이 하는 일. DB 에 이름 그대로 저장된다 — 이름을 바꾸지 말 것.
 *
 * <p>어휘의 한 자리다: kind 마다 걸리는 node 와 site, column 을 target 으로 받는지를 여기서 정한다. 어휘 밖의 조합은 저장 때 거절된다.
 */
public enum DecodingRuleKind {
    VALUE_PENALTY(NodeType.SQL_AGENT, DecodingSite.VALUE, true),
    CHARSET_PENALTY(NodeType.ORCHESTRATOR, DecodingSite.ANSWER_TEXT, false),
    TEMPLATE_GRAMMAR(NodeType.ORCHESTRATOR, DecodingSite.TEMPLATE, false);

    private final NodeType node;
    private final DecodingSite site;
    private final boolean columnTarget;

    DecodingRuleKind(NodeType node, DecodingSite site, boolean columnTarget) {
        this.node = node;
        this.site = site;
        this.columnTarget = columnTarget;
    }

    public NodeType node() {
        return node;
    }

    public DecodingSite site() {
        return site;
    }

    /** 참이면 규칙이 column 을 겨눌 수 있다({@code *} 도 둘 수 있다). 거짓이면 {@code *} 하나뿐이다. */
    public boolean columnTarget() {
        return columnTarget;
    }
}
