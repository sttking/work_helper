package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import java.time.Clock;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.mcp.McpAnswer;
import com.daquv.quviagent.mcp.McpCallResult;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.runtime.compaction.ContextCompactor;
import com.daquv.quviagent.runtime.loop.LoopGuard;
import com.daquv.quviagent.runtime.loop.PersonSentence;
import com.daquv.quviagent.runtime.loop.RepeatedCallLimit;
import com.daquv.quviagent.runtime.loop.SteerMailbox;
import com.daquv.quviagent.runtime.loop.ToolLoop;
import com.daquv.quviagent.runtime.loop.ToolSupervisor;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.loop.WorkflowRecorder;
import com.daquv.quviagent.runtime.tool.CardToolHandler;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.runtime.tool.Toolbox;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Purpose: incident · invariant — 턴이 quvi Orchestrator 와 같이 끝난다.
 * <ul>
 *   <li>incident 2026-12-10 (#9860): 답의 표를 받은 뒤 마지막 LLM 응답이 재시도 뒤에도 비자 사람은 표 대신 일반 오류 문장만 받았다.
 *       받은 표가 있으면 그 표와 안내 한 줄로 턴을 마치고, 없으면 일반 실패 문장과 오류 ID 로 끝난다.</li>
 *   <li>사람이 해야 할 일(계정 연결)을 기다리는 도구는 그 안내를 답으로 턴을 끝낸다 — 모델에게 돌려주지 않는다.</li>
 *   <li>이어받은 대화의 마지막 실측 입력(모르면 글자 수)이 압축 임계를 넘으면 첫 LLM 호출 전에 접고, 이번 턴의 말은 접지 않는다.
 *       usage 를 주지 않는 provider 에서는 보낸 대화의 글자 수가 실측을 대신한다.</li>
 * </ul>
 * (CLAUDE.md `Testing > Test purpose` — incident, invariant)
 *
 * Rule: WS-I8, NR-I18
 */
class ToolLoopTurnEndTest {

    private static final String WF = "wf-end";
    private static final int BUDGET = 1_000;

    private final ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, null, 1_000));
    private final List<OrchestratorEvent> events = new CopyOnWriteArrayList<>();
    private final List<String> recorded = new CopyOnWriteArrayList<>();
    private final AtomicInteger summaries = new AtomicInteger();
    private final ContextCompactor compactor = new ContextCompactor(older -> {
        summaries.incrementAndGet();
        return "folded";
    });
    private String askDataResult = answerWithOneTable();
    private List<LlmMessage> conversation = new ArrayList<>(List.of(LlmMessage.user("question")));

    private static String answerWithOneTable() {
        return "{\"workflowId\":\"data-wf\",\"sqls\":[{\"index\":0,\"columns\":[\"month\",\"amount\"],\"rowCount\":1}]}";
    }

    private ToolLoop.Result run(ContextCompactor compactor, Integer carriedInputTokens) {
        ToolLoop loop = new ToolLoop(() -> llm, compactor, compactor == null ? 0 : BUDGET, 24, null,
                ToolSupervisor.Limits.DEFAULT, null, RepeatedCallLimit.DEFAULT_CAP, LoopGuard.DEFAULT);
        WorkflowControl control = new WorkflowControl(WF, events::add);
        WorkflowRecorder recorder = new WorkflowRecorder() {
            @Override
            public void message(LlmMessage message) {
            }

            @Override
            public void compaction(LlmMessage head, int keptTail) {
                recorded.add("mid-turn compaction keptTail=" + keptTail);
            }

            @Override
            public void compaction(LlmMessage head, LlmMessage ack, int keptTail) {
                recorded.add("compaction keptTail=" + keptTail);
            }

            @Override
            public void generation(Generation generation) {
            }
        };
        control.attach();
        try {
            return loop.run(new ToolLoop.Run("system", conversation, toolbox(), new SteerMailbox(), control,
                    events::add, null, recorder, "ko", carriedInputTokens));
        } finally {
            control.detach();
        }
    }

    private Toolbox toolbox() {
        ToolHandler handler = new ToolHandler() {
            @Override
            public boolean canHandle(String toolName) {
                return "LookUp".equals(toolName) || "SearchWeb".equals(toolName);
            }

            @Override
            public String execute(WorkflowControl control, String toolCallId, String toolName,
                                  Map<String, Object> arguments) {
                return "LookUp".equals(toolName) ? askDataResult
                        : ToolResponse.error(ToolResponse.USER_ACTION_REQUIRED,
                        "Connect your account first: https://accounts.example/link");
            }
        };
        return new Toolbox(List.of(ToolDefinition.builder().name("LookUp").description("d").build(),
                ToolDefinition.builder().name("SearchWeb").description("d").build()), List.of(handler));
    }

    private List<String> answers() {
        return events.stream()
                .filter(e -> e instanceof OrchestratorEvent.EntryCompleted c && c.entry() instanceof Entry.AgentMessage)
                .map(e -> ((Entry.AgentMessage) ((OrchestratorEvent.EntryCompleted) e).entry()).text()).toList();
    }

    private static LlmResponse empty() {
        return LlmResponse.ofText("", "raw");
    }

    // ── 빈 마지막 응답 ──────────────────────────────────────────────────

    @Test
    void aTurnThatHoldsAnAnswerTableEndsWithItAndOneLineInsteadOfTheErrorSentence() {
        llm.thenTool("c1", "LookUp", Map.of("q", "sales")).then(r -> empty()).then(r -> empty()).then(r -> empty());

        ToolLoop.Result result = run(null, null);

        assertThat(result.status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(answers()).containsExactly(PersonSentence.TABLES_WITHOUT_EXPLANATION.in("ko"));
        assertThat(conversation.get(conversation.size() - 1).getContent())
                .isEqualTo(PersonSentence.TABLES_WITHOUT_EXPLANATION.in("ko"));
    }

    @Test
    void aTurnWithNoAnswerTableFailsWithTheGenericSentenceAndItsErrorId() {
        askDataResult = ToolResponse.success("no table here");
        llm.thenTool("c1", "LookUp", Map.of("q", "sales")).then(r -> empty()).then(r -> empty()).then(r -> empty());

        ToolLoop.Result result = run(null, null);

        assertThat(result.status()).isEqualTo(WorkflowStatus.FAILED);
        assertThat(answers()).containsExactly(PersonSentence.unexpectedFailure(WF, "ko"));
    }

    // ── 데이터 카드 ─────────────────────────────────────────────────────

    @Test
    void aCardMadeInTheTurnStandsAtItsMarker_theScreenGetsItAndTheHistoryKeepsWhatThePersonSaw() {
        McpClient upstream = new McpClient() {
            @Override
            public List<McpToolSpec> listTools() {
                return List.of();
            }

            @Override
            public McpCallResult call(String toolName, Map<String, Object> args, McpAnswer answer) {
                ObjectNode card = JsonMappers.DEFAULT.createObjectNode().put("text", "Sales were 120.");
                return new McpCallResult.Done("{\"text\":\"Sales were 120.\"}", card);
            }
        };
        CardToolHandler data = new CardToolHandler(new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), AuditLog.none())
                .gate("owner-1", "conv-1", upstream), Set.of("FillSentence"), List.copyOf(conversation));
        llm.thenTool("c1", "FillSentence", Map.of("template", "Sales were {x}."))
                .thenText("[[data_response:dr_1]]\n\nSales were 120.\n\nThat is up from last month.");

        ToolLoop loop = new ToolLoop(() -> llm, null, 0, 24, null, ToolSupervisor.Limits.DEFAULT, null,
                RepeatedCallLimit.DEFAULT_CAP, LoopGuard.DEFAULT);
        WorkflowControl control = new WorkflowControl(WF, events::add);
        control.attach();
        try {
            loop.run(new ToolLoop.Run("system", conversation, new Toolbox(List.of(ToolDefinition.builder()
                    .name("FillSentence").description("d").build()), List.of(data)), new SteerMailbox(), control,
                    events::add, null, null, "en", null));
        } finally {
            control.detach();
        }

        List<Entry> completed = events.stream().filter(OrchestratorEvent.EntryCompleted.class::isInstance)
                .map(e -> ((OrchestratorEvent.EntryCompleted) e).entry())
                .filter(e -> e instanceof Entry.DataResponse || e instanceof Entry.AgentMessage).toList();
        assertThat(completed).hasSize(2);
        assertThat(completed.get(0)).isEqualTo(new Entry.DataResponse("dr_1", "Sales were 120.", null, null));
        assertThat(((Entry.AgentMessage) completed.get(1)).text())
                .isEqualTo("[[data_response:dr_1]]\n\nThat is up from last month.");
        assertThat(conversation.get(conversation.size() - 1).getContent())
                .isEqualTo("Sales were 120.\n\nThat is up from last month.");
    }

    // ── 사람이 해야 할 일 ───────────────────────────────────────────────

    @Test
    void aToolWaitingForThePersonToLinkAnAccountEndsTheTurnWithTheNoticeAsTheAnswer() {
        llm.thenTool("c1", "SearchWeb", Map.of("query", "news")).thenText("made up without the search");

        ToolLoop.Result result = run(null, null);

        assertThat(result.status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(llm.requests).hasSize(1);
        assertThat(answers()).containsExactly("Connect your account first: https://accounts.example/link");
        LlmMessage last = conversation.get(conversation.size() - 1);
        assertThat(last.getRole()).isEqualTo("assistant");
        assertThat(last.getContent()).isEqualTo("Connect your account first: https://accounts.example/link");
    }

    // ── 턴 시작의 압축 ──────────────────────────────────────────────────

    private void carry() {
        conversation = new ArrayList<>(List.of(LlmMessage.user("q1"), LlmMessage.assistant("a1"),
                LlmMessage.user("q2"), LlmMessage.assistant("a2"), LlmMessage.user("q3"), LlmMessage.assistant("a3"),
                LlmMessage.user("question")));
    }

    @Test
    void aCarriedConversationOverTheBudgetIsFoldedBeforeTheFirstCall_andThisTurnsQuestionIsKept() {
        carry();
        llm.thenText("answer");

        run(compactor, BUDGET + 1);

        assertThat(summaries).hasValue(1);
        List<LlmMessage> first = llm.requests.get(0).getMessages();
        // 앞 턴 하나(q1·a1)가 요약과 사람 말 원문으로 접히고 최근 두 턴과 이번 턴의 말은 그대로다.
        assertThat(first).extracting(LlmMessage::getContent).containsExactly(ContextCompactor.SUMMARY_HEAD + "folded"
                + ContextCompactor.USER_MESSAGES_MARKER + "q1",
                ContextCompactor.SUMMARY_ACK, "q2", "a2", "q3", "a3", "question");
        assertThat(recorded).containsExactly("compaction keptTail=5");
        assertThat(events).anyMatch(e -> e instanceof OrchestratorEvent.EntryCompleted c
                && c.entry() instanceof Entry.Compaction);
    }

    @Test
    void aCarriedConversationUnderTheBudgetStartsTheTurnAsItWas() {
        carry();
        llm.thenText("answer");

        run(compactor, BUDGET - 1);

        assertThat(summaries).hasValue(0);
        assertThat(llm.requests.get(0).getMessages()).hasSize(7);
    }

    @Test
    void aCarriedConversationWithoutMeasuredTokensIsSizedByItsCharacters() {
        carry();
        conversation.set(0, LlmMessage.user("가".repeat(BUDGET * 3)));
        llm.thenText("answer");

        run(compactor, null);

        assertThat(summaries).hasValue(1);
    }

    @Test
    void aShortCarriedConversationWithoutMeasuredTokensStartsTheTurnAsItWas() {
        carry();
        llm.thenText("answer");

        run(compactor, null);

        assertThat(summaries).hasValue(0);
    }

    @Test
    void theLastMeasuredInputIsHandedToTheNextTurn() {
        llm.then(r -> ScriptedLlm.withUsage(LlmResponse.ofText("answer", "raw"), 777));

        ToolLoop.Result result = run(null, null);

        assertThat(result.lastInputTokens()).isEqualTo(777);
    }

    @Test
    void aBudgetFoldThatJustRanWaitsOneRoundBeforeFoldingAgain() {
        carry();
        conversation.set(0, LlmMessage.user("가".repeat(BUDGET)));
        for (int i = 0; i < 4; i++) {
            llm.then(r -> ScriptedLlm.withUsage(LlmResponse.ofToolCalls(
                    List.of(ScriptedLlm.call("c", "LookUp", Map.of("q", "sales"))), null, "raw"), BUDGET * 2));
        }
        llm.thenText("answer");

        run(compactor, 1);

        // 매 라운드 접었다면 4번이다 — 한 번 접은 다음 라운드는 건너뛴다.
        assertThat(summaries.get()).isBetween(1, 2);
    }

    @Test
    void anUnreportedUsageIsMeasuredByTheCharactersSentAndFoldedBeforeTheNextRound() {
        carry();
        conversation.set(0, LlmMessage.user("가".repeat(BUDGET)));
        llm.thenTool("c1", "LookUp", Map.of("q", "sales")).thenText("answer");

        // 이어받은 입력은 작다고 실측됐다 — 턴 시작에는 접지 않고, usage 없는 첫 응답 뒤 보낸 글자 수로 접는다.
        run(compactor, 1);

        assertThat(summaries).hasValue(1);
        assertThat(llm.requests.get(0).getMessages()).hasSize(7);
        assertThat(llm.requests.get(1).getMessages().get(0).getContent())
                .startsWith(ContextCompactor.MID_TURN_SUMMARY_HEADER);
    }
}
