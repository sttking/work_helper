package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.agent.common.tool.ToolDispatcher;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.config.bootstrap.SeedOwnership;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.AgentCustomContextStatus;
import com.daquv.quvi.dto.tool.ToolCall;
import com.daquv.quvi.repository.PromptMainRepository;
import com.daquv.quvi.repository.ResponseFormatMainRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.prompt.PromptContentHelper;
import com.daquv.quvi.service.prompt.PromptManagementService;
import com.daquv.quvi.service.responseformat.ResponseFormatManagementService;
import com.daquv.quvi.service.tool.ToolManagementService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — custom memory·skill 을 고치거나 지우는 쓰기는 Branch 에 쓴다: main 위의 MCP 대화는 fork 해 새 Branch 의
 *          사본에 쓰고, 콘솔의 보호된 main 에서는 Branch 를 먼저 열라고 거절된다.
 *
 * Rule: MSF-A3
 */
@ExtendWith(MockitoExtension.class)
class CustomContextWritesLandOnABranchTest {

    private static final long MAIN = 1L;
    private static final long FORKED = 2L;

    @Mock private AgentCustomContextService agentCustomContextService;

    private final AtomicInteger forks = new AtomicInteger();
    private ToolDispatcher<AgentState> tools;

    @BeforeEach
    void setUp() {
        SeedOwnership seed = new SeedOwnership();
        tools = new ToolDispatcher<>(List.of(
                new EditContextHandler(mock(PromptMainRepository.class), mock(PromptManagementService.class),
                        mock(PromptContentHelper.class), mock(ToolMainRepository.class),
                        mock(ToolManagementService.class), mock(ResponseFormatMainRepository.class),
                        mock(ResponseFormatManagementService.class), agentCustomContextService, seed),
                new DeleteContextHandler(mock(PromptMainRepository.class), mock(PromptManagementService.class),
                        agentCustomContextService, seed)),
                mock(AuditLogService.class), ToolCallGate.ALLOW_ALL);
        lenient().when(agentCustomContextService.list(MAIN))
                .thenReturn(List.of(universe(30L)));
        lenient().when(agentCustomContextService.list(FORKED))
                .thenReturn(List.of(universe(31L)));
    }

    @Test
    void onAnMcpMainPin_theWriteForksAndTheBranchsCopyIsWritten() {
        AgentState state = mcpOnMain();
        List<Long> written = recordEdits();
        List<Long> deleted = recordDeletes();

        String edited = tools.executeTool(state, edit("두 물음"));
        String removed = tools.executeTool(state, delete("두 물음"));

        assertThat(edited).contains("on branch " + FORKED);
        assertThat(removed).contains("on branch " + FORKED);
        assertThat(forks).hasValue(1);
        assertThat(written).containsExactly(31L);
        assertThat(deleted).containsExactly(31L);
    }

    @Test
    void onTheConsolesProtectedMain_theWriteIsRefused() {
        AgentState state = consoleOnMain();
        List<Long> written = recordEdits();

        String refused = tools.executeTool(state, edit("두 물음"));

        assertThat(refused).contains(ToolResponse.PRECONDITION_NOT_MET).contains("CreateBranch");
        assertThat(written).isEmpty();
        assertThat(state.getVersionId()).isEqualTo(MAIN);
    }

    private AgentState mcpOnMain() {
        AgentState state = new AgentState();
        state.setActingUserId("kim");
        state.setVersionId(MAIN);
        state.setBranchForWrite(() -> {
            forks.incrementAndGet();
            return FORKED;
        });
        return state;
    }

    private static AgentState consoleOnMain() {
        AgentState state = new AgentState();
        state.setActingUserId("kim");
        state.setVersionId(MAIN);
        state.setBranchOpener((name, description) -> FORKED);
        return state;
    }

    private List<Long> recordEdits() {
        List<Long> written = new ArrayList<>();
        lenient().doAnswer(inv -> written.add(inv.getArgument(0))).when(agentCustomContextService)
                .updateContentTrusted(anyLong(), anyString(), any());
        return written;
    }

    private List<Long> recordDeletes() {
        List<Long> deleted = new ArrayList<>();
        lenient().doAnswer(inv -> deleted.add(inv.getArgument(0))).when(agentCustomContextService)
                .deleteTrusted(anyLong());
        return deleted;
    }

    private static ToolCall edit(String name) {
        return ToolCall.builder().name("EditContext")
                .arguments(Map.of("type", "memory", "name", name, "content", "새 본문")).build();
    }

    private static ToolCall delete(String name) {
        return ToolCall.builder().name("DeleteContext")
                .arguments(Map.of("type", "memory", "name", name)).build();
    }

    private static AgentCustomContext universe(long id) {
        AgentCustomContext item = AgentCustomContext.builder().id(id)
                .ownerType(AgentCustomContextOwnerType.UNIVERSE)
                .ownerKey(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY)
                .kind(AgentCustomContextKind.MEMORY).title("두 물음")
                .status(AgentCustomContextStatus.ACTIVE).priority(0).build();
        item.setBody("옛 본문");
        return item;
    }
}
