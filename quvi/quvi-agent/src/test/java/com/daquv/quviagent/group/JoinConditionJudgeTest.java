package com.daquv.quviagent.group;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * invariant — a quring group's join condition is judged with the grammar and the judgement of quvi's Assignment
 * Condition (quvi's {@code AccessTableDenialTest} cases, carried over): it is true only when it is true — an attribute
 * that did not come, or came as an empty list, is not a match; a list matches when any value overlaps; one side that
 * already decides an AND or an OR decides it though the other side's attribute is missing. It cannot use columns, must
 * read at least one Request Attribute, and only =, <>, IN, NOT, AND, OR and parentheses are judged; names are compared
 * with separators dropped and case ignored.
 *
 * Rule: PID-I28
 */
class JoinConditionJudgeTest {

    private static Map<String, List<String>> held(String name, List<String> values) {
        return Map.of(JoinCondition.normalize(name), values);
    }

    @Test
    void aConditionThatHoldsAdmitsAndOneThatDoesNotRefuses() {
        assertThat(JoinCondition.isTrue("{{deptCd}} IN ('1000', '2000')", held("deptCd", List.of("1000")))).isTrue();
        assertThat(JoinCondition.isTrue("{{deptCd}} IN ('1000', '2000')", held("deptCd", List.of("9000")))).isFalse();
        assertThat(JoinCondition.isTrue("{{deptCd}} = '1000'", held("dept_cd", List.of("1000"))))
                .as("names fold separators and case").isTrue();
        assertThat(JoinCondition.isTrue("{{deptCd}} <> '1000'", held("deptCd", List.of("2000")))).isTrue();
        assertThat(JoinCondition.isTrue("{{deptCd}} NOT IN ('1000')", held("deptCd", List.of("1000")))).isFalse();
        assertThat(JoinCondition.isTrue("NOT ({{deptCd}} = '9000')", held("deptCd", List.of("1000")))).isTrue();
    }

    @Test
    void aMissingOrEmptyAttributeIsNotAMatch() {
        assertThat(JoinCondition.isTrue("{{deptCd}} IN ('1000')", Map.of())).isFalse();
        assertThat(JoinCondition.isTrue("{{deptCd}} IN ('1000')", held("deptCd", List.of()))).isFalse();
        assertThat(JoinCondition.isTrue("NOT {{deptCd}} IN ('1000')", Map.of())).as("not of unknown is unknown")
                .isFalse();
    }

    @Test
    void aListMatchesWhenAnyValueOverlaps() {
        assertThat(JoinCondition.isTrue("{{depts}} IN ('1000', '2000')", held("depts", List.of("9000", "2000"))))
                .isTrue();
    }

    @Test
    void oneSideThatDecidesDecidesThoughTheOtherIsMissing() {
        assertThat(JoinCondition.isTrue("{{deptCd}} IN ('1000') OR {{rankCd}} = '01'", held("deptCd",
                List.of("1000")))).isTrue();
        assertThat(JoinCondition.isTrue("{{deptCd}} IN ('1000') AND {{rankCd}} = '01'", held("deptCd",
                List.of("9999")))).isFalse();
        assertThat(JoinCondition.isTrue("{{deptCd}} IN ('1000') AND {{rankCd}} = '01'", held("deptCd",
                List.of("1000")))).as("the other side is unknown").isFalse();
    }

    @Test
    void onlyAConditionTheJudgeCanReadIsKept() {
        assertThat(JoinCondition.rejectionOf("amount > 100 AND {{deptCd}} = '1000'")).contains("columns");
        assertThat(JoinCondition.rejectionOf("'a' = 'b'")).contains("Request Attribute");
        assertThat(JoinCondition.rejectionOf("{{deptCd}} LIKE '10%'")).isNotNull();
        assertThat(JoinCondition.rejectionOf("{{deptCd}} IN ('1000'")).isNotNull();
        assertThat(JoinCondition.rejectionOf("{{deptCd}}")).as("not a predicate").isNotNull();

        assertThat(JoinCondition.rejectionOf("{{deptCd}} IN ('1000', '2000')")).isNull();
        assertThat(JoinCondition.rejectionOf("{{role}} = 'admin' OR {{deptCd}} IN ('1000')")).isNull();
        assertThat(JoinCondition.rejectionOf("NOT ({{deptCd}} = '9000')")).isNull();
        assertThat(JoinCondition.rejectionOf("{{name}} = 'O''Neil'")).isNull();
    }

    @Test
    void anUnreadableConditionAdmitsNobody() {
        assertThat(JoinCondition.isTrue("{{deptCd}} LIKE '10%'", held("deptCd", List.of("1000")))).isFalse();
        assertThat(JoinCondition.isTrue("", held("deptCd", List.of("1000")))).isFalse();
        assertThat(JoinCondition.isTrue("{{name}} = 'O''Neil'", held("name", List.of("O'Neil")))).isTrue();
    }
}
