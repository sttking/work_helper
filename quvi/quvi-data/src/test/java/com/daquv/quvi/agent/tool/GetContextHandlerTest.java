package com.daquv.quvi.agent.tool;

import com.daquv.quvi.config.bootstrap.SeedOwnership;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.AgentCustomContextStatus;
import com.daquv.quvi.entity.PromptMain;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.ToolMain;
import com.daquv.quvi.repository.PromptMainRepository;
import com.daquv.quvi.repository.ResponseFormatMainRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.prompt.PromptContentHelper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/**
 * Purpose: boundary — the agent's getContext tool handler contract.
 *
 * <p>읽기는 언제나 한 versionId 안이다 — Branch session 이면 그 Branch 의 행, 아니면 그 Universe 의 active
 * main 의 행. {@code source} 는 그 둘 중 어느 좌표로 읽었는지를 agent 에게 알린다.
 *
 * <p>custom context 는 kind 를 가르지 않고 찾으므로, 다른 kind 로 불러도 응답 {@code type} 은 실제 kind 를 낸다.
 */
@ExtendWith(MockitoExtension.class)
class GetContextHandlerTest {

    @Mock private PromptMainRepository promptMainRepository;
    @Mock private ToolMainRepository toolMainRepository;
    @Mock private ResponseFormatMainRepository responseFormatMainRepository;
    @Mock private PromptContentHelper promptContentHelper;
    @Mock private AgentCustomContextService agentCustomContextService;
    @Mock private ContextVersionResolver versionResolver;

    private GetContextHandler handler;
    private AgentState state;

    @BeforeEach
    void setUp() {
        handler = new GetContextHandler(
                promptMainRepository, toolMainRepository, responseFormatMainRepository,
                promptContentHelper, agentCustomContextService, versionResolver, new SeedOwnership());
        state = new AgentState();
        state.setActingUserId("kim");
    }

    @Test
    void nameMissing_returnsError() throws Exception {
        String result = whenSuccess("getContext", handler.execute(state, "getContext", Map.of("type", "prompt")));
        assertThat(result).contains("MISSING_ARGUMENT");
    }

    @Test
    void promptSingleMatch_branchExists_returnsBranchContent() throws Exception {
        // Given
        PromptMain branchRow = PromptMain.builder()
                .id(10L).versionId(100L).promptName("sql_agent").description("system").build();
        state.setVersionId(100L);
        when(versionResolver.resolve(100L)).thenReturn(100L);
        when(promptMainRepository.findByVersionIdAndPromptNameAndStatus(100L, "sql_agent", PromptStatus.ACTIVE))
                .thenReturn(List.of(branchRow));
        when(promptContentHelper.read(10L)).thenReturn("branch content");

        // When
        String result = whenSuccess("getContext", handler.execute(state, "getContext",
                Map.of("type", "prompt", "name", "sql_agent")));

        // Then
        assertThat(result).contains("\"success\":true");
        assertThat(result).contains("branch content");
        assertThat(result).contains("\"source\":\"branch\"");
    }

    @Test
    void promptSingleMatch_noBranch_returnsMainContent() throws Exception {
        // Given
        PromptMain main = PromptMain.builder()
                .id(1L).versionId(5L).promptName("respondent").description("default").build();
        when(versionResolver.resolve(null)).thenReturn(5L);
        when(versionResolver.isMain(null)).thenReturn(true);
        when(promptMainRepository.findByVersionIdAndPromptNameAndStatus(5L, "respondent", PromptStatus.ACTIVE))
                .thenReturn(List.of(main));
        when(promptContentHelper.read(1L)).thenReturn("main content");

        // When
        String result = whenSuccess("getContext", handler.execute(state, "getContext",
                Map.of("type", "prompt", "name", "respondent")));

        // Then
        assertThat(result).contains("\"success\":true");
        assertThat(result).contains("main content");
        assertThat(result).contains("\"source\":\"main\"");
    }

    @Test
    void mainPinnedSession_reportsMainEvenThoughVersionIdIsSet() throws Exception {
        // incident 2026-10-02 — MCP session 은 main 에도 versionId 를 pin 하는데, versionId 유무로 판정해
        // fork 전 읽기가 "branch" 로 보였다.
        ToolMain main = ToolMain.builder().toolName("Skill").description("d").parameters("{}").build();
        state.setVersionId(5L);
        when(versionResolver.resolve(5L)).thenReturn(5L);
        when(versionResolver.isMain(5L)).thenReturn(true);
        when(toolMainRepository.findByVersionIdAndToolNameAndStatus(5L, "Skill", PromptStatus.ACTIVE))
                .thenReturn(Optional.of(main));

        String result = whenSuccess("getContext", handler.execute(state, "getContext", Map.of("type", "tool", "name", "Skill")));

        assertThat(result).contains("\"source\":\"main\"");
    }

    @Test
    void promptMultipleMatch_noDescription_returnsAmbiguousError() throws Exception {
        // Given
        PromptMain p1 = PromptMain.builder().id(1L).versionId(5L).promptName("sql_agent").description("system").build();
        PromptMain p2 = PromptMain.builder().id(2L).versionId(5L).promptName("sql_agent").description("user.gettable").build();
        when(versionResolver.resolve(null)).thenReturn(5L);
        when(promptMainRepository.findByVersionIdAndPromptNameAndStatus(5L, "sql_agent", PromptStatus.ACTIVE))
                .thenReturn(List.of(p1, p2));

        // When
        String result = whenSuccess("getContext", handler.execute(state, "getContext",
                Map.of("type", "prompt", "name", "sql_agent")));

        // Then
        assertThat(result).contains("AMBIGUOUS_MATCH");
        assertThat(result).contains("system");
        assertThat(result).contains("user.gettable");
    }

    @Test
    void promptMultipleMatch_withDescription_returnsCorrect() throws Exception {
        // Given
        PromptMain p1 = PromptMain.builder().id(1L).versionId(5L).promptName("sql_agent").description("system").build();
        PromptMain p2 = PromptMain.builder().id(2L).versionId(5L).promptName("sql_agent").description("user.gettable").build();
        when(versionResolver.resolve(null)).thenReturn(5L);
        when(promptMainRepository.findByVersionIdAndPromptNameAndStatus(5L, "sql_agent", PromptStatus.ACTIVE))
                .thenReturn(List.of(p1, p2));
        when(promptContentHelper.read(2L)).thenReturn("user prompt content");

        // When
        String result = whenSuccess("getContext", handler.execute(state, "getContext",
                Map.of("type", "prompt", "name", "sql_agent", "description", "user.gettable")));

        // Then
        assertThat(result).contains("\"success\":true");
        assertThat(result).contains("user prompt content");
    }

    @Test
    void toolFound_returnsBranchContent() throws Exception {
        // Given
        ToolMain branchRow = ToolMain.builder().id(50L).versionId(100L).toolName("addExpression")
                .description("Updated desc").parameters("{\"type\":\"object\",\"new\":true}").build();
        state.setVersionId(100L);
        when(versionResolver.resolve(100L)).thenReturn(100L);
        when(toolMainRepository.findByVersionIdAndToolNameAndStatus(100L, "addExpression", PromptStatus.ACTIVE))
                .thenReturn(Optional.of(branchRow));

        // When
        String result = whenSuccess("getContext", handler.execute(state, "getContext",
                Map.of("type", "tool", "name", "addExpression")));

        // Then
        assertThat(result).contains("\"success\":true");
        assertThat(result).contains("Updated desc");
        assertThat(result).contains("\"source\":\"branch\"");
    }

    @Test
    void toolNotFound_returnsError() throws Exception {
        when(versionResolver.resolve(null)).thenReturn(5L);
        when(toolMainRepository.findByVersionIdAndToolNameAndStatus(5L, "nonexistent", PromptStatus.ACTIVE))
                .thenReturn(Optional.empty());

        String result = whenSuccess("getContext", handler.execute(state, "getContext",
                Map.of("type", "tool", "name", "nonexistent")));

        assertThat(result).contains("INVALID_ARGUMENT");
        assertThat(result).contains("Tool not found");
    }

    /** 이름만 맞고 kind 가 다르면 읽지 않고, 실제 kind 를 알려 거부한다. */
    @Test
    void otherKind_isRefusedAndNamesTheRealKind() throws Exception {
        AgentCustomContext item = AgentCustomContext.builder()
                .id(7L)
                .ownerType(AgentCustomContextOwnerType.UNIVERSE).ownerKey(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY).kind(AgentCustomContextKind.SKILL)
                .title("합계행").description("합계가 필요한 질문일 때")
                .status(AgentCustomContextStatus.ACTIVE).priority(0)
                .build();
        item.setBody("합계 행을 맨 아래에 붙여줘.");
        when(agentCustomContextService.list(null)).thenReturn(List.of(item));

        String result = whenSuccess("getContext", handler.execute(state, "getContext",
                Map.of("type", "memory", "name", "합계행")));

        assertThat(result).contains("INVALID_ARGUMENT").contains("type=skill");
        assertThat(result).doesNotContain("합계 행을 맨 아래에 붙여줘.");
    }
}
