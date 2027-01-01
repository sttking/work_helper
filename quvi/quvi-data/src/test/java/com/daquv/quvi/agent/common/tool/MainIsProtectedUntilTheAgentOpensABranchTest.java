package com.daquv.quvi.agent.common.tool;

import com.daquv.quvi.agent.tool.ToolState;
import com.daquv.quvi.service.tool.ToolHandler;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.dto.tool.ToolCall;
import com.daquv.quvi.service.audit.AuditLogService;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — agent 대화가 main 위에 있으면 Branch 에 쓰는 도구와 쓰는 카드 도구는 실행되지 않고 CreateBranch 를
 *          부르라는 거절을 받는다. agent 가 Branch 를 연 뒤에는 그 Branch 에 쓰고, 읽기는 main 위에서도 그대로 돈다.
 *          쓸 자리를 핸들러가 정하는 도구(Column Label)는 dispatcher 가 앞서 거절하지 않는다.
 *
 * Rule: SV-I27, AOP-I3
 */
class MainIsProtectedUntilTheAgentOpensABranchTest {

    private final List<String> ran = new ArrayList<>();

    private ToolDispatcher<AgentState> dispatcher() {
        ToolHandler<ToolState> any = new ToolHandler<>() {
            @Override public String execute(ToolState state, String toolName, Map<String, Object> arguments) {
                ran.add(toolName + "@" + state.getVersionId());
                return ToolResponse.success(Map.of());
            }
            @Override public boolean canHandle(String toolName) { return true; }
        };
        return new ToolDispatcher<>(List.of(any), mock(AuditLogService.class), ToolCallGate.ALLOW_ALL);
    }

    private static ToolCall call(String name) {
        return ToolCall.builder().name(name).arguments(Map.of()).build();
    }

    private static AgentState onMain(List<String> opened) {
        AgentState state = new AgentState();
        state.setVersionId(1L);
        state.setBranchOpener((name, description) -> { opened.add(name); return 2L; });
        return state;
    }

    @Test
    void writesAndWritingCardsOnMainAreRejected_readsRun() {
        List<String> opened = new ArrayList<>();
        AgentState state = onMain(opened);
        ToolDispatcher<AgentState> tools = dispatcher();

        String read = tools.executeTool(state, call("GetTableSchema"));
        String write = tools.executeTool(state, call("EditColumn"));
        String card = tools.executeTool(state, call("ReviewSuggestion"));

        assertThat(read).doesNotContain(ToolResponse.PRECONDITION_NOT_MET);
        assertThat(write).contains(ToolResponse.PRECONDITION_NOT_MET).contains("CreateBranch");
        assertThat(card).contains(ToolResponse.PRECONDITION_NOT_MET);
        assertThat(ran).containsExactly("GetTableSchema@1");
        assertThat(opened).isEmpty();
        assertThat(state.getVersionId()).isEqualTo(1L);
    }

    @Test
    void aToolWhoseTargetTheHandlerDecides_reachesTheHandlerOnMain() {
        List<String> opened = new ArrayList<>();
        AgentState state = onMain(opened);

        String result = dispatcher().executeTool(state, call("EditColumnLabel"));

        assertThat(result).doesNotContain(ToolResponse.PRECONDITION_NOT_MET);
        assertThat(ran).containsExactly("EditColumnLabel@1");
        assertThat(opened).isEmpty();
    }

    @Test
    void afterTheAgentOpensABranch_writesGoThere_andASecondOpenCreatesNothing() {
        List<String> opened = new ArrayList<>();
        AgentState state = onMain(opened);
        ToolDispatcher<AgentState> tools = dispatcher();

        assertThat(state.openBranch("fix-revenue", "why")).isEqualTo(2L);
        tools.executeTool(state, call("EditColumn"));

        assertThat(ran).containsExactly("EditColumn@2");
        assertThat(state.openBranch("another", "why")).isNull();
        assertThat(opened).containsExactly("fix-revenue");
    }

    @Test
    void aFailedOpenLeavesTheConversationOnProtectedMain() {
        AgentState state = new AgentState();
        state.setVersionId(1L);
        state.setBranchOpener((name, description) -> { throw new IllegalStateException("taken"); });

        try {
            state.openBranch("fix-revenue", "why");
        } catch (IllegalStateException expected) {
            // 이름이 겹친 것 — 대화는 main 에 남는다
        }

        assertThat(state.getVersionId()).isEqualTo(1L);
        assertThat(dispatcher().executeTool(state, call("EditColumn"))).contains(ToolResponse.PRECONDITION_NOT_MET);
    }
}
