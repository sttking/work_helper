package com.daquv.quvi.service.sql.access;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.daquv.quvi.entity.AccessRuleType;

/**
 * 이 SQL 에 실제로 들어간 Access Rule 을 사용자에게 보일 모양으로 옮긴다 — 결과의 「적용된 권한」 칸.
 *
 * <p><b>나가는 것은 셋뿐이다</b>: Semantic Table 이름(Semantic Layer 이름) · 규칙 종류 · 운영자가 쓴 사용자용 설명.
 * 규칙 표현식·권한값·물리 테이블명은 싣지 않는다 — 표현식은 권한 table 이름과 이번 요청자의 값을 품고,
 * 그 문자열이 답변 표면에 실리면 운영자가 공개하기로 한 적 없는 권한 구조가 그대로 보인다. 무엇을 더
 * 말할지는 운영자가 설명 칸에 적는 것으로 정한다.
 */
public final class AccessDisclosure {

    private AccessDisclosure() {}

    /** 셰이핑이 없었으면 {@code null} — 응답에서 field 가 빠지는 것이 "셰이핑 없음" 의 정상값이다. */
    public static List<Map<String, Object>> of(List<AccessShaper.AppliedRule> applied) {
        if (applied == null || applied.isEmpty()) {
            return null;
        }
        // 같은 규칙이 문장 안 여러 자리에 주입되면 표현식은 자리마다 다를 수 있다(상관참조 수식) — 사용자에게는 한 줄이다.
        Set<String> seen = new LinkedHashSet<>();
        List<Map<String, Object>> out = new ArrayList<>();
        for (AccessShaper.AppliedRule rule : applied) {
            if (!seen.add(rule.semanticTable() + "\t" + rule.type() + "\t" + rule.description())) {
                continue;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("table", rule.semanticTable());
            m.put("type", rule.type());
            if (rule.description() != null) {
                m.put("description", rule.description());
            }
            out.add(m);
        }
        return out;
    }

    /**
     * 이 Semantic Table 을 짚은 SQL 에 걸릴 Access Rule — 아직 실행하지 않은 agent 에게 줄 {@code type}·{@code description}.
     * 걸릴 것이 없으면 {@code null} 이다.
     *
     * <p>{@code deny} 는 빠진다 — SQL 을 다시 쓰지 않고, 막힌 table 은 이미 없는 것으로 답했다.
     *
     * @param semanticTable manifest 의 한 항목. {@code null} 허용
     */
    public static List<Map<String, Object>> ofTable(Map<?, ?> semanticTable, RequestAttributes attributes) {
        List<?> rules = AccessRuleType.rulesOf(semanticTable);
        if (rules == null) {
            return null;
        }
        Set<Map<String, Object>> tags = new LinkedHashSet<>();
        for (Object entry : rules) {
            if (!(entry instanceof Map<?, ?> rule)
                    || !(rule.get("expression") instanceof String expression) || expression.isBlank()) {
                continue;
            }
            // 모르는 type 은 AccessShaper 가 WHERE 로 적용한다.
            AccessRuleType type = AccessRuleType.parse(rule.get("type") instanceof String t ? t : null)
                    .orElse(AccessRuleType.WHERE);
            if (type == AccessRuleType.DENY || type == AccessRuleType.COLUMN && opensTo(rule, attributes)) {
                continue;
            }
            Map<String, Object> tag = new LinkedHashMap<>();
            tag.put("type", type.token());
            if (rule.get("description") instanceof String description && !description.isBlank()) {
                tag.put("description", description);
            }
            tags.add(tag);
        }
        return tags.isEmpty() ? null : List.copyOf(tags);
    }

    /** 조건이 이 요청자에게 참인 열 규칙은 아무 열도 막지 않는다. */
    private static boolean opensTo(Map<?, ?> rule, RequestAttributes attributes) {
        return rule.get("condition") instanceof String condition && !condition.isBlank()
                && attributes != null && AccessDenial.isTrue(condition.strip(), attributes);
    }
}
