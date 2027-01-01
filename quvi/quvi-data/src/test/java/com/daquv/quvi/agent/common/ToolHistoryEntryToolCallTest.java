package com.daquv.quvi.agent.common;

import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.type.TypeReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — toolCall JSON({@code {tool, arguments}})을 읽는 곳은 {@link ToolHistoryEntry} 하나다.
 * 비었거나 깨졌거나 모양이 다른 줄은 예외 없이 null 로 읽혀, 진행 요약·끝 조건 판정이 그 한 줄 때문에 깨지지 않는다.
 * 읽는 accessor 가 저장되는 state 의 칸을 늘리지 않는다.
 */
class ToolHistoryEntryToolCallTest {

    @Test
    void readsToolAndArguments() {
        ToolHistoryEntry entry = entry("{\"tool\":\"ExecuteSql\",\"arguments\":{\"sql\":\"SELECT 1\"}}");

        assertThat(entry.toolName()).isEqualTo("ExecuteSql");
        assertThat(entry.arguments()).containsEntry("sql", "SELECT 1");
    }

    @Test
    void missingBrokenOrMisshapenCallReadsAsNull() {
        for (String toolCall : new String[] {null, "", "{not json", "[1,2]", "null",
                "{\"tool\":3,\"arguments\":\"x\"}", "{\"arguments\":{}}"}) {
            ToolHistoryEntry entry = entry(toolCall);
            assertThat(entry.toolName()).as(String.valueOf(toolCall)).isNull();
        }
        assertThat(entry("{\"tool\":\"ExecuteSql\",\"arguments\":\"x\"}").arguments()).isNull();
        assertThat(entry("{\"tool\":\"ExecuteSql\"}").arguments()).isNull();
    }

    @Test
    void accessorsAreNotPersistedAsFields() throws Exception {
        ToolHistoryEntry entry = new ToolHistoryEntry("r", "{\"tool\":\"ExecuteSql\",\"arguments\":{}}", "ok");

        Map<String, Object> persisted = JsonMappers.DEFAULT.readValue(
                JsonMappers.DEFAULT.writeValueAsString(entry), new TypeReference<>() {});

        assertThat(persisted).containsOnlyKeys("reasoning", "toolCall", "toolResponse");
    }

    private static ToolHistoryEntry entry(String toolCall) {
        return new ToolHistoryEntry(null, toolCall, null);
    }
}
