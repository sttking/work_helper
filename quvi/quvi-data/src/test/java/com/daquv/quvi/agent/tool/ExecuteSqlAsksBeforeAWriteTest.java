package com.daquv.quvi.agent.tool;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.service.workspace.TokenEstimator;
import com.daquv.quvi.service.dbbrowse.AgentSqlService;
import com.daquv.quvi.service.dbbrowse.AgentWriteService;
import com.daquv.quvi.service.workspace.ReadBudget;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — the agent's ExecuteSql puts a statement that is not read-only to a person in the confirmation
 * card's one shape — not applied, confirmation required, its targets, and a card carrying ExecuteSql with the call's own
 * arguments — where the write breakdown and its summary stand in for the impact groups; it never takes the read path
 * (no Federation split, no keep). A turn with no screen for cards cannot ask, nor can an operator MCP surface call
 * from a client without form elicitation — its write is refused, never asked — and only a person's press on the card
 * runs the write. The write's line is the Write line alone: the dispatcher leaves no second line for the call.
 *
 * Rule: MSF-C16, SX-C6, AU-C9
 */
class ExecuteSqlAsksBeforeAWriteTest {

    private static final String DELETE = "DELETE FROM orders WHERE status = 'open'";
    private static final DbSource SOURCE = DbSource.builder().id(1L).build();

    private final AgentSqlService agentSql = mock(AgentSqlService.class);
    private final AgentWriteService writes = mock(AgentWriteService.class);
    private final AgentWriteService.Write write = new AgentWriteService.Write(SOURCE, "op", null, DELETE, null,
            2, "Only read-only queries are allowed. Found: DELETE", null, null, false);
    private final ExecuteSqlHandler handler = new ExecuteSqlHandler(agentSql, userId -> SOURCE,
            new ReadBudget(1024, TokenEstimator.fixed(1)), writes);

    ExecuteSqlAsksBeforeAWriteTest() {
        when(writes.recognize(any(), anyString(), any(), eq(DELETE))).thenReturn(Optional.of(write));
        when(writes.respond(eq(write), eq(AgentWriteService.Mode.ASK), anyString(), any())).thenReturn(
                new AgentWriteService.Response(null, "Not run yet.", new AgentWriteService.Ask(
                        Map.of("statements", List.of(Map.of("action", "DELETE")), "partial", false),
                        List.of("orders"), null), null));
        when(writes.respond(eq(write), eq(AgentWriteService.Mode.NO_ONE_TO_ASK), anyString(), any())).thenReturn(
                new AgentWriteService.Response(AgentWriteService.Refusal.NO_ONE_TO_ASK, "Not run — nobody to ask.",
                        null, null));
        when(writes.respond(eq(write), eq(AgentWriteService.Mode.APPROVED), anyString(), any())).thenReturn(
                new AgentWriteService.Response(null, "Approved and run.", null,
                        new SqlExecutor.WriteRun(List.of(3L), -1, null)));
    }

    private static AgentState state() {
        AgentState state = new AgentState();
        state.setUserId("op");
        state.setVersionId(7L);
        return state;
    }

    private JsonNode call(AgentState state) throws Exception {
        return JsonMappers.DEFAULT.readTree(whenSuccess("ExecuteSql", handler.execute(state, "ExecuteSql", Map.of("sql", DELETE))));
    }

    @Test
    void aWriteIsAskedInTheCardShapeWithItsBreakdownInPlaceOfImpact() throws Exception {
        JsonNode response = call(state());

        JsonNode data = response.path("data");
        assertThat(response.path("success").asBoolean()).isTrue();
        assertThat(data.path("applied").asBoolean()).isFalse();
        assertThat(data.path("confirmRequired").asBoolean()).isTrue();
        assertThat(data.path("targets").get(0).asText()).isEqualTo("orders");
        assertThat(data.path("writeBreakdown").path("statements").get(0).path("action").asText()).isEqualTo("DELETE");
        assertThat(data.has("impact")).isFalse();
        assertThat(data.path("card").path("tool").asText()).isEqualTo("ExecuteSql");
        assertThat(data.path("card").path("versionId").asLong()).isEqualTo(7L);
        assertThat(data.path("card").path("arguments").path("sql").asText()).isEqualTo(DELETE);
        assertThat(handler.recordedElsewhere("ExecuteSql", response.toString())).isTrue();
        verify(agentSql, never()).read(any(), anyInt(), anyInt(), anyBoolean());
    }

    @Test
    void aTurnWithNoScreenForCardsCannotAsk() throws Exception {
        AgentState state = state();
        state.agentContext().setWorkflowType(WorkflowType.BOT_TRIGGER);

        JsonNode response = call(state);

        assertThat(response.path("success").asBoolean()).isFalse();
        assertThat(response.path("error").path("message").asText()).contains("nobody to ask");
    }

    @Test
    void anOperatorSurfaceCallFromAClientThatCannotAskIsRefusedNotAsked() throws Exception {
        AgentState state = state();
        state.setViaMcp(true);
        state.setMcpClientCanAsk(false);

        JsonNode response = call(state);

        assertThat(response.path("success").asBoolean()).isFalse();
        assertThat(response.path("error").path("message").asText()).contains("nobody to ask");
        verify(writes, never()).respond(eq(write), eq(AgentWriteService.Mode.ASK), anyString(), any());
    }

    @Test
    void anOperatorSurfaceCallFromAClientWithFormElicitationIsAsked() throws Exception {
        AgentState state = state();
        state.setViaMcp(true);
        state.setMcpClientCanAsk(true);

        JsonNode response = call(state);

        assertThat(response.path("data").path("confirmRequired").asBoolean()).isTrue();
    }

    @Test
    void onlyThePressOnTheCardRunsIt() throws Exception {
        AgentState pressed = state();
        pressed.setConfirmCardApply(true);

        JsonNode response = call(pressed);

        assertThat(response.path("data").path("applied").asBoolean()).isTrue();
        assertThat(response.path("data").path("statements").get(0).path("rowsChanged").asLong()).isEqualTo(3L);
    }

    @Test
    void aReadTakesTheReadPathAndLeavesTheDispatchersLine() throws Exception {
        when(writes.recognize(any(), anyString(), any(), eq("SELECT 1"))).thenReturn(Optional.empty());
        when(agentSql.read(any(), anyInt(), anyInt(), anyBoolean())).thenThrow(new IllegalStateException("read"));

        try {
            whenSuccess("ExecuteSql", handler.execute(state(), "ExecuteSql", Map.of("sql", "SELECT 1")));
        } catch (IllegalStateException expected) {
            // 읽기 길에 닿았다 — 이 시험은 그것만 본다.
        }

        assertThat(handler.recordedElsewhere("ExecuteSql", "{}")).isFalse();
    }
}
