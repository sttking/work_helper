package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.agent.common.AgentState;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** invariant: 데이터 표면 session 의 state 는 agent 의 것이 아니고, 한 표면의 state 는 다른 표면 session 에서 나오지 않는다. */
class McpSessionStateTest {

    @Test
    @DisplayName("데이터 표면 session 은 agent state 가 아닌 자기 state 를 들고, 번호는 session 마다 따로 매긴다")
    void dataSessionHoldsItsOwnState() {
        McpSession first = new McpSession("s1", McpSurface.DATA, "user1", 1L, 0L);
        McpSession second = new McpSession("s2", McpSurface.DATA, "user1", 1L, 0L);

        assertThat(first.dataState()).isInstanceOf(McpDataAgentState.class);
        assertThat(first.dataState()).isSameAs(first.dataState());
        assertThat(first.dataState().recordExecutedSql("SELECT 1")).isZero();
        assertThat(second.dataState().recordExecutedSql("SELECT 2")).isZero();
        assertThat(first.dataState().executedSqlAt(0)).isEqualTo("SELECT 1");
    }

    @Test
    @DisplayName("BOT session 은 agent state 를 들고, 다른 표면의 state 를 요청하면 터진다")
    void surfacesRefuseEachOthersState() {
        McpSession bot = new McpSession("b", McpSurface.BOT, "user1", 1L, 0L);
        McpSession data = new McpSession("d", McpSurface.DATA, "user1", 1L, 0L);

        assertThat(bot.botState()).isInstanceOf(AgentState.class);
        assertThatThrownBy(bot::dataState).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(data::botState).isInstanceOf(IllegalStateException.class);
    }
}
