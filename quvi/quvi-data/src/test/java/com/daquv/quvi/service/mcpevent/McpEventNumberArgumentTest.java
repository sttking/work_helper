package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.dto.mcpevent.McpEventCondition;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: property — 숫자 인자는 지수 표기로 몇 글자만 써도 문자열이 수십억 자로 펼쳐지지 않는다. 범위를 벗어난 값은 구독 때와
 * 확인 tick 때 모두 숫자가 아닌 것으로 거절되고, 범위 안의 값은 평문 literal 로 나가고, 음수는
 * 괄호로 싸여 앞의 {@code -} 와 붙어 주석을 열지 못한다.
 *
 * Rule: MEV-I6
 */
class McpEventNumberArgumentTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final McpEventCondition.Parameter PARAM =
            new McpEventCondition.Parameter("threshold", McpEventCondition.ParameterType.NUMBER, null, null);

    @Test
    void literalRefusesHugeExponent() {
        for (String text : List.of("1E999999999", "1e+999999999", "0E-999999999", "1E39", "0.000000000000000000000000000000000000001")) {
            assertThatThrownBy(() -> McpEventSql.literal(PARAM, text))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("must be a number");
        }
        assertThatThrownBy(() -> McpEventSql.literal(PARAM, "1".repeat(101)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void normalizedRefusesHugeExponentOnRequestThread() {
        McpEventCondition condition = condition();
        for (String body : List.of("{\"threshold\":\"1E999999999\"}", "{\"threshold\":1e999999999}")) {
            assertThatThrownBy(() -> McpEventSubscriptions.normalized(condition, MAPPER.readTree(body)))
                    .hasMessageContaining("`threshold` must be a number");
        }
    }

    @Test
    void ordinaryNumbersStayPlain() throws Exception {
        assertThat(McpEventSql.literal(PARAM, "1E3")).isEqualTo("1000");
        assertThat(McpEventSql.literal(PARAM, "-12.50")).isEqualTo("(-12.50)");
        assertThat(McpEventSubscriptions.normalized(condition(), MAPPER.readTree("{\"threshold\":\"1.500\"}")))
                .containsEntry("threshold", "1.5");
    }

    @Test
    void negativeNumberAfterMinusDoesNotStartComment() {
        String sql = "SELECT COUNT(*) FROM orders WHERE amount > -:threshold AND status = 'OPEN'";
        assertThat(McpEventSql.bind(sql, List.of(PARAM), Map.of("threshold", "-1")))
                .isEqualTo("SELECT COUNT(*) FROM orders WHERE amount > -(-1) AND status = 'OPEN'")
                .doesNotContain("--");
    }

    private static McpEventCondition condition() {
        McpEventCondition c = new McpEventCondition();
        c.setParameters(List.of(PARAM));
        return c;
    }
}
