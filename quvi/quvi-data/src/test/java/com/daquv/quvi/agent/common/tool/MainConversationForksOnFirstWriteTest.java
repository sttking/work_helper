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
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — MCP 정방향처럼 Branch 를 agent 에게 맡기지 않는 표면에서, main 위에서 시작한 대화는 Branch 에 쓰는
 *          도구를 처음 부르는 순간 한 번 fork 하고 그 도구부터 새 Branch 에 쓴다. 읽기만 하는 도구로는 fork 하지 않는다. 사람이
 *          카드를 눌러 그 대화의 Branch 에 쓰는 카드 도구도 쓰기로 친다 — main 에는 그 반영이 거절되기 때문이다. fork 가 실패하면
 *          대화는 main 에 남고 다음 쓰기가 다시 fork 한다.
 *
 * Rule: SV-I27
 */
class MainConversationForksOnFirstWriteTest {

    private final List<String> seenVersions = new ArrayList<>();

    private ToolDispatcher<AgentState> dispatcher() {
        ToolHandler<ToolState> any = new ToolHandler<>() {
            @Override public String execute(ToolState state, String toolName, Map<String, Object> arguments) {
                seenVersions.add(toolName + "@" + state.getVersionId());
                return ToolResponse.success(Map.of());
            }
            @Override public boolean canHandle(String toolName) { return true; }
        };
        return new ToolDispatcher<>(List.of(any), mock(AuditLogService.class), ToolCallGate.ALLOW_ALL);
    }

    private static ToolCall call(String name) {
        return ToolCall.builder().name(name).arguments(Map.of()).build();
    }

    @Test
    void readsStayOnMain_andTheFirstWriteForksOnce() {
        AtomicInteger forks = new AtomicInteger();
        AgentState state = new AgentState();
        state.setVersionId(1L);
        state.setBranchForWrite(() -> { forks.incrementAndGet(); return 2L; });
        ToolDispatcher<AgentState> tools = dispatcher();

        tools.executeTool(state, call("GetTableSchema"));
        tools.executeTool(state, call("EditEval"));
        assertThat(forks).hasValue(0);

        tools.executeTool(state, call("EditColumn"));
        tools.executeTool(state, call("EditTable"));

        assertThat(forks).hasValue(1);
        assertThat(seenVersions).containsExactly(
                "GetTableSchema@1", "EditEval@1", "EditColumn@2", "EditTable@2");
    }

    @Test
    void aCardThatWritesOnClickAlsoForks() {
        AtomicInteger forks = new AtomicInteger();
        AgentState state = new AgentState();
        state.setVersionId(1L);
        state.setBranchForWrite(() -> { forks.incrementAndGet(); return 2L; });

        dispatcher().executeTool(state, call("ReviewSuggestion"));

        assertThat(forks).hasValue(1);
        assertThat(state.getVersionId()).isEqualTo(2L);
    }

    @Test
    void aFailedForkIsRetriedByTheNextWrite() {
        AtomicInteger forks = new AtomicInteger();
        AgentState state = new AgentState();
        state.setVersionId(1L);
        state.setBranchForWrite(() -> {
            if (forks.incrementAndGet() == 1) throw new IllegalStateException("branch create failed");
            return 2L;
        });
        ToolDispatcher<AgentState> tools = dispatcher();

        tools.executeTool(state, call("EditColumn"));
        tools.executeTool(state, call("EditTable"));
        tools.executeTool(state, call("EditColumn"));

        assertThat(forks).hasValue(2);
        assertThat(seenVersions).containsExactly("EditTable@2", "EditColumn@2");
    }

    @Test
    void aConversationAlreadyOnABranchNeverForks() {
        AgentState state = new AgentState();
        state.setVersionId(5L);   // 이어 쓰던 Branch — fork 할 함수가 없다

        dispatcher().executeTool(state, call("EditColumn"));

        assertThat(seenVersions).containsExactly("EditColumn@5");
    }
}
