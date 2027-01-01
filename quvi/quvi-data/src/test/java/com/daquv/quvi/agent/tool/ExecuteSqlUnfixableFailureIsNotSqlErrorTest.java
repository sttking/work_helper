package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.agent.common.tool.ToolDispatcher;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.nl2sql.tool.DbSourceFailure;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.workspace.TokenEstimator;
import com.daquv.quvi.dto.tool.ToolCall;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.dbbrowse.AgentSqlService;
import com.daquv.quvi.service.federation.FederationQueryExecutor.FederationException;
import com.daquv.quvi.service.workspace.ReadBudget;
import com.daquv.quvi.service.sql.ExecuteAsRefusedException;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — agent·MCP 의 ExecuteSql 은 문장을 고쳐서는 풀리지 않는 실패를 SQL 오류로 답하지 않는다. DB 에 닿지 못한
 * 실패는 질의 agent 와 같은 연결 code 와 정해진 문구로(드라이버 원문 없이), server 쪽 업무 예외와 그 밖의 예외는 INTERNAL_ERROR
 * 로, Execute as subject 의 전환 거절은 질의 agent 와 같은 자기 code 로 답하고, SQL_EXECUTION_ERROR 는 DB 가 문장을 거절한 실패에만
 * 남는다.
 *
 * Rule: MSF-C12
 */
class ExecuteSqlUnfixableFailureIsNotSqlErrorTest {

    private static final String DRIVER_TEXT = "Connection to db.internal:5432 refused";

    @Test
    void aConnectionFailureAnswersTheConnectionCodeWithoutTheDriverText() throws Exception {
        JsonNode error = call(new IllegalStateException(DRIVER_TEXT, new SQLException(DRIVER_TEXT, "08001")));

        assertThat(error.path("code").asText()).isEqualTo(ToolResponse.DB_CONNECTION_FAILED);
        assertThat(error.path("message").asText())
                .isEqualTo(DbSourceFailure.notice(ToolResponse.DB_CONNECTION_FAILED, null))
                .doesNotContain("db.internal");
    }

    @Test
    void anInactiveDbSourceAnswersTheInactiveCode() throws Exception {
        JsonNode error = call(new BusinessException(ExceptionMessage.DB_CONNECTION_INACTIVE));

        assertThat(error.path("code").asText()).isEqualTo(ToolResponse.DB_CONNECTION_INACTIVE);
    }

    // pool 대기 시간 초과는 SQLSTATE 없이 올 때가 있다.
    @Test
    void aPoolTimeoutWithoutSqlStateIsAConnectionFailure() throws Exception {
        JsonNode error = call(new IllegalStateException("pool",
                new SQLTransientConnectionException("Connection is not available, request timed out")));

        assertThat(error.path("code").asText()).isEqualTo(ToolResponse.DB_CONNECTION_FAILED);
    }

    // 보관(load)의 추출 실패는 거절로 접혀 온다 — 그 원인이 연결 실패면 거절의 SQL 오류 code 보다 연결 code 가 앞선다.
    @Test
    void aLoadWhoseExtractionCouldNotConnectAnswersTheConnectionCode() throws Exception {
        FederationException extraction = new FederationException(FederationException.Kind.EXTRACTION_FAILED,
                DRIVER_TEXT, new SQLException(DRIVER_TEXT, "08006"));

        JsonNode error = call(new AgentSqlService.Refusal(ToolResponse.SQL_EXECUTION_ERROR, DRIVER_TEXT, extraction));

        assertThat(error.path("code").asText()).isEqualTo(ToolResponse.DB_CONNECTION_FAILED);
        assertThat(error.path("message").asText()).doesNotContain("db.internal");
    }

    // 전환 거절도 원인에 DB 오류를 싣는다 — 문장 거절로 읽으면 같은 연결의 같은 실패가 질의 agent 와 다르게 읽힌다.
    @Test
    void anExecuteAsRefusalAnswersItsOwnCodeWithTheReason() throws Exception {
        ExecuteAsRefusedException refused = new ExecuteAsRefusedException("실행 주체 'r_op' 로 전환하지 못해 실행하지 않았습니다",
                new SQLException("permission denied to set role", "42501"));
        FederationException extraction = new FederationException(FederationException.Kind.EXTRACTION_FAILED,
                refused.getMessage(), refused);

        JsonNode single = call(refused);
        JsonNode load = call(new AgentSqlService.Refusal(ToolResponse.SQL_EXECUTION_ERROR, refused.getMessage(),
                extraction));

        for (JsonNode error : List.of(single, load)) {
            assertThat(error.path("code").asText()).isEqualTo(ToolResponse.EXECUTE_AS_REFUSED);
            assertThat(error.path("message").asText()).contains("전환하지 못해");
        }
    }

    @Test
    void aServerSideBusinessExceptionIsAnInternalError() throws Exception {
        JsonNode error = call(new BusinessException(ExceptionMessage.INTERNAL_ERROR, "result handling failed"));

        assertThat(error.path("code").asText()).isEqualTo(ToolResponse.INTERNAL_ERROR);
    }

    @Test
    void anUnexpectedExceptionIsAnInternalError() throws Exception {
        JsonNode error = call(new IllegalStateException("substrate closed"));

        assertThat(error.path("code").asText()).isEqualTo(ToolResponse.INTERNAL_ERROR);
    }

    @Test
    void aStatementTheDbRejectedStaysAnSqlError() throws Exception {
        JsonNode raw = call(new IllegalStateException("query failed",
                new SQLException("syntax error at or near \"FORM\"", "42601")));
        JsonNode wrapped = call(new BusinessException(ExceptionMessage.SQL_EXECUTION_FAILED, "syntax error"));

        assertThat(raw.path("code").asText()).isEqualTo(ToolResponse.SQL_EXECUTION_ERROR);
        assertThat(wrapped.path("code").asText()).isEqualTo(ToolResponse.SQL_EXECUTION_ERROR);
    }

    // dispatcher 를 지나게 부른다 — 모델이 받는 것은 핸들러가 던진 것이 아니라 dispatcher 가 돌려준 응답이다.
    private static JsonNode call(RuntimeException failure) throws Exception {
        AgentSqlService agentSql = mock(AgentSqlService.class);
        when(agentSql.read(any(), anyInt(), anyInt(), anyBoolean())).thenThrow(failure);
        ExecuteSqlHandler handler = new ExecuteSqlHandler(agentSql,
                userId -> DbSource.builder().id(1L).build(), new ReadBudget(1024, TokenEstimator.fixed(1)));
        ToolDispatcher<ExecuteSqlState> dispatcher =
                new ToolDispatcher<>(List.of(handler), mock(AuditLogService.class), ToolCallGate.ALLOW_ALL);
        AgentState state = new AgentState();
        state.setUserId("op");

        JsonNode response = JsonMappers.DEFAULT.readTree(dispatcher.executeTool(state, ToolCall.builder().id("tc-1")
                .name("ExecuteSql").arguments(Map.of("sql", "SELECT name FROM orders")).build()));
        assertThat(response.path("success").asBoolean(true)).isFalse();
        return response.path("error");
    }
}
