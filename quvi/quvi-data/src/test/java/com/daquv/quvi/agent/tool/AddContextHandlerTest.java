package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.config.bootstrap.SeedOwnership;
import com.daquv.quvi.dto.context.PromptCreateRequestDto;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.PromptMainRepository;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.suggestion.NewItemIdentity;
import com.daquv.quvi.service.agent.ContextScopeKind;
import com.daquv.quvi.service.agent.ContextScopeService;
import com.daquv.quvi.service.prompt.PromptManagementService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Purpose: boundary — the agent's AddContext tool handler contract (예약어 거부, prompt 이름 범위 보존,
 * memory·skill 인자 의미).
 *
 * Rule: CTX-I9, MSF-C12
 */
@ExtendWith(MockitoExtension.class)
class AddContextHandlerTest {

    @Mock private PromptManagementService promptManagementService;
    @Mock private AgentCustomContextService agentCustomContextService;
    @Mock private ContextScopeService contextScopeService;

    private AddContextHandler handler;
    private AgentState state;

    @BeforeEach
    void setUp() {
        handler = new AddContextHandler(promptManagementService, agentCustomContextService,
                contextScopeService, new SeedOwnership(),
                new NewItemIdentity(null, null, null, mock(PromptMainRepository.class), agentCustomContextService, null));
        state = new AgentState();
        state.setActingUserId("kim");
        state.setVersionId(100L);
    }

    /** 세션에 Branch 가 없으면 인자가 틀려 있어도 전제 조건 부족이 먼저 답한다. */
    @Test
    void withoutBranch_preconditionIsReportedBeforeArguments() throws Exception {
        state.setVersionId(null);

        String result = whenSuccess("AddContext", handler.execute(state, "AddContext", Map.of("type", "bogus")));

        assertThat(result).contains("PRECONDITION_NOT_MET").doesNotContain("INVALID_ARGUMENT");
        verifyNoInteractions(promptManagementService, agentCustomContextService);
    }

    /** seed 로 시작하는 description 은 제품 소유 예약어다 — 그 이름으로는 만들지 않고 tool 응답이 거부를 알린다. */
    @Test
    void prompt_withReservedDescription_isRefused() throws Exception {
        String result = whenSuccess("AddContext", handler.execute(state, "AddContext", Map.of(
                "type", "prompt", "name", "sql_agent", "description", "seed - qv_demo", "content", "x")));

        assertThat(result).contains("INVALID_ARGUMENT").contains("reserved");
        verifyNoInteractions(promptManagementService);
    }

    /**
     * prompt 의 agentTypes 는 이름 단위로 Universe 에 하나다 — 새 행 하나를 만드느라 그 값을 바꾸면 같은 이름의
     * 기존 prompt 전부가 branch 밖에서 바뀐다. 지금 값을 그대로 넘긴다.
     */
    @Test
    void prompt_keepsTheNamesCurrentAgentTypes() throws Exception {
        when(contextScopeService.scopeOf(ContextScopeKind.PROMPT, 100L, "sql_agent"))
                .thenReturn(EnumSet.of(AgentType.NL2SQL));

        String result = whenSuccess("AddContext", handler.execute(state, "AddContext", Map.of(
                "type", "prompt", "name", "sql_agent", "description", "qv_demo", "content", "본문")));

        assertThat(result).contains("\"success\":true").contains("Agent screen");
        ArgumentCaptor<PromptCreateRequestDto> dto = ArgumentCaptor.forClass(PromptCreateRequestDto.class);
        verify(promptManagementService).createPrompt(dto.capture(), eq(100L));
        assertThat(dto.getValue().getAgentTypes()).containsExactly("NL2SQL");
        assertThat(dto.getValue().getDescription()).isEqualTo("qv_demo");
    }

    @Test
    void prompt_withAgentTypes_isRefused() throws Exception {
        String result = whenSuccess("AddContext", handler.execute(state, "AddContext", Map.of(
                "type", "prompt", "name", "sql_agent", "description", "qv_demo", "content", "본문",
                "pipelineTypes", List.of("BOT"))));

        assertThat(result).contains("INVALID_ARGUMENT");
        verifyNoInteractions(promptManagementService);
    }

    @Test
    void tool_cannotBeCreated() throws Exception {
        String result = whenSuccess("AddContext", handler.execute(state, "AddContext", Map.of(
                "type", "tool", "name", "X", "content", "{}")));

        assertThat(result).contains("INVALID_ARGUMENT").contains("product-owned");
    }

    @Test
    void skill_passesTriggerConditionAndAgents() throws Exception {
        AgentCustomContext saved = AgentCustomContext.builder().id(3L)
                .ownerType(AgentCustomContextOwnerType.UNIVERSE)
                .ownerKey(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY)
                .kind(AgentCustomContextKind.SKILL).title("두 물음").build();
        saved.setAgentTypes(EnumSet.of(AgentType.NL2SQL));
        when(agentCustomContextService.createUniverseForConsoleTrusted(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(saved);

        String result = whenSuccess("AddContext", handler.execute(state, "AddContext", Map.of(
                "type", "skill", "name", "두 물음", "description", "질문이 두 가지를 물을 때",
                "content", "물음마다 결과에 칸을 낸다.", "pipelineTypes", List.of("NL2SQL"),
                "nodes", List.of("sqlAgent"))));

        assertThat(result).contains("\"success\":true");
        verify(agentCustomContextService).createUniverseForConsoleTrusted(
                eq(AgentCustomContextKind.SKILL), eq("두 물음"), eq("질문이 두 가지를 물을 때"),
                eq("물음마다 결과에 칸을 낸다."), eq(100L), eq(Set.of(AgentType.NL2SQL)),
                eq(Set.of(NodeType.SQL_AGENT)), eq("kim"));
    }

    /** 빈 nodes 는 "그 agent 의 node 전부" 가 아니다 — 고르지 않은 등록은 service 에 닿기 전에 거부된다. */
    @Test
    void memoryOrSkill_withoutNodes_isRefused() throws Exception {
        String missing = whenSuccess("AddContext", handler.execute(state, "AddContext", Map.of(
                "type", "skill", "name", "두 물음", "description", "질문이 두 가지를 물을 때",
                "content", "x", "pipelineTypes", List.of("NL2SQL"))));
        String empty = whenSuccess("AddContext", handler.execute(state, "AddContext", Map.of(
                "type", "memory", "name", "표기", "content", "x", "nodes", List.of())));

        assertThat(missing).contains("MISSING_ARGUMENT").contains("nodes");
        assertThat(empty).contains("MISSING_ARGUMENT").contains("nodes");
        verifyNoInteractions(agentCustomContextService);
    }

    /** node 는 화면·로그에서 보는 이름(schemaLinking)으로 받는다 — 모델이 본 철자 그대로다. */
    @Test
    void memory_passesTheNodesItLoadsInto() throws Exception {
        AgentCustomContext saved = AgentCustomContext.builder().id(4L)
                .ownerType(AgentCustomContextOwnerType.UNIVERSE)
                .ownerKey(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY)
                .kind(AgentCustomContextKind.MEMORY).title("테이블 고르기").build();
        saved.setAgentTypes(EnumSet.of(AgentType.NL2SQL));
        saved.setNodes(EnumSet.of(NodeType.SCHEMA_LINKING));
        when(agentCustomContextService.createUniverseForConsoleTrusted(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(saved);

        String result = whenSuccess("AddContext", handler.execute(state, "AddContext", Map.of(
                "type", "memory", "name", "테이블 고르기", "content", "질문에 직접 필요한 테이블만 고른다.",
                "nodes", List.of("schemaLinking"))));

        assertThat(result).contains("\"success\":true").contains("\"nodes\":[\"schemaLinking\"]");
        verify(agentCustomContextService).createUniverseForConsoleTrusted(
                eq(AgentCustomContextKind.MEMORY), eq("테이블 고르기"), isNull(),
                eq("질문에 직접 필요한 테이블만 고른다."), eq(100L), isNull(),
                eq(Set.of(NodeType.SCHEMA_LINKING)), eq("kim"));
    }

    @Test
    void anUnknownNode_isRefused() throws Exception {
        String result = whenSuccess("AddContext", handler.execute(state, "AddContext", Map.of(
                "type", "memory", "name", "x", "content", "x", "nodes", List.of("tablePicker"))));

        assertThat(result).contains("INVALID_ARGUMENT").contains("tablePicker");
        verifyNoInteractions(agentCustomContextService);
    }

    @Test
    void memory_withDescription_isRefused() throws Exception {
        String result = whenSuccess("AddContext", handler.execute(state, "AddContext", Map.of(
                "type", "memory", "name", "두 물음", "description", "항상", "content", "x")));

        assertThat(result).contains("INVALID_ARGUMENT");
        verifyNoInteractions(agentCustomContextService);
    }

    /** service 의 거부(겹치는 memory·이름 중복 등)는 그 메시지 그대로 agent 에게 간다. */
    @Test
    void serviceRefusal_isReturnedAsToolError() throws Exception {
        when(agentCustomContextService.createUniverseForConsoleTrusted(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new BusinessException(ExceptionMessage.INVALID_INPUT, "같은 agent 에 이미 켜진 memory 가 있습니다: 기본"));

        String result = whenSuccess("AddContext", handler.execute(state, "AddContext", Map.of(
                "type", "memory", "name", "두 물음", "content", "x", "nodes", List.of("sqlAgent"))));

        assertThat(result).contains("INVALID_ARGUMENT").contains("이미 켜진 memory");
        verify(promptManagementService, never()).createPrompt(any(), any());
    }
}
