package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.runtime.loop.LoopGuard;
import com.daquv.quviagent.runtime.loop.RepeatedCallLimit;
import com.daquv.quviagent.runtime.loop.SteerMailbox;
import com.daquv.quviagent.runtime.loop.ToolLoop;
import com.daquv.quviagent.runtime.loop.ToolSupervisor;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.runtime.tool.Toolbox;
import com.daquv.quviagent.runtime.tool.UpdatePlanTool;

/**
 * Purpose: invariant — 결과에 읽을 것이 없는 호출(모든 단계를 닫는 UpdatePlan)과 같은 응답에 쓴 글은, 모델이 그 뒤 빈 응답으로 서도
 * 턴의 답으로 남는다 — 빈 응답을 다시 받다 실패하지 않는다. 데이터 도구와 함께 쓴 글("조회해 보겠습니다")과 계획을 세우거나 진행하며 쓴
 * 글은 일을 하기 전의 말이라 답이 아니다. 어느 호출이 그런지는 그 도구가 정한다. quvi-data 의
 * `OrchestratorAnswerWrittenWithToolCallsTest` 에서 옮긴 것이다.
 * (CLAUDE.md `Testing > Test purpose` — invariant)
 *
 * Rule: NR-I18
 */
class ToolLoopWrittenAnswerTest {

    private static final String WF = "wf-written";

    private final ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, null, 1_000));
    private final List<OrchestratorEvent> events = new CopyOnWriteArrayList<>();
    private final List<LlmMessage> conversation = new ArrayList<>(List.of(LlmMessage.user("report")));

    private ToolLoop.Result run() {
        ToolHandler lookup = new ToolHandler() {
            @Override
            public boolean canHandle(String toolName) {
                return "lookup".equals(toolName);
            }

            @Override
            public String execute(WorkflowControl control, String id, String tool, Map<String, Object> args) {
                return ToolResponse.success("rows");
            }
        };
        Toolbox toolbox = new Toolbox(List.of(UpdatePlanTool.definition(),
                ToolDefinition.builder().name("lookup").description("d").build()),
                List.of(new UpdatePlanTool(todos -> { }), lookup));
        WorkflowControl control = new WorkflowControl(WF, events::add);
        control.attach();
        try {
            return new ToolLoop(() -> llm, null, 0, 24, null, ToolSupervisor.Limits.DEFAULT, null,
                    RepeatedCallLimit.DEFAULT_CAP, LoopGuard.DEFAULT)
                    .run(new ToolLoop.Run("system", conversation, toolbox, new SteerMailbox(), control, events::add, null,
                            null, "en", null));
        } finally {
            control.detach();
        }
    }

    private static LlmResponse writing(String text, String tool, Map<String, Object> args) {
        return LlmResponse.ofToolCalls(List.of(ScriptedLlm.call(null, tool, args)), text, "raw");
    }

    private static Map<String, Object> plan(String... statuses) {
        List<Map<String, Object>> todos = new ArrayList<>();
        for (int i = 0; i < statuses.length; i++) {
            todos.add(Map.of("content", "step " + i, "status", statuses[i]));
        }
        return Map.of("todos", todos);
    }

    private static LlmResponse empty() {
        return LlmResponse.ofText("", "raw");
    }

    @Test
    void anAnswerWrittenBesideAClosingPlan_isTheAnswer_whenTheModelThenStopsEmpty() {
        llm.then(r -> writing("Revenue was 42.", "UpdatePlan", plan("completed", "completed"))).then(r -> empty());

        ToolLoop.Result result = run();

        assertThat(result.status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(llm.requests).as("the empty reply is not asked again").hasSize(2);
        assertThat(conversation.get(conversation.size() - 1).getRole()).isEqualTo("assistant");
        assertThat(conversation.get(conversation.size() - 1).getContent()).isEqualTo("Revenue was 42.");
    }

    @Test
    void textBesideADataCall_isNotAnAnswer_soAnEmptyStopFails() {
        llm.then(r -> writing("Let me look it up.", "lookup", Map.of("q", "a"))).then(r -> empty()).then(r -> empty())
                .then(r -> empty());

        ToolLoop.Result result = run();

        assertThat(result.status()).isEqualTo(WorkflowStatus.FAILED);
    }

    @Test
    void textBesideAPlanStillOpen_isTheWordsBeforeTheWork_notAnAnswer() {
        llm.then(r -> writing("I'll do it in three steps.", "UpdatePlan", plan("in_progress", "pending")))
                .then(r -> empty()).then(r -> empty()).then(r -> empty());

        assertThat(run().status()).isEqualTo(WorkflowStatus.FAILED);
    }

    @Test
    void textBesideAnEarlierClosingPlan_isDroppedOnceADataCallFollows() {
        llm.then(r -> writing("All done.", "UpdatePlan", plan("completed")))
                .then(r -> writing("One more check.", "lookup", Map.of("q", "b")))
                .then(r -> empty()).then(r -> empty()).then(r -> empty());

        assertThat(run().status()).isEqualTo(WorkflowStatus.FAILED);
    }

    @Test
    void aToolThatDoesNotSayItLeavesNothingToRead_isNeverTakenAsDoing() {
        Toolbox toolbox = new Toolbox(List.of(UpdatePlanTool.definition()),
                List.of(new UpdatePlanTool(todos -> { })));
        ToolCall closing = ScriptedLlm.call("1", "UpdatePlan", plan("completed"));
        ToolCall opening = ScriptedLlm.call("2", "UpdatePlan", plan("pending"));
        ToolCall unknown = ScriptedLlm.call("3", "Nope", Map.of());

        assertThat(toolbox.leavesNothingToRead(closing)).isTrue();
        assertThat(toolbox.leavesNothingToRead(opening)).isFalse();
        assertThat(toolbox.leavesNothingToRead(unknown)).isFalse();
    }
}
