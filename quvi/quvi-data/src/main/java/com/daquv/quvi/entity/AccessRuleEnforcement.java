package com.daquv.quvi.entity;

import java.util.Locale;

/**
 * 권한 셰이핑 규칙의 적용 의무 수준 (규칙별 enforcement level).
 *
 * <ul>
 *   <li>{@link #MANDATORY}: 반드시 적용. 적용 불가하면 쿼리를 거부한다(fail-closed).</li>
 *   <li>{@link #BEST_EFFORT}: 적용되면 좋음. 적용 불가하면 그 규칙만 건너뛰고 진행한다(fail-open).</li>
 * </ul>
 *
 * <p>관계형 형태({@link AccessRuleType#RELATION})와 투영 제한({@link AccessRuleType#COLUMN})은 저장
 * enforcement 값과 무관하게 항상 {@link #MANDATORY} 다. 근거는 서로 다르다 — RELATION 은 생략하면
 * SQL 이 invalid 이고(물리 주소의 일부), COLUMN 은 생략해도 SQL 이 valid 한 채 제한 컬럼이 그대로
 * 나간다. 후자는 "적용 못 하면 그냥 노출"이라 best-effort 가 권한으로 성립하지 않는 경우다.
 */
public enum AccessRuleEnforcement {
    MANDATORY,
    BEST_EFFORT;

    /**
     * 화면 저장·가져오기가 받은 enforcement 를 읽는다. {@code best_effort}·{@code best-effort}(대소문자 무관)만
     * BEST_EFFORT 이고, 빈 값·모르는 값은 MANDATORY 다 — fail-closed(권한을 느슨하게 만들지 않는다).
     */
    public static AccessRuleEnforcement parse(String raw) {
        if (raw == null) {
            return MANDATORY;
        }
        String s = raw.trim().replace('-', '_');
        return BEST_EFFORT.name().equalsIgnoreCase(s) ? BEST_EFFORT : MANDATORY;
    }

    /** manifest({@code model.access_rules[].enforcement})·JSON 직렬화에 쓰는 소문자 토큰. */
    public String token() {
        return name().toLowerCase(Locale.ROOT);
    }
}
