package com.daquv.quviagent.runtime.tool;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.support.JsonMappers;

/**
 * invariant — UpdatePlan 은 목록을 통째로 바꿔 쓰고, 단계는 한 번에 하나만 진행 중일 수 있으며, 거절한 목록은 남기지 않는다. 남은
 * 목록은 이력의 마지막 받아들여진 호출에서 되살아나 다음 턴의 지시에 실린다 — 다 끝난 목록도 실린다.
 */
class UpdatePlanToolTest {

    private final List<OrchestratorEvent> events = new ArrayList<>();
    private final List<List<Entry.Todo>> kept = new ArrayList<>();
    private final WorkflowControl control = new WorkflowControl("wf-1", events::add);

    private static Map<String, Object> todo(String content, String status) {
        return Map.of("content", content, "status", status);
    }

    private Map<?, ?> call(List<Map<String, Object>> todos) throws Exception {
        return call(Map.of("todos", todos));
    }

    private Map<?, ?> call(Map<String, Object> args) throws Exception {
        String result = new UpdatePlanTool(kept::add).execute(control, "c", UpdatePlanTool.NAME, args);
        return JsonMappers.DEFAULT.readValue(result, Map.class);
    }

    private List<Entry.Plan> plans() {
        return events.stream().filter(e -> e instanceof OrchestratorEvent.EntryCompleted c && c.entry() instanceof Entry.Plan)
                .map(e -> (Entry.Plan) ((OrchestratorEvent.EntryCompleted) e).entry()).toList();
    }

    @Test
    void theAcceptedListIsKeptAndCountedByStatus_andTheNextTurnSeesIt() throws Exception {
        Map<?, ?> r = call(List.of(todo("월별 매출 조회", "completed"), todo("양식에 채우기", "in_progress"),
                todo("요약 쓰기", "pending")));

        assertThat(r.get("success")).isEqualTo(true);
        Map<?, ?> data = (Map<?, ?>) r.get("data");
        assertThat(data.get("completed")).isEqualTo(1);
        assertThat(data.get("inProgress")).isEqualTo(1);
        assertThat(data.get("pending")).isEqualTo(1);
        assertThat(kept).singleElement().satisfies(l -> assertThat(l).extracting(Entry.Todo::content)
                .containsExactly("월별 매출 조회", "양식에 채우기", "요약 쓰기"));

        String block = UpdatePlanTool.carried(List.of(new Entry.Todo("양식에 채우기", "in_progress")));
        assertThat(block).contains("- [in progress] 양식에 채우기").contains("UpdatePlan");
        assertThat(UpdatePlanTool.carried(null)).isNull();
        assertThat(UpdatePlanTool.carried(List.of())).isNull();
    }

    @Test
    void aListWhoseStepsAreAllDoneIsStillCarried_soFinishedStepsAreNotRedone() {
        assertThat(UpdatePlanTool.carried(List.of(new Entry.Todo("a", "completed")))).contains("- [done] a");
    }

    @Test
    void theListIsReplacedWhole_notMerged() throws Exception {
        call(List.of(todo("a", "pending"), todo("b", "pending")));

        call(List.of(todo("c", "in_progress")));

        assertThat(kept.get(kept.size() - 1)).extracting(Entry.Todo::content).containsExactly("c");
        assertThat(plans()).hasSize(2).allSatisfy(p -> assertThat(p.id()).isEqualTo("plan-wf-1"));
        assertThat(plans().get(1).todos()).extracting(Entry.Todo::content).containsExactly("c");
    }

    @Test
    void onlyOneStepIsInProgress_andBadInputIsRefusedWithoutWriting() throws Exception {
        Map<?, ?> two = call(List.of(todo("a", "in_progress"), todo("b", "in_progress")));
        Map<?, ?> badStatus = call(List.of(todo("a", "done")));
        Map<?, ?> empty = call(Map.of());

        assertThat(two.get("success")).isEqualTo(false);
        assertThat(badStatus.get("success")).isEqualTo(false);
        assertThat(String.valueOf(badStatus)).contains("pending, in_progress, completed");
        assertThat(empty.get("success")).isEqualTo(false);
        assertThat(kept).isEmpty();
        assertThat(plans()).isEmpty();
    }

    @Test
    void theRestoredPlanIsTheLastAcceptedCall_aRefusedOneIsPassedOver() {
        ToolCall accepted = ToolCall.builder().id("p1").name(UpdatePlanTool.NAME)
                .arguments(Map.of("todos", List.of(todo("a", "in_progress")))).build();
        ToolCall refused = ToolCall.builder().id("p2").name(UpdatePlanTool.NAME)
                .arguments(Map.of("todos", List.of(todo("b", "in_progress"), todo("c", "in_progress")))).build();
        List<LlmMessage> history = List.of(
                LlmMessage.assistantWithToolCalls(List.of(accepted)),
                LlmMessage.toolResult("p1", ToolResponse.success(Map.of("steps", 1))),
                LlmMessage.assistantWithToolCalls(List.of(refused)),
                LlmMessage.toolResult("p2", ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "x")));

        assertThat(UpdatePlanTool.lastIn(history)).extracting(Entry.Todo::content).containsExactly("a");
        assertThat(UpdatePlanTool.lastIn(List.of(LlmMessage.user("hi")))).isNull();
    }
}
