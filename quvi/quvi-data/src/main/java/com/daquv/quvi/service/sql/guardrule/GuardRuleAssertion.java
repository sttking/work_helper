package com.daquv.quvi.service.sql.guardrule;

import java.util.Locale;

/** 고른 노드에 대해 성립해야 하는 것 — 제품이 정한 어휘다. 규칙 글의 첫 낱말이다. */
public enum GuardRuleAssertion {
    /** 하나도 있으면 안 된다. */
    FORBID(false),
    /** 하나 이상 있어야 한다. */
    REQUIRE(false),
    /** 한 문장 안의 개수가 비교를 만족해야 한다. */
    COUNT(true),
    /** 숫자 인자 하나하나가 비교를 만족해야 한다. */
    ARG(true),
    /** 같은 노드가 안으로 겹친 깊이가 비교를 만족해야 한다. */
    DEPTH(true);

    private final boolean takesLimit;

    GuardRuleAssertion(boolean takesLimit) {
        this.takesLimit = takesLimit;
    }

    public boolean takesLimit() {
        return takesLimit;
    }

    public String word() {
        return name().toLowerCase(Locale.ROOT);
    }

    static GuardRuleAssertion ofWord(String word) {
        for (GuardRuleAssertion assertion : values()) {
            if (assertion.word().equalsIgnoreCase(word)) {
                return assertion;
            }
        }
        return null;
    }
}
