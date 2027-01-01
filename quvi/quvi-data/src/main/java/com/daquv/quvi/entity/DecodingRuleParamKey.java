package com.daquv.quvi.entity;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;

/**
 * Decoding Rule 의 설정 key — 어느 kind 가 읽는지와 함께 한 자리에 둔다. {@code key} 가 DB 에 그대로 저장된다 — 바꾸지 말 것.
 * 값의 범위·필수 여부는 {@code DecodingRuleService} 가 잰다.
 */
public enum DecodingRuleParamKey {
    /** 0–10 정수. 0 은 재기만, 10 은 막기, 그 사이는 {@code ε = 10^-strength}. column 규칙에서 비면 {@code *} 규칙의 것. */
    STRENGTH("strength", DecodingRuleKind.VALUE_PENALTY, DecodingRuleKind.CHARSET_PENALTY, DecodingRuleKind.TEMPLATE_GRAMMAR),
    /** Column Profile 을 누구의 권한으로 모으는가 — quvi 사용자 id. column 규칙에만. */
    OPERATOR("operator", DecodingRuleKind.VALUE_PENALTY),
    /** Column Profile 수집 시점 — {@code manual} 이거나 cron 하나. column 규칙에만. */
    SCHEDULE("schedule", DecodingRuleKind.VALUE_PENALTY),
    /** 막을 문자 집합 — {@link DecodingCharset} 이름을 쉼표로 이은 것. */
    SETS("sets", DecodingRuleKind.CHARSET_PENALTY);

    private final String key;
    private final Set<DecodingRuleKind> kinds;

    DecodingRuleParamKey(String key, DecodingRuleKind first, DecodingRuleKind... more) {
        this.key = key;
        this.kinds = EnumSet.of(first, more);
    }

    public String key() {
        return key;
    }

    public boolean readBy(DecodingRuleKind kind) {
        return kinds.contains(kind);
    }

    /** 그 kind 가 정의한 key 만 찾는다 — 다른 kind 의 key 는 없는 key 와 같다. */
    public static Optional<DecodingRuleParamKey> of(DecodingRuleKind kind, String key) {
        return Arrays.stream(values()).filter(k -> k.readBy(kind) && k.key.equals(key)).findFirst();
    }
}
