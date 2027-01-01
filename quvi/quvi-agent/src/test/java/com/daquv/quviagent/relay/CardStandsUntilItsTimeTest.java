package com.daquv.quviagent.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiFunction;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.nativeloop.ScriptedLlm;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.runtime.compaction.ContextCompactor;
import com.daquv.quviagent.runtime.loop.LoopBudget;
import com.daquv.quviagent.runtime.loop.ToolSupervisor;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.subagent.DelegateTool;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;

/**
 * incident — a card said it could be answered for 30 minutes and was closed after 10 as rejected, though nobody had pressed
 * anything: the time limit of the tool call that waited for it had passed.
 *
 * Rule: QRG-I4
 */
class CardStandsUntilItsTimeTest {

    private static final Duration CARD = Duration.ofMillis(1500);
    private static final ToolSupervisor.Limits SHORTER = new ToolSupervisor.Limits(Duration.ofMillis(300), Duration.ofMillis(50));
    // Both limits of a subagent's run are shorter than the 1200 ms its card stands, and leave its own work room on a busy machine.
    private static final ToolSupervisor.Limits SHORTER_THAN_ITS_CARD = new ToolSupervisor.Limits(Duration.ofMillis(900), Duration.ofMillis(50));
    private static final int SECONDS_SHORTER_THAN_ITS_CARD = 1;

    private final List<Entry.Confirmation> cards = new CopyOnWriteArrayList<>();
    private final InMemoryConfirmationBroker broker = new InMemoryConfirmationBroker(Clock.systemUTC(),
            new RelaySettings(100_000, CARD, Duration.ofHours(1), Duration.ofMillis(20)), AuditLog.none());
    private final ToolGate gate = new ToolGate(McpClient.none(), "ada", "chat-1", broker, AuditLog.none(),
            RelaySettings.DEFAULT, Clock.systemUTC());
    private volatile long closedAt;
    private volatile Runnable whenAsked = () -> { };

    private void on(OrchestratorEvent event) {
        if (event instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.Confirmation card) {
            cards.add(card);
            new Thread(whenAsked).start();
        } else if (event instanceof OrchestratorEvent.EntryCompleted c && c.entry() instanceof Entry.Confirmation card) {
            closedAt = System.currentTimeMillis();
            cards.add(card);
        }
    }

    private String write(WorkflowControl control, String callId, Runnable work) {
        return gate.confirmThenWrite(control, callId, "write", List.of("Change it"), () -> {
            work.run();
            return "written";
        });
    }

    private ToolSupervisor.Outcome call(Runnable work) {
        WorkflowControl control = new WorkflowControl("w1", this::on);
        ToolCall call = ToolCall.builder().id("c1").name("write").arguments(Map.of()).build();
        return new ToolSupervisor(SHORTER).run(control, this::on, call, () -> write(control, "c1", work));
    }

    private void answerAfter(long ms, Decision decision) {
        whenAsked = () -> {
            sleep(ms);
            broker.decide(cards.get(0).id(), decision, "ada");
        };
    }

    @Test
    void anUnansweredCardClosesAtTheTimeItShowsAndIsNotCalledARejection() {
        ToolSupervisor.Outcome outcome = call(() -> { });

        assertThat(cards).extracting(Entry.Confirmation::state).containsExactly("waiting", "expired");
        assertThat(closedAt - cards.get(0).expiresAt()).isBetween(0L, 500L);
        assertThat(ToolResponse.errorCode(outcome.result())).isEqualTo(ToolResponse.CONFIRMATION_EXPIRED);
        assertThat(ToolResponse.errorMessage(outcome.result())).contains("did not reject");
    }

    @Test
    void anAnswerLaterThanTheCallsLimitStillCounts() {
        answerAfter(900, Decision.APPROVE);
        assertThat(call(() -> { }).result()).isEqualTo("written");
    }

    @Test
    void whatRunsAfterTheAnswerIsStillLimited() {
        answerAfter(600, Decision.APPROVE);
        assertThat(ToolResponse.errorCode(call(() -> sleep(20_000)).result())).isEqualTo(ToolResponse.TOOL_TIMEOUT);
    }

    /** Neither the limit of the call that started the subagent nor the subagent's own time runs while its card stands. */
    @Test
    void aSubagentsCardStandsUntilItsTimeToo() throws Exception {
        ToolHandler asksItself = handler((control, callId) -> write(control, callId, () -> { }));
        theFirstRunIsNotTimed(asksItself);
        answerAfter(1200, Decision.APPROVE);

        assertThat(delegated(SHORTER_THAN_ITS_CARD, SECONDS_SHORTER_THAN_ITS_CARD, asksItself)).contains("child saw: written");
    }

    /** The card a Group has asked before a built-in tool runs stands as long as the tool's own. */
    @Test
    void aCardAGroupAsksForInASubagentStandsUntilItsTimeToo() throws Exception {
        gate.rules(new ToolRules(Set.of(), Set.of("write")));
        ToolHandler asksNothing = handler((control, callId) -> "written");
        theFirstRunIsNotTimed(asksNothing);
        answerAfter(1200, Decision.APPROVE);

        assertThat(delegated(SHORTER_THAN_ITS_CARD, SECONDS_SHORTER_THAN_ITS_CARD, asksNothing)).contains("child saw: written");
        assertThat(cards).extracting(Entry.Confirmation::state).containsExactly("waiting", "approved", "done");
    }

    // A subagent's first run loads some 2,000 classes: 0.7 s on an idle machine, 6 s on a busy one. That has nothing to do with the card,
    // so neither the limit of the call nor the subagent's own time may end this run.
    private void theFirstRunIsNotTimed(ToolHandler writer) throws Exception {
        answerAfter(0, Decision.APPROVE);
        assertThat(delegated(ToolSupervisor.Limits.DEFAULT, 60, writer)).contains("child saw: written");
        cards.clear();
    }

    private String delegated(ToolSupervisor.Limits limits, int seconds, ToolHandler writer) throws Exception {
        ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, null, 1000)).thenTool("s1", "write", Map.of())
                .then(req -> LlmResponse.ofText("child saw: " + ScriptedLlm.toolResults(req).get(0), "raw"));
        ToolDefinition definition = ToolDefinition.builder().name("write").description("Writes.")
                .parameters(Map.of("type", "object", "properties", Map.of())).build();
        DelegateTool delegate = new DelegateTool(new DelegateTool.Config(() -> llm, new ContextCompactor(older -> "summary"),
                100_000, List.of(definition), List.of(writer), gate, "You are a subagent", LoopBudget.root(10, null), this::on, 1, seconds,
                limits, null, null));
        WorkflowControl control = new WorkflowControl("w1", this::on);
        ToolCall call = ToolCall.builder().id("d1").name(DelegateTool.NAME).arguments(Map.of("task", "write it")).build();
        return new ToolSupervisor(limits).run(control, this::on, call,
                () -> delegate.execute(control, "d1", DelegateTool.NAME, Map.of("task", "write it"))).result();
    }

    private static ToolHandler handler(BiFunction<WorkflowControl, String, String> write) {
        return new ToolHandler() {
            @Override
            public boolean canHandle(String toolName) {
                return "write".equals(toolName);
            }

            @Override
            public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
                return write.apply(control, toolCallId);
            }
        };
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
