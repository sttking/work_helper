package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.agent.common.tool.ToolDispatcher;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.workspace.TokenEstimator;
import com.daquv.quvi.dto.tool.ToolCall;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.dbbrowse.AgentSqlService;
import com.daquv.quvi.service.workspace.ReadBudget;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — agent·MCP 의 ExecuteSql 이 DB(DB Proxy 가 실어 온 것 포함)에게 거부당하면, 그 거부 원문은 텍스트 로그에
 * 남지 않는다. DB 오류는 문장 조각과 조건 값을 되풀이하므로 실패 줄에는 원문 길이와 SQLState 만 남고, 원문은 tool 응답에만 간다.
 *
 * Rule: DM-I6
 */
@Isolated
class ExecuteSqlLogsNoDbRefusalTextTest {

    /** DB 가 오류 문구에 되풀이한 조건 값 — 로그 어디에도 나오면 안 된다. */
    private static final String FRAGMENT = "ZxqLee";
    private static final String RAW_ERROR = "syntax error at or near \"" + FRAGMENT + "\": WHERE name = '" + FRAGMENT + "'";

    private final Logger logger = (Logger) LoggerFactory.getLogger(ExecuteSqlHandler.class);
    private Level levelBefore;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        appender = new ListAppender<>();
        appender.start();
        levelBefore = logger.getLevel();
        logger.setLevel(Level.DEBUG);
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
        logger.setLevel(levelBefore);
    }

    @Test
    void aStatementTheDbRefusedLogsLengthAndSqlStateButNotItsText() throws Exception {
        IllegalStateException failure = new IllegalStateException(RAW_ERROR, new SQLException(RAW_ERROR, "42601"));

        JsonNode error = call(failure);

        assertThat(error.path("code").asText()).isEqualTo(ToolResponse.SQL_EXECUTION_ERROR);
        assertThat(error.path("message").asText()).contains(FRAGMENT);
        assertThat(lines()).anyMatch(line -> line.contains("chars=" + RAW_ERROR.length()) && line.contains("sqlState=42601"))
                .noneMatch(line -> line.contains(FRAGMENT));
    }

    @Test
    void aRefusalTheDbProxyCarriedIsNotLogged() throws Exception {
        String detail = "SQL 문법 오류입니다. (DB Proxy 응답: " + RAW_ERROR + ")";

        JsonNode error = call(new BusinessException(ExceptionMessage.PROXY_QUERY_FAILED, detail));

        assertThat(error.path("message").asText()).contains(FRAGMENT);
        assertThat(lines()).noneMatch(line -> line.contains(FRAGMENT));
    }

    private List<String> lines() {
        List<String> lines = new ArrayList<>();
        for (ILoggingEvent event : appender.list) {
            assertThat(event.getThrowableProxy()).isNull();
            lines.add(event.getFormattedMessage());
        }
        return lines;
    }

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
                .name("ExecuteSql").arguments(Map.of("sql", "SELECT name FROM orders WHERE name = 'x'")).build()));
        assertThat(response.path("success").asBoolean(true)).isFalse();
        return response.path("error");
    }
}
