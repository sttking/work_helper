package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.llm.dto.ToolChoice;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.runtime.loop.LoopBudget;
import com.daquv.quviagent.runtime.loop.LoopGuard;
import com.daquv.quviagent.runtime.loop.PersonSentence;
import com.daquv.quviagent.runtime.loop.RepeatedCallLimit;
import com.daquv.quviagent.runtime.loop.SteerMailbox;
import com.daquv.quviagent.runtime.loop.ToolLoop;
import com.daquv.quviagent.runtime.loop.ToolSupervisor;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.runtime.tool.Toolbox;

/**
 * Purpose: invariant — 자체 루프가 quvi Orchestrator 와 같이 끝난다: 반복 상한에 닿으면 `finalOnLimit`(기본 켬)일 때만 도구 없는 답을
 * 한 번 받고 그 강제 문구는 그 요청에만 실린다. 같은 호출의 되풀이는 경고 → 거절 → 멈춤이다. 강제한 호출이 도구를 불러도 실행하지
 * 않고 그 말이 답이며, 말이 없으면 일반 실패 문장과 오류 ID 로 끝난다 — 진단은 답 자리에 가지 않는다. 경고 선택지는 경고만 하고
 * 멈추지 않는다. 회차 상한이 없어도 도구 호출 상한이 호출을 막은 회차 뒤에 턴이 같은 길로 끝난다. 도구 하나의 성공은
 * 이름으로 루프를 끝내지 않는다. quvi-data 의 `OrchestratorLoopFinalAnswerTest`·`OrchestratorLoopGuardTest` 에서 옮긴 것이다.
 * (CLAUDE.md `Testing > Test purpose` — invariant)
 *
 * Rule: PL-I10b, PL-I10c, AGH-I36
 */
class ToolLoopGuardTest {

    private static final String WF = "wf-guard";
    private static final String ASK_DATA = "AskData";
    private static final String EXECUTE_SQL = "ExecuteSql";
    private static final String MAKE_DATA_RESPONSE = "MakeDataResponse";

    private final ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, null, 1_000));
    private final List<OrchestratorEvent> events = new CopyOnWriteArrayList<>();
    private final Map<String, AtomicInteger> runs = Map.of(ASK_DATA, new AtomicInteger(), EXECUTE_SQL,
            new AtomicInteger(), MAKE_DATA_RESPONSE, new AtomicInteger());
    private Function<Map<String, Object>, String> askData = args -> ToolResponse.success("answer to " + args.get("q"));
    private Function<Map<String, Object>, String> executeSql = args -> ToolResponse.error("SQL_EXECUTION_ERROR",
            "ORA-00942: table or view \"" + args.get("sql") + "\" does not exist");
    private Function<Map<String, Object>, String> makeDataResponse =
            args -> ToolResponse.success("[[data_response:dr_1]]");
    private List<LlmMessage> conversation = new ArrayList<>(List.of(LlmMessage.user("question")));

    private ToolLoop.Result run(int cap, LoopGuard guard) {
        return run(cap, guard, null);
    }

    private ToolLoop.Result run(int cap, LoopGuard guard, LoopBudget budget) {
        ToolLoop loop = new ToolLoop(() -> llm, null, 0, cap, null, ToolSupervisor.Limits.DEFAULT, null,
                RepeatedCallLimit.DEFAULT_CAP, guard);
        WorkflowControl control = new WorkflowControl(WF, events::add);
        control.attach();
        try {
            return loop.run(new ToolLoop.Run("system", conversation, toolbox(), new SteerMailbox(), control,
                    events::add, budget, null, "en", null));
        } finally {
            control.detach();
        }
    }

    private Toolbox toolbox() {
        ToolHandler handler = new ToolHandler() {
            @Override
            public boolean canHandle(String toolName) {
                return runs.containsKey(toolName);
            }

            @Override
            public String execute(WorkflowControl control, String toolCallId, String toolName,
                                  Map<String, Object> arguments) {
                runs.get(toolName).incrementAndGet();
                return switch (toolName) {
                    case ASK_DATA -> askData.apply(arguments);
                    case EXECUTE_SQL -> executeSql.apply(arguments);
                    default -> makeDataResponse.apply(arguments);
                };
            }
        };
        List<ToolDefinition> defs = runs.keySet().stream()
                .map(n -> ToolDefinition.builder().name(n).description(n).build()).toList();
        return new Toolbox(defs, List.of(handler));
    }

    private static Function<LlmRequest, LlmResponse> ask(String q) {
        return calls(call(ASK_DATA, Map.of("q", q)));
    }

    private static Function<LlmRequest, LlmResponse> sql(String table) {
        return calls(call(EXECUTE_SQL, Map.of("sql", "select * from " + table)));
    }

    private static Function<LlmRequest, LlmResponse> makeDataResponseCall() {
        return calls(call(MAKE_DATA_RESPONSE, Map.of("template", "total {table1['amount'].sum()}")));
    }

    private static ToolCall call(String name, Map<String, Object> args) {
        return ScriptedLlm.call(null, name, args);
    }

    private static Function<LlmRequest, LlmResponse> calls(ToolCall... calls) {
        return req -> LlmResponse.ofToolCalls(List.of(calls), null, "raw");
    }

    private static Function<LlmRequest, LlmResponse> callsSaying(String text, ToolCall... calls) {
        return req -> LlmResponse.ofToolCalls(List.of(calls), text, "raw");
    }

    private void script(Function<LlmRequest, LlmResponse>... steps) {
        for (Function<LlmRequest, LlmResponse> step : steps) {
            llm.then(step);
        }
    }

    private List<LlmRequest> sent() {
        return llm.requests;
    }

    private List<ToolChoice> toolChoices() {
        return sent().stream().map(LlmRequest::getToolChoice).toList();
    }

    private static String lastToolResult(LlmRequest request) {
        List<String> results = ScriptedLlm.toolResults(request);
        return results.isEmpty() ? "" : results.get(results.size() - 1);
    }

    private static LlmMessage lastMessage(LlmRequest request) {
        return request.getMessages().get(request.getMessages().size() - 1);
    }

    private boolean anyRequestMentions(String text) {
        return sent().stream().anyMatch(r -> mentions(r.getMessages(), text));
    }

    private static boolean mentions(List<LlmMessage> messages, String text) {
        return messages.stream().anyMatch(m -> m.getContent() != null && m.getContent().contains(text));
    }

    private List<String> answers() {
        return events.stream()
                .filter(e -> e instanceof OrchestratorEvent.EntryCompleted c && c.entry() instanceof Entry.AgentMessage)
                .map(e -> ((Entry.AgentMessage) ((OrchestratorEvent.EntryCompleted) e).entry()).text()).toList();
    }

    private String answer() {
        List<String> all = answers();
        return all.isEmpty() ? null : all.get(all.size() - 1);
    }

    // ── 모두 끔 ──────────────────────────────────────────────────────────

    @Test
    void allOff_aStallRunsToTheLoopCapWithNoWarningAndNoToolFreeCall() {
        LoopGuard belowTwo = new LoopGuard(1, 1, false);
        script(sql("C0"), sql("C1"), sql("C2"), sql("C3"), sql("C4"));

        ToolLoop.Result result = run(4, belowTwo);

        assertThat(belowTwo).isEqualTo(LoopGuard.OFF);
        assertThat(sent()).hasSize(4);
        assertThat(toolChoices()).doesNotContain(ToolChoice.NONE);
        assertThat(anyRequestMentions("WARN:")).isFalse();
        assertThat(anyRequestMentions(RepeatedCallLimit.LIMIT_NOTE)).isFalse();
        assertThat(runs.get(EXECUTE_SQL)).hasValue(4);
        assertThat(result.status()).isEqualTo(WorkflowStatus.FAILED);
        assertThat(answer()).as("일반 문장 + 오류 ID, 진단 원문이 아니다")
                .isEqualTo(PersonSentence.unexpectedFailure(WF, "en"));
        assertThat(result.error()).doesNotContain("iterations");
    }

    @Test
    void allOff_identicalCallsAreStillWarnedRefusedAndEndedAtTheRepeatedCallLimit() {
        script(ask("last month"), ask("last month"), ask("last month"), ask("last month"), ask("last month"));

        ToolLoop.Result result = run(8, LoopGuard.OFF);

        assertThat(sent()).hasSize(4);
        assertThat(lastToolResult(sent().get(1))).doesNotContain("WARN:");
        assertThat(lastToolResult(sent().get(2))).contains("WARN: do not send this call again")
                .contains("ends this turn with no answer for the user");
        assertThat(lastToolResult(sent().get(3))).contains(ToolResponse.REPEATED_CALL);
        assertThat(toolChoices()).doesNotContain(ToolChoice.NONE);
        assertThat(runs.get(ASK_DATA)).hasValue(2);
        assertThat(result.status()).isEqualTo(WorkflowStatus.FAILED);
        assertThat(answer()).isEqualTo(PersonSentence.unexpectedFailure(WF, "en"));
    }

    // ── 무진전 경고 ──────────────────────────────────────────────────────

    @Test
    void noProgress_theSameErrorForChangedArgumentsInARow_warnsAtK() {
        script(sql("PATIENT_INFO"), sql("PATIENT_MASTER"), req -> LlmResponse.ofText("no patient table", "raw"));

        ToolLoop.Result result = run(8, new LoopGuard(2, 0, false));

        assertThat(sent()).hasSize(3);
        assertThat(lastToolResult(sent().get(1))).doesNotContain("WARN:");
        assertThat(lastToolResult(sent().get(2))).startsWith("{\"success\":false")
                .contains("WARN: your last 2 calls to ExecuteSql");
        assertThat(toolChoices()).doesNotContain(ToolChoice.NONE);
        assertThat(result.status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(answer()).isEqualTo("no patient table");
    }

    @Test
    void noProgress_anotherToolInBetween_restartsTheCount() {
        script(sql("PATIENT_INFO"), ask("patients"), sql("PATIENT_MASTER"),
                req -> LlmResponse.ofText("not found", "raw"));

        run(8, new LoopGuard(2, 0, false));

        assertThat(sent()).hasSize(4);
        assertThat(anyRequestMentions("WARN:")).isFalse();
    }

    // ── 같은 도구 경고 ───────────────────────────────────────────────────

    @Test
    void sameTool_askDataWarnsEveryKCalls_evenThoughEveryAnswerDiffers() {
        script(ask("Jan"), ask("Feb"), ask("Mar"), ask("Apr"), req -> LlmResponse.ofText("monthly sales", "raw"));

        run(8, new LoopGuard(0, 2, false));

        assertThat(sent()).hasSize(5);
        assertThat(lastToolResult(sent().get(1))).doesNotContain("WARN:");
        assertThat(lastToolResult(sent().get(2))).contains("WARN: you have called AskData 2 times in this turn");
        assertThat(lastToolResult(sent().get(3))).doesNotContain("WARN:");
        assertThat(lastToolResult(sent().get(4))).contains("WARN: you have called AskData 4 times in this turn");
        assertThat(toolChoices()).doesNotContain(ToolChoice.NONE);
        assertThat(answer()).isEqualTo("monthly sales");
    }

    @Test
    void warningsOnlyWarn_howeverManyPileUp_noRequestGoesOutWithoutTools() {
        script(sql("C0"), sql("C1"), sql("C2"), sql("C3"), sql("C4"));

        ToolLoop.Result result = run(4, new LoopGuard(2, 2, false));

        assertThat(sent()).hasSize(4);
        assertThat(lastToolResult(sent().get(2))).contains("WARN:");
        assertThat(toolChoices()).doesNotContain(ToolChoice.NONE);
        assertThat(result.status()).isEqualTo(WorkflowStatus.FAILED);
        assertThat(answer()).isEqualTo(PersonSentence.unexpectedFailure(WF, "en"));
    }

    // ── 상한에서의 마지막 답 ─────────────────────────────────────────────

    @Test
    void finalOnLimit_theCallAtTheLoopCapHasNoTools_theNoteIsOnlyInThatRequest_andTheNextTurnStartsWithoutIt() {
        script(sql("PATIENT_INFO"), sql("PATIENT_MASTER"), sql("PATIENTS"), sql("PATIENT"),
                req -> LlmResponse.ofText("no patient table", "raw"));

        ToolLoop.Result result = run(4, LoopGuard.DEFAULT);

        assertThat(sent()).hasSize(5);
        assertThat(toolChoices().subList(0, 4)).doesNotContain(ToolChoice.NONE);
        LlmRequest forced = sent().get(4);
        assertThat(forced.getToolChoice()).isEqualTo(ToolChoice.NONE);
        assertThat(lastMessage(forced).getRole()).isEqualTo("user");
        assertThat(lastMessage(forced).getContent()).isEqualTo(RepeatedCallLimit.LIMIT_NOTE);
        assertThat(result.status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(answer()).isEqualTo("no patient table");
        assertThat(mentions(conversation, RepeatedCallLimit.LIMIT_NOTE)).isFalse();

        // 다음 턴 — 이 턴의 대화를 이어받아도 강제 문구는 없고, 새 진입은 도구를 쓸 수 있게 시작한다.
        conversation.add(LlmMessage.user("next"));
        script(req -> LlmResponse.ofText("next answer", "raw"));
        run(4, LoopGuard.DEFAULT);

        assertThat(sent()).hasSize(6);
        assertThat(sent().get(5).getToolChoice()).isNotEqualTo(ToolChoice.NONE);
        assertThat(mentions(sent().get(5).getMessages(), RepeatedCallLimit.LIMIT_NOTE)).isFalse();
        assertThat(answer()).isEqualTo("next answer");
    }

    @Test
    void finalOnLimit_aToolCalledAnywayIsNotRun_andTheReplyTextIsTheAnswer() {
        script(sql("PATIENT_INFO"), sql("PATIENT_MASTER"), sql("PATIENTS"),
                callsSaying("none of the three names was a table", call(EXECUTE_SQL, Map.of("sql", "x"))));

        ToolLoop.Result result = run(3, LoopGuard.DEFAULT);

        assertThat(sent()).hasSize(4);
        assertThat(sent().get(3).getToolChoice()).isEqualTo(ToolChoice.NONE);
        assertThat(runs.get(EXECUTE_SQL)).hasValue(3);
        assertThat(result.status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(answer()).isEqualTo("none of the three names was a table");
        LlmMessage last = conversation.get(conversation.size() - 1);
        assertThat(last.getRole()).isEqualTo("assistant");
        assertThat(last.getToolCalls() == null || last.getToolCalls().isEmpty()).isTrue();
    }

    @Test
    void finalOnLimit_aReplyWithOnlyToolCalls_isNotRun_andEndsWithTheGenericFailureMessage() {
        script(sql("PATIENT_INFO"), sql("PATIENT_MASTER"), sql("PATIENTS"), sql("PATIENT"));

        ToolLoop.Result result = run(3, LoopGuard.DEFAULT);

        assertThat(sent()).hasSize(4);
        assertThat(runs.get(EXECUTE_SQL)).hasValue(3);
        assertThat(result.status()).isEqualTo(WorkflowStatus.FAILED);
        assertThat(answer()).isEqualTo(PersonSentence.unexpectedFailure(WF, "en")).contains(WF);
    }

    @Test
    void atTheLoopCap_withoutFinalOnLimit_endsWithNoExtraCall() {
        script(sql("A"), sql("B"), sql("C"));

        ToolLoop.Result result = run(2, LoopGuard.OFF);

        assertThat(sent()).hasSize(2);
        assertThat(result.status()).isEqualTo(WorkflowStatus.FAILED);
        assertThat(answer()).isEqualTo(PersonSentence.unexpectedFailure(WF, "en"));
    }

    // ── 도구 호출 상한 ───────────────────────────────────────────────────

    @Test
    void theToolCallLimit_withNoIterationCap_takesTheToolsAwayForOneLastAnswer() {
        script(ask("Jan"), ask("Feb"), ask("Mar"), req -> LlmResponse.ofText("two months only", "raw"));

        ToolLoop.Result result = run(0, LoopGuard.DEFAULT, LoopBudget.root(2, null));

        assertThat(sent()).hasSize(4);
        assertThat(toolChoices().subList(0, 3)).doesNotContain(ToolChoice.NONE);
        assertThat(lastToolResult(sent().get(3))).contains(ToolResponse.BUDGET_EXHAUSTED);
        assertThat(sent().get(3).getToolChoice()).isEqualTo(ToolChoice.NONE);
        assertThat(lastMessage(sent().get(3)).getContent()).isEqualTo(RepeatedCallLimit.LIMIT_NOTE);
        assertThat(runs.get(ASK_DATA)).hasValue(2);
        assertThat(result.status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(answer()).isEqualTo("two months only");
    }

    @Test
    void theToolCallLimit_aModelThatKeepsCallingTools_endsTheTurn() {
        script(ask("Jan"), ask("Feb"), ask("Mar"), ask("Apr"), ask("May"));

        ToolLoop.Result result = run(0, LoopGuard.DEFAULT, LoopBudget.root(2, null));

        assertThat(sent()).hasSize(4);
        assertThat(runs.get(ASK_DATA)).hasValue(2);
        assertThat(result.status()).isEqualTo(WorkflowStatus.FAILED);
        assertThat(answer()).isEqualTo(PersonSentence.unexpectedFailure(WF, "en"));
    }

    @Test
    void theToolCallLimit_withoutFinalOnLimit_endsWithNoExtraCall() {
        script(ask("Jan"), ask("Feb"), ask("Mar"), ask("Apr"));

        ToolLoop.Result result = run(0, LoopGuard.OFF, LoopBudget.root(2, null));

        assertThat(sent()).hasSize(3);
        assertThat(toolChoices()).doesNotContain(ToolChoice.NONE);
        assertThat(result.status()).isEqualTo(WorkflowStatus.FAILED);
        assertThat(answer()).isEqualTo(PersonSentence.unexpectedFailure(WF, "en"));
    }

    @Test
    void aTurnThatUsesExactlyItsToolCallsKeepsItsToolsUntilOneIsRefused() {
        script(ask("Jan"), ask("Feb"), req -> LlmResponse.ofText("both months", "raw"));

        ToolLoop.Result result = run(0, LoopGuard.DEFAULT, LoopBudget.root(2, null));

        assertThat(toolChoices()).hasSize(3).doesNotContain(ToolChoice.NONE);
        assertThat(result.status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(answer()).isEqualTo("both months");
    }

    // A tool's success no longer ends the loop by its name — the model writes the answer when it is ready.
    @Test
    void aSuccessfulDataResponseForcesNoFinalAnswer() {
        script(ask("sales"), makeDataResponseCall(), req -> LlmResponse.ofText("sales are [[data_response:dr_1]]", "raw"));

        run(8, new LoopGuard(0, 0, true));

        assertThat(sent()).hasSize(3);
        assertThat(toolChoices()).doesNotContain(ToolChoice.NONE);
        assertThat(answer()).isEqualTo("sales are [[data_response:dr_1]]");
    }

    @Test
    void aCapOfZeroNeverEndsTheLoopAtALimit_theTurnRunsUntilTheModelAnswers() {
        @SuppressWarnings("unchecked")
        Function<LlmRequest, LlmResponse>[] steps = new Function[31];
        for (int i = 0; i < 30; i++) {
            steps[i] = sql("T" + i);
        }
        steps[30] = req -> LlmResponse.ofText("done", "raw");
        script(steps);

        ToolLoop.Result result = run(0, LoopGuard.DEFAULT);

        assertThat(sent()).hasSize(31);
        assertThat(result.status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(answer()).isEqualTo("done");
    }

    @Test
    void theProductDefaultHasNoIterationCapWithFinalOnLimitOnAndTheWarningsOff() {
        assertThat(NativeLoopSettings.DEFAULT.maxIterations()).isEqualTo(0);
        assertThat(NativeLoopSettings.DEFAULT.maxRepeatedFailures()).isEqualTo(3);
        assertThat(NativeLoopSettings.DEFAULT.loopGuard()).isEqualTo(new LoopGuard(0, 0, true));
    }
}
