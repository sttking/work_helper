package com.daquv.quvi.service.sql.guardrule;

/**
 * 한 DB Source 가 거는 Guard Rule 하나 — 이름 · 조건 한 줄 · 안내. 어휘 밖의 조건은 만들어지지 않는다.
 */
public record GuardRule(String name, GuardRuleCondition condition, String guidance) {

    public GuardRule {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("A Guard Rule needs a name.");
        }
        if (condition == null) {
            throw new IllegalArgumentException("Guard Rule `" + name + "` needs a condition.");
        }
        guidance = guidance == null || guidance.isBlank() ? null : guidance.strip();
    }

    /** 규칙 글을 읽어 만든다 — 읽지 못한 까닭은 규칙 이름을 붙인 {@link IllegalArgumentException} 으로 나간다. */
    public static GuardRule of(String name, String text, String guidance) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("A Guard Rule needs a name.");
        }
        try {
            return new GuardRule(name, GuardRuleCondition.parse(text), guidance);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Guard Rule `" + name + "`: " + e.getMessage(), e);
        }
    }
}
