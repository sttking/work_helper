package com.daquv.quvi.agent.common.tool;

import com.daquv.quvi.service.tool.ToolHandler;
import com.daquv.quvi.service.tool.ToolResponse;
import java.util.List;
import java.util.Map;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.dto.tool.ToolCall;
import com.daquv.quvi.service.audit.AuditLogService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Purpose: incident — 2026-10-29 (#2569) 모델이 응답을 읽고 고치는 tool 실패(없는 tool 이름, 핸들러의 인자 거절)가
 * ERROR 와 stack 으로 남아 평범한 자기 교정이 서버 결함처럼 ERROR 로그를 채웠다. 그런 실패는 stack 없는 WARN 이고,
 * 예상하지 못한 예외만 ERROR 와 stack 으로 남는다.
 */
// 옆 클래스가 Spring 컨텍스트를 띄우면 logback 이 다시 초기화되며 붙인 appender 가 떨어진다.
@Isolated
class ModelCorrectableToolFailureLogsAtWarnTest {

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;
    private AgentState state;

    @BeforeEach
    void setUp() {
        logger = (Logger) LoggerFactory.getLogger(ToolDispatcher.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        state = new AgentState();
        state.setWorkflowId("wf-1");
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    @Test
    void unknownToolIsAWarnWithoutStack() {
        ToolDispatcher<AgentState> dispatcher = dispatcher(new Throwing(null));

        String response = dispatcher.executeTool(state, call("NoSuchTool"));

        assertThat(ToolResponse.errorReason(response)).contains("Unknown tool");
        assertThat(failureLines()).singleElement().satisfies(line -> {
            assertThat(line.getLevel()).isEqualTo(Level.WARN);
            assertThat(line.getThrowableProxy()).isNull();
        });
    }

    @Test
    void argumentRejectedByTheHandlerIsAWarnWithoutStack() {
        ToolDispatcher<AgentState> dispatcher =
                dispatcher(new Throwing(new IllegalArgumentException("limit must be positive")));

        String response = dispatcher.executeTool(state, call("Throwing"));

        assertThat(ToolResponse.errorReason(response)).contains("limit must be positive");
        assertThat(failureLines()).singleElement().satisfies(line -> {
            assertThat(line.getLevel()).isEqualTo(Level.WARN);
            assertThat(line.getThrowableProxy()).isNull();
        });
    }

    @Test
    void unexpectedFailureStaysAnErrorWithStack() {
        ToolDispatcher<AgentState> dispatcher =
                dispatcher(new Throwing(new IllegalStateException("pool closed")));

        String response = dispatcher.executeTool(state, call("Throwing"));

        assertThat(ToolResponse.errorReason(response)).contains("pool closed");
        assertThat(failureLines()).singleElement().satisfies(line -> {
            assertThat(line.getLevel()).isEqualTo(Level.ERROR);
            assertThat(line.getThrowableProxy()).isNotNull();
        });
    }

    private List<ILoggingEvent> failureLines() {
        return appender.list.stream().filter(line -> line.getLevel().isGreaterOrEqual(Level.WARN)).toList();
    }

    private static ToolDispatcher<AgentState> dispatcher(ToolHandler<AgentState> handler) {
        return new ToolDispatcher<>(List.of(handler), mock(AuditLogService.class), ToolCallGate.ALLOW_ALL);
    }

    private static ToolCall call(String name) {
        return ToolCall.builder().id("tc-1").name(name).arguments(Map.of()).build();
    }

    private record Throwing(RuntimeException failure) implements ToolHandler<AgentState> {

        @Override
        public boolean canHandle(String toolName) {
            return "Throwing".equals(toolName);
        }

        @Override
        public String execute(AgentState state, String toolName, Map<String, Object> arguments) {
            throw failure;
        }
    }
}
