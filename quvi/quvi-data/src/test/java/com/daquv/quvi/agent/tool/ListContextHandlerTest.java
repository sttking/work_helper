package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.service.tool.NativeToolCoverage;
import com.daquv.quvi.entity.PromptMain;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.ToolMain;
import com.daquv.quvi.entity.ResponseFormatMain;
import com.daquv.quvi.repository.PromptMainRepository;
import com.daquv.quvi.repository.ResponseFormatMainRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.AgentCustomContextStatus;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.agent.ContextScopeService;
import com.daquv.quvi.service.context.ContextVersionResolver;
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
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: boundary — the agent's listContext tool handler contract
 *          (list catalog for prompt/tool/responseFormat/memory/skill).
 *
 * <p>refactor-safety — {@code type=memory} / {@code type=skill} 목록이 각자 자기 kind 만 돌려주고,
 * 꺼진 항목은 어느 쪽에도 안 나온다.
 *
 * Rule: ACC-C4
 */
@ExtendWith(MockitoExtension.class)
class ListContextHandlerTest {

    @Mock private PromptMainRepository promptMainRepository;
    @Mock private ToolMainRepository toolMainRepository;
    @Mock private ResponseFormatMainRepository responseFormatMainRepository;
    @Mock private AgentCustomContextService agentCustomContextService;

    private static final Long SCOPE = 5L;

    private ContextVersionResolver versionResolver;
    private ListContextHandler handler;
    private AgentState state;

    @BeforeEach
    void setUp() {
        versionResolver = mock(ContextVersionResolver.class);
        lenient().when(versionResolver.resolve(any())).thenReturn(SCOPE);
        ContextScopeService contextScopeService = mock(ContextScopeService.class);
        lenient().when(contextScopeService.scopes(any(), any())).thenReturn(Map.of());
        handler = new ListContextHandler(promptMainRepository, toolMainRepository,
                responseFormatMainRepository, agentCustomContextService, versionResolver,
                new NativeToolCoverage(), contextScopeService);
        state = new AgentState();
        // 시야는 이 신원으로 좁혀진다 — 콘솔 진입이 세우는 값이다.
        state.setActingUserId("kim");
    }

    @Test
    void canHandle_listContexts_true() {
        assertThat(handler.canHandle("ListContexts")).isTrue();
        assertThat(handler.canHandle("LISTCONTEXTS")).isTrue();
    }

    @Test
    void canHandle_other_false() {
        assertThat(handler.canHandle("editContext")).isFalse();
    }

    @Test
    void typeMissing_returnsError() throws Exception {
        String result = whenSuccess("listContext", handler.execute(state, "listContext", Map.of()));
        assertThat(result).contains("INVALID_ARGUMENT");
    }

    @Test
    void typeInvalid_returnsError() throws Exception {
        String result = whenSuccess("listContext", handler.execute(state, "listContext", Map.of("type", "foo")));
        assertThat(result).contains("INVALID_ARGUMENT");
    }

    @Test
    void typePrompt_returnsAllActive_includingDuplicateNames() throws Exception {
        // Given — sql_agent appears twice with different descriptions (composite identity)
        PromptMain p1 = PromptMain.builder().promptName("sql_agent").description("system").build();
        PromptMain p2 = PromptMain.builder().promptName("sql_agent").description("user.gettable").build();
        PromptMain p3 = PromptMain.builder().promptName("respondent").description("default").build();
        when(promptMainRepository.findByVersionIdAndStatusOrderByPromptNameAsc(SCOPE, PromptStatus.ACTIVE))
                .thenReturn(List.of(p3, p1, p2));

        // When
        String result = whenSuccess("listContext", handler.execute(state, "listContext", Map.of("type", "prompt")));

        // Then
        assertThat(result).contains("\"success\":true");
        assertThat(result).contains("\"count\":3");
        assertThat(result).contains("sql_agent");
        assertThat(result).contains("respondent");
    }

    @Test
    void typeTool_returnsAllActive() throws Exception {
        // Given
        ToolMain t1 = ToolMain.builder().toolName("addExpression").description("Add expression").build();
        when(toolMainRepository.findByVersionIdAndStatusOrderByToolNameAsc(SCOPE, PromptStatus.ACTIVE))
                .thenReturn(List.of(t1));

        // When
        String result = whenSuccess("listContext", handler.execute(state, "listContext", Map.of("type", "tool")));

        // Then
        assertThat(result).contains("\"success\":true");
        assertThat(result).contains("addExpression");
    }

    /**
     * custom context 항목은 다른 셋과 필드가 다르다. 본문은 목록에 싣지 않는다(getContext 소관).
     */
    @Test
    void customItem_returnsConditionAndState_withoutBody() throws Exception {
        AgentCustomContext rule = AgentCustomContext.builder()
                .id(1L)
                .ownerType(AgentCustomContextOwnerType.UNIVERSE).ownerKey(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY).kind(AgentCustomContextKind.SKILL)
                .title("합계행").description("합계가 필요한 질문일 때")
                .status(AgentCustomContextStatus.ACTIVE).priority(0)
                .build();
        rule.setBody("합계 행을 붙여줘.");
        when(agentCustomContextService.list(null)).thenReturn(List.of(rule));

        String result = whenSuccess("listContext", handler.execute(state, "listContext", Map.of("type", "skill")));

        assertThat(result).contains("\"success\":true");
        assertThat(result).contains("합계행").contains("합계가 필요한 질문일 때");
        assertThat(result).doesNotContain("합계 행을 붙여줘.");
    }

    /** 꺼진 항목도 목록에 나온다 — 각 항목의 active 가 지금 실리고 있는지 말한다. */
    @Test
    void inactiveItemsAreListedWithTheirActiveFlag() throws Exception {
        AgentCustomContext off = AgentCustomContext.builder()
                .id(2L)
                .ownerType(AgentCustomContextOwnerType.UNIVERSE)
                .ownerKey(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY).kind(AgentCustomContextKind.MEMORY)
                .title("분석 모드")
                .status(AgentCustomContextStatus.DEACTIVE).priority(0)
                .build();
        when(agentCustomContextService.list(null)).thenReturn(List.of(off));

        String result = whenSuccess("listContext", handler.execute(state, "listContext", Map.of("type", "memory")));

        assertThat(result).contains("\"count\":1").contains("분석 모드").contains("\"active\":false");
    }

    @Test
    void typeResponseFormat_returnsAllActive() throws Exception {
        // Given
        ResponseFormatMain rf = ResponseFormatMain.builder()
                .formatName("analyze_failure").description("analyze_failure").build();
        when(responseFormatMainRepository.findByVersionIdAndStatusOrderByFormatNameAsc(SCOPE, PromptStatus.ACTIVE))
                .thenReturn(List.of(rf));

        // When
        String result = whenSuccess("listContext", handler.execute(state, "listContext", Map.of("type", "responseFormat")));

        // Then
        assertThat(result).contains("\"success\":true");
        assertThat(result).contains("analyze_failure");
    }

    /**
     * kind 로 갈린 두 목록. 항목은 인자와 무관하게 항상 {@code kind} 를 싣는다 — 같은 도구가 인자에 따라 다른
     * shape 을 내면 그게 함정이다.
     */
    @Test
    void memoryAndSkillListsCarryOnlyTheirOwnKind() throws Exception {
        when(agentCustomContextService.list(null))
                .thenReturn(List.of(memory("숫자 표기"), skill("합계행")));

        String memoryOnly = whenSuccess("listContext", handler.execute(state, "listContext", Map.of("type", "memory")));
        assertThat(memoryOnly).contains("숫자 표기").doesNotContain("합계행");
        assertThat(memoryOnly).contains("\"kind\":\"MEMORY\"").doesNotContain("SKILL");

        String skillOnly = whenSuccess("listContext", handler.execute(state, "listContext", Map.of("type", "skill")));
        assertThat(skillOnly).contains("합계행").doesNotContain("숫자 표기");
        assertThat(skillOnly).contains("\"kind\":\"SKILL\"");
    }

    /** 꺼진 항목은 자기 kind 의 목록에만 나온다. */
    @Test
    void inactiveItemsAreListedUnderTheirOwnKindOnly() throws Exception {
        AgentCustomContext off = memory("숫자 표기");
        off.deactivate();
        when(agentCustomContextService.list(null)).thenReturn(List.of(off));

        assertThat(whenSuccess("listContext", handler.execute(state, "listContext", Map.of("type", "memory"))))
                .contains("\"count\":1").contains("\"active\":false");
        assertThat(whenSuccess("listContext", handler.execute(state, "listContext", Map.of("type", "skill"))))
                .contains("\"count\":0");
    }

    private static AgentCustomContext memory(String title) {
        return item(title, AgentCustomContextKind.MEMORY, null);
    }

    private static AgentCustomContext skill(String title) {
        return item(title, AgentCustomContextKind.SKILL, "합계가 필요한 질문일 때");
    }

    private static AgentCustomContext item(String title, AgentCustomContextKind kind, String when) {
        return AgentCustomContext.builder()
                .id((long) title.hashCode())
                .ownerType(AgentCustomContextOwnerType.UNIVERSE).ownerKey(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY).kind(kind)
                .title(title).description(when)
                .status(AgentCustomContextStatus.ACTIVE).priority(0)
                .build();
    }
}
