package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.config.bootstrap.SeedOwnership;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.AgentCustomContextStatus;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.PromptMain;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.repository.PromptMainRepository;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.prompt.PromptManagementService;
import com.daquv.quvi.service.prompt.PromptWiredException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Purpose: boundary — the agent's DeleteContext tool handler contract (예약어·배선된 prompt 거부).
 *
 * Rule: ACC-C5, CTX-I9, CTX-C14, MSF-C12
 */
@ExtendWith(MockitoExtension.class)
class DeleteContextHandlerTest {

    @Mock private PromptMainRepository promptMainRepository;
    @Mock private PromptManagementService promptManagementService;
    @Mock private AgentCustomContextService agentCustomContextService;

    private DeleteContextHandler handler;
    private AgentState state;

    @BeforeEach
    void setUp() {
        handler = new DeleteContextHandler(promptMainRepository, promptManagementService,
                agentCustomContextService, new SeedOwnership());
        state = new AgentState();
        state.setActingUserId("kim");
        state.setVersionId(100L);
    }

    /** 세션에 Branch 가 없으면 인자가 틀려 있어도 전제 조건 부족이 먼저 답한다. */
    @Test
    void withoutBranch_preconditionIsReportedBeforeArguments() throws Exception {
        state.setVersionId(null);

        String result = whenSuccess("DeleteContext", handler.execute(state, "DeleteContext", Map.of("type", "bogus")));

        assertThat(result).contains("PRECONDITION_NOT_MET").doesNotContain("INVALID_ARGUMENT");
        verifyNoInteractions(promptManagementService, agentCustomContextService);
    }

    @Test
    void custom_isDeleted() throws Exception {
        when(agentCustomContextService.list(100L)).thenReturn(List.of(universeMemory()));

        String result = whenSuccess("DeleteContext", handler.execute(state, "DeleteContext", Map.of("type", "memory", "name", "두 물음")));

        assertThat(result).contains("\"success\":true");
        verify(agentCustomContextService).deleteTrusted(3L);
    }

    /** type=skill 로 부른 삭제는 같은 이름의 memory 를 지우지 않는다. */
    @Test
    void custom_otherKind_isRefusedAndNotDeleted() throws Exception {
        when(agentCustomContextService.list(100L)).thenReturn(List.of(universeMemory()));

        String result = whenSuccess("DeleteContext", handler.execute(state, "DeleteContext", Map.of("type", "skill", "name", "두 물음")));

        assertThat(result).contains("INVALID_ARGUMENT").contains("type=memory");
        verify(agentCustomContextService, never()).deleteTrusted(anyLong());
    }

    @Test
    void reservedPrompt_isRefused() throws Exception {
        when(promptMainRepository.findByVersionIdAndPromptNameAndStatus(100L, "sql_agent", PromptStatus.ACTIVE))
                .thenReturn(List.of(prompt("seed - system")));

        String result = whenSuccess("DeleteContext", handler.execute(state, "DeleteContext",
                Map.of("type", "prompt", "name", "sql_agent")));

        assertThat(result).contains("INVALID_ARGUMENT").contains("product-owned");
        verify(promptManagementService, never()).deletePrompt(any(), any());
    }

    /** node 배선은 Universe 의 값이라 branch 와 무관하게 그 행을 가리킨다 — 배선된 prompt 를 지우면 그 node 가 선다. */
    @Test
    void wiredPrompt_isRefused() throws Exception {
        when(promptMainRepository.findByVersionIdAndPromptNameAndStatus(100L, "sql_agent", PromptStatus.ACTIVE))
                .thenReturn(List.of(prompt("qv_demo")));
        doThrow(new PromptWiredException(List.of(NodeType.values()[0])))
                .when(promptManagementService).deletePrompt(5L, 100L);

        String result = whenSuccess("DeleteContext", handler.execute(state, "DeleteContext", Map.of("type", "prompt", "name", "sql_agent")));

        assertThat(result).contains("PRECONDITION_NOT_MET").contains("wired")
                .contains(NodeType.values()[0].name());
    }

    @Test
    void unwiredOperatorPrompt_isDeleted() throws Exception {
        when(promptMainRepository.findByVersionIdAndPromptNameAndStatus(100L, "sql_agent", PromptStatus.ACTIVE))
                .thenReturn(List.of(prompt("qv_demo")));

        String result = whenSuccess("DeleteContext", handler.execute(state, "DeleteContext", Map.of("type", "prompt", "name", "sql_agent")));

        assertThat(result).contains("\"success\":true");
        verify(promptManagementService).deletePrompt(5L, 100L);
    }

    private static PromptMain prompt(String description) {
        return PromptMain.builder().id(5L).versionId(100L).promptName("sql_agent")
                .description(description).status(PromptStatus.ACTIVE).build();
    }

    private static AgentCustomContext universeMemory() {
        return AgentCustomContext.builder().id(3L)
                .ownerType(AgentCustomContextOwnerType.UNIVERSE)
                .ownerKey(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY)
                .kind(AgentCustomContextKind.MEMORY).title("두 물음")
                .status(AgentCustomContextStatus.ACTIVE).priority(0).build();
    }
}
