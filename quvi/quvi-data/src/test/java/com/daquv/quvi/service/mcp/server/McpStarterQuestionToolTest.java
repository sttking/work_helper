package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.entity.StarterQuestion;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.StarterQuestionRepository;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.guardrail.GuardrailService;
import com.daquv.quvi.service.starterquestion.StarterQuestionChatViewService;
import com.daquv.quvi.service.starterquestion.StarterQuestionService;
import com.daquv.quvi.service.starterquestion.UtteranceDrawStore;
import com.daquv.quvi.service.eval.GoldEvalCaseLookupService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — the data surface offers a person's Universe's Starter Questions: a caller reads the list their own empty screen would show, from the Universe their token names and never
 * from an argument, so another Universe's sentences never reach them; a tool the caller's Tool Policy closes is neither
 * listed nor run; a list that cannot be read is empty, not an error.
 *
 * Rule: SQ-C9, SQ-I1, SQ-I3, MSF-ID8
 */
class McpStarterQuestionToolTest {

    private static final String ADA = "ada";
    private static final String BOB = "bob";
    private static final String NOBODY = "no-universe";
    private static final Long ADA_UNIVERSE = 3L;
    private static final Long BOB_UNIVERSE = 4L;
    private static final String TOOL = McpStarterQuestionCatalog.TOOL_LIST_STARTER_QUESTIONS;

    private final StarterQuestionRepository repository = mock(StarterQuestionRepository.class);
    private final SettingService settingService = mock(SettingService.class);
    private final GoldEvalCaseLookupService gold = mock(GoldEvalCaseLookupService.class);
    private final UtteranceDrawStore draws = mock(UtteranceDrawStore.class);
    private final AuditLogService audit = mock(AuditLogService.class);
    private final List<String> policyAsked = new ArrayList<>();
    private boolean policyOpen = true;

    @BeforeEach
    void seed() {
        when(settingService.universeIdOf(ADA)).thenReturn(ADA_UNIVERSE);
        when(settingService.universeIdOf(BOB)).thenReturn(BOB_UNIVERSE);
        when(settingService.universeIdOf(NOBODY)).thenReturn(null);
        when(repository.findByUniverseIdAndActiveOrderBySortOrderAscStarterQuestionIdAsc(ADA_UNIVERSE, Boolean.TRUE))
                .thenReturn(List.of(pinned(ADA_UNIVERSE, "Ada's sales by month"), pinned(ADA_UNIVERSE, "Ada's top regions")));
        when(repository.findByUniverseIdAndActiveOrderBySortOrderAscStarterQuestionIdAsc(BOB_UNIVERSE, Boolean.TRUE))
                .thenReturn(List.of(pinned(BOB_UNIVERSE, "Bob's stock levels")));
        when(draws.slotsOf(any())).thenReturn(UtteranceDrawStore.Slots.NONE);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static StarterQuestion pinned(Long universeId, String question) {
        return StarterQuestion.builder().universeId(universeId).question(question).build();
    }

    private StarterQuestionChatViewService view() {
        StarterQuestionService questions = new StarterQuestionService(repository, mock(TextStoreService.class),
                settingService, mock(UniverseScopeGuard.class), gold, draws, mock(UniverseRepository.class),
                mock(UniverseConfigRepository.class));
        return new StarterQuestionChatViewService(questions, settingService, gold, draws);
    }

    private McpStarterQuestionToolService service(StarterQuestionChatViewService view) {
        ToolPolicyService policy = mock(ToolPolicyService.class);
        ToolCallGate gate = (user, tool) -> {
            policyAsked.add(tool);
            return policyOpen ? ToolCallGate.Decision.ALLOW : ToolCallGate.Decision.deny("closed by Tool Policy", "policy");
        };
        when(policy.forSurface(anyString())).thenReturn(gate);
        return new McpStarterQuestionToolService(view, audit, policy);
    }

    private static void signInAs(String userId) {
        UserFixtures.setAuthentication(UserFixtures.createUser(userId));
    }

    private static List<String> questionsIn(JsonNode result) throws Exception {
        assertThat(result.path("isError").asBoolean()).as(result.toString()).isFalse();
        JsonNode body = JsonMappers.DEFAULT.readTree(result.path("content").path(0).path("text").asText());
        List<String> out = new ArrayList<>();
        body.path("questions").forEach(q -> out.add(q.path("question").asText()));
        return out;
    }

    // ── 그 사람의 Universe 것만 읽힌다 ────────────────────────────────────

    @Test
    void theToolIsListedWithNoArgumentAndNamedByDescriptionAsAReadOfTheEmptyScreen() {
        McpStarterQuestionToolService service = service(view());

        JsonNode tool = service.listTools(ADA).path("tools").path(0);

        assertThat(tool.path("name").asText()).isEqualTo(TOOL);
        assertThat(tool.path("inputSchema").path("properties")).isEmpty();
        assertThat(tool.path("inputSchema").path("additionalProperties").asBoolean(true)).isFalse();
        assertThat(McpDataPlaneService.isRead(TOOL)).as("a read, so it is audited as one").isTrue();
        assertThat(McpDataPlaneService.hiddenFromOrchestrator(TOOL)).as("the screen reads it, not the model").isTrue();
    }

    @Test
    void aCallerReadsOnlyTheirOwnUniversesQuestionsInTheShownOrder() throws Exception {
        McpStarterQuestionToolService tool = service(view());

        signInAs(ADA);
        assertThat(questionsIn(tool.callTool(ADA, TOOL, ADA))).containsExactly("Ada's sales by month", "Ada's top regions");

        signInAs(BOB);
        assertThat(questionsIn(tool.callTool(BOB, TOOL, BOB))).containsExactly("Bob's stock levels");
    }

    @Test
    void aCallerWithNoUniverseGetsAnEmptyListNotARefusal() throws Exception {
        McpStarterQuestionToolService tool = service(view());
        signInAs(NOBODY);

        assertThat(questionsIn(tool.callTool(NOBODY, TOOL, NOBODY))).isEmpty();
    }

    @Test
    void theRouterListsAndRunsItLikeAnyOtherDataSurfaceTool() throws Exception {
        McpDataToolRouter router = router(service(view()));
        signInAs(ADA);

        assertThat(namesOf(router.listTools(null, ADA))).contains(TOOL);
        assertThat(router.offers(TOOL, ADA)).isTrue();
        JsonNode result = router.call(null, ADA, false, false, TOOL, Map.of());
        assertThat(questionsIn(result)).containsExactly("Ada's sales by month", "Ada's top regions");
    }

    @Test
    void aToolTheCallersPolicyClosesIsNeitherListedNorRun() {
        McpStarterQuestionToolService tool = service(view());
        policyOpen = false;
        signInAs(ADA);

        assertThat(tool.listTools(ADA).path("tools")).isEmpty();
        JsonNode called = tool.callTool(ADA, TOOL, ADA);
        assertThat(called.path("isError").asBoolean()).isTrue();
        assertThat(called.path("content").path(0).path("text").asText()).isEqualTo("closed by Tool Policy");
        verifyNoInteractions(repository);
    }

    @Test
    void aListThatCannotBeReadIsEmptyNotAnError() throws Exception {
        StarterQuestionChatViewService broken = mock(StarterQuestionChatViewService.class);
        when(broken.forCaller()).thenThrow(new IllegalStateException("db down"));
        McpStarterQuestionToolService tool = service(broken);

        assertThat(questionsIn(tool.callTool(ADA, TOOL, ADA))).isEmpty();
    }

    // ── 라우터 조립 ─────────────────────────────────────────────────────────────

    private McpDataToolRouter router(McpStarterQuestionToolService starter) {
        McpDataPlaneService plane = mock(McpDataPlaneService.class);
        McpDataEndpointToolService endpoints = mock(McpDataEndpointToolService.class);
        McpNotificationToolService notifications = mock(McpNotificationToolService.class);
        McpVocToolService vocs = mock(McpVocToolService.class);
        JsonNode none = JsonMappers.DEFAULT.createObjectNode().set("tools", JsonMappers.DEFAULT.createArrayNode());
        when(plane.listTools(any(), any())).thenReturn(none);
        when(endpoints.listTools(any())).thenReturn(none);
        when(notifications.listTools(any())).thenReturn(none);
        when(vocs.listTools(any())).thenReturn(none);
        when(plane.knows(anyString())).thenReturn(false);
        when(endpoints.offersEndpointTool(any(), anyString())).thenReturn(false);
        // 가드레일은 호출을 그대로 통과시킨다 — 이 시험이 보는 것은 라우터의 배선이다.
        GuardrailService guardrail = mock(GuardrailService.class);
        when(guardrail.guard(any(McpSurface.class), any(), any(), anyString(), any(), any())).thenAnswer(inv ->
                inv.<Function<Map<String, Object>, JsonNode>>getArgument(5).apply(inv.getArgument(4)));
        McpDataToolRouter router = new McpDataToolRouter(plane, endpoints, notifications, vocs, guardrail, audit,
                settingService);
        router.setStarterQuestionService(starter);
        return router;
    }

    private static List<String> namesOf(JsonNode listed) {
        List<String> names = new ArrayList<>();
        listed.path("tools").forEach(t -> names.add(t.path("name").asText()));
        return names;
    }
}
