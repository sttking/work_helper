package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.dto.mcpevent.McpEventCondition;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 구독할 때의 인자 판정은 확인할 때 문장을 채우는 판정과 같다. 빈 글은 빠진 값이라 기본값을 받거나, 기본값이
 * 없으면 구독이 거절된다. 채울 때 거절할 글(역슬래시·제어 문자)은 구독 때 틀린 인자로 거절된다 — 받아 두면 구독은 서고 확인마다
 * 실패한다.
 *
 * Rule: MEV-I6
 */
class McpEventSubscribeArgumentsTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void aBlankTextWithNoDefaultIsRefusedAsMissing() {
        assertThatThrownBy(() -> McpEventSubscriptions.normalized(condition(null), MAPPER.readTree("{\"region\":\"  \"}")))
                .hasMessageContaining("`region` is required");
    }

    @Test
    void aBlankTextWithADefaultTakesTheDefault() throws Exception {
        assertThat(McpEventSubscriptions.normalized(condition("서울"), MAPPER.readTree("{\"region\":\"\"}")))
                .doesNotContainKey("region");
    }

    @Test
    void aTextTheFillWouldRefuseIsRefusedAtSubscribe() {
        for (String body : List.of("{\"region\":\"a\\\\' OR 1=1 --\"}", "{\"region\":\"a\\nb\"}")) {
            assertThatThrownBy(() -> McpEventSubscriptions.normalized(condition(null), MAPPER.readTree(body)))
                    .hasMessageContaining("must not contain a backslash or a control character");
        }
    }

    @Test
    void anOrdinaryTextIsKeptAsIs() throws Exception {
        assertThat(McpEventSubscriptions.normalized(condition(null), MAPPER.readTree("{\"region\":\"부산\"}")))
                .containsEntry("region", "부산");
    }

    private static McpEventCondition condition(String defaultValue) {
        McpEventCondition c = new McpEventCondition();
        c.setParameters(List.of(new McpEventCondition.Parameter("region", McpEventCondition.ParameterType.TEXT, null,
                defaultValue)));
        return c;
    }
}
