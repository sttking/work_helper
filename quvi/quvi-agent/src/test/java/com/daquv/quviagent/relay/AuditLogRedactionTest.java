package com.daquv.quviagent.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.mcp.Elicitation;
import com.daquv.quviagent.mcp.McpAnswer;
import com.daquv.quviagent.mcp.McpCallResult;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.mcp.McpToolSpec;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;

/**
 * invariant — 감사와 로그에는 도구 인자·결과의 원문(고객 데이터)이 없다. 호출·확인·승인·결과가 한 줄씩 남되 글 값은 크기와 코드뿐이다.
 */
@Isolated
class AuditLogRedactionTest {

    private static final String ARG = "ARG-SECRET-91c2";
    private static final String RESULT = "RESULT-SECRET-5d70";
    private static final String DECLARED = "DECLARED-SECRET-b8e4";
    private static final String NOTE = "NOTE-SECRET-02aa";

    private final List<ILoggingEvent> events = new CopyOnWriteArrayList<>();
    private final AppenderBase<ILoggingEvent> appender = new AppenderBase<>() {
        @Override
        protected void append(ILoggingEvent eventObject) {
            events.add(eventObject);
        }
    };
    private Logger root;
    private Level before;

    @BeforeEach
    void capture() {
        root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        before = root.getLevel();
        root.setLevel(Level.ALL);
        appender.start();
        root.addAppender(appender);
    }

    @AfterEach
    void release() {
        root.detachAppender(appender);
        appender.stop();
        root.setLevel(before);
    }

    /** 첫 호출은 확인을 요구하고, 승인한 답이 오면 결과를 낸다. */
    private static final class Writer implements McpClient {
        @Override
        public List<McpToolSpec> listTools() {
            return List.of();
        }

        @Override
        public McpCallResult call(String toolName, Map<String, Object> arguments, McpAnswer answer) {
            if (answer == null) {
                return new McpCallResult.InputRequired("decision", new Elicitation(Elicitation.FORM, DECLARED,
                        Map.of("type", "object", "properties", Map.of("choice",
                                Map.of("type", "string", "enum", List.of("approve", "decline"))),
                                "required", List.of("choice"))), "qd1.state");
            }
            return new McpCallResult.Done(RESULT);
        }
    }

    @Test
    void noLoggerWritesTheArgumentsTheResultOrTheDeclaredText() throws Exception {
        TestClock clock = new TestClock(Instant.parse("2026-12-14T00:00:00Z"));
        Relay relay = new Relay(RelaySettings.DEFAULT, clock, new LoggingAuditLog());
        ToolGate gate = relay.gate("owner-1", "conv-1", new Writer());
        GateWorkflow workflow = new GateWorkflow() {
            @Override
            public String workflowId() {
                return "turn-1";
            }

            @Override
            public boolean isCancelled() {
                return false;
            }

            @Override
            public void emit(OrchestratorEvent event) {
                if (event instanceof OrchestratorEvent.EntryStarted s
                        && s.entry() instanceof com.daquv.quviagent.adapter.event.Entry.Confirmation c) {
                    relay.decide(c.id(), Decision.APPROVE, "owner-1");
                }
            }

            @Override
            public String modelNote(String toolCallId) {
                return NOTE;
            }
        };

        String result = gate.call(workflow, "call-1", "write_rows", Map.of("sql", ARG));
        assertThat(result).isEqualTo(RESULT);

        List<String> lines = events.stream().map(ILoggingEvent::getFormattedMessage).toList();
        assertThat(lines).anyMatch(l -> l.contains("audit action=TOOL_CALL") && l.contains("tool=write_rows"));
        assertThat(lines).anyMatch(l -> l.contains("audit action=CONFIRMATION_REQUESTED"));
        assertThat(lines).anyMatch(l -> l.contains("audit action=CONFIRMATION_APPROVED"));
        assertThat(lines).anyMatch(l -> l.contains("audit action=TOOL_RESULT") && l.contains("code=OK"));
        assertThat(String.join("\n", lines)).doesNotContain(ARG).doesNotContain(RESULT).doesNotContain(DECLARED)
                .doesNotContain(NOTE);
    }
}
