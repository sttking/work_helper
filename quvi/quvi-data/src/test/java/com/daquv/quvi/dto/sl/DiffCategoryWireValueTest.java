package com.daquv.quvi.dto.sl;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — {@code DiffCategory} 의 wire 값은 <b>저장된 데이터의 일부</b>다.
 *
 * <p>부분 merge 선택은 {@code entryKey}({@code "<wire값>:<이름>"})의 SHA-256 지문으로 저장된다.
 * 지문은 되돌릴 수 없으므로 wire 값만 바꾸면 그 순간 열려 있던 PR 에서 그 카테고리의 선택이
 * <b>예외 없이</b> 매칭에 실패한다 — 조용히, 그리고 "고르지 않았다"와 구분되지 않는 모양으로.
 * 바꿔야 한다면 저장된 선택을 옮기는 기동 보정이 함께 가고({@code DiffCategoryValueMigration}), 이 목록도 함께 고친다.
 *
 * <p>상수 이름은 반대로 자유롭다: 직렬화는 {@code @JsonValue}, 역직렬화는 {@code @JsonCreator} 가
 * 값으로만 하고 {@code valueOf} 를 쓰는 코드가 없다. Access Rule 만 옛 이름 {@code rls} 를 값으로 남긴다.
 *
 * Rule: AS-A13
 */
class DiffCategoryWireValueTest {

    @Test
    void wireValuesAreFrozen() {
        Map<DiffCategory, String> expected = new LinkedHashMap<>();
        expected.put(DiffCategory.TABLE, "table");
        expected.put(DiffCategory.COLUMN, "column");
        expected.put(DiffCategory.EXPRESSION, "expression");
        expected.put(DiffCategory.JOIN, "join");
        expected.put(DiffCategory.ACCESS_RULE, "rls");
        expected.put(DiffCategory.PROMPT, "prompt");
        expected.put(DiffCategory.TOOL, "tool");
        expected.put(DiffCategory.RESPONSE_FORMAT, "response_format");
        expected.put(DiffCategory.CUSTOM_CONTEXT, "custom_context");
        expected.put(DiffCategory.AGENT, "agent");
        expected.put(DiffCategory.CODE_MAPPING, "code_mapping");
        expected.put(DiffCategory.EVAL_CASE, "eval_case");
        expected.put(DiffCategory.DOCUMENT_QUERY, "document_query");
        expected.put(DiffCategory.DOCUMENT_ENTRY, "document_entry");
        expected.put(DiffCategory.DECODING_RULE, "decoding_rule");
        expected.put(DiffCategory.DECISION_EXAMPLE, "decision_example");
        expected.put(DiffCategory.SETTING, "setting");
        expected.put(DiffCategory.TOOL_TUNING, "tool_tuning");

        assertThat(DiffCategory.values())
                .as("값을 늘렸다면 여기에도 적는다 — 이 목록이 곧 저장된 지문의 입력 집합이다")
                .hasSize(expected.size());
        expected.forEach((category, value) ->
                assertThat(category.getValue()).as("%s", category.name()).isEqualTo(value));
    }

    /** 왕복이 값 기준이라는 것 — 상수 이름을 바꿔도 옛 payload 가 그대로 읽힌다. */
    @Test
    void valuesRoundTripIndependentlyOfConstantNames() {
        for (DiffCategory category : DiffCategory.values()) {
            assertThat(DiffCategory.fromValue(category.getValue())).isSameAs(category);
        }
    }
}
