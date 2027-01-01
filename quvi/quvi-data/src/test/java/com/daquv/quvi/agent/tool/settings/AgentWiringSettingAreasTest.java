package com.daquv.quvi.agent.tool.settings;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageImpl;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;

import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.EditSettingAreasHandler;
import com.daquv.quvi.agent.tool.ReadSettingAreasHandler;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.context.PromptResponseDto;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.agent.NodeConfigEditService;
import com.daquv.quvi.service.agent.NodeConfigPatch;
import com.daquv.quvi.service.agent.NodeEditorService;
import com.daquv.quvi.service.agent.NodeEditorView;
import com.daquv.quvi.service.agent.NodeOverride;
import com.daquv.quvi.service.agent.NodeAgentGroup;
import com.daquv.quvi.service.agent.NodeRowView;
import com.daquv.quvi.service.agent.PromptChoiceView;
import com.daquv.quvi.service.agent.ToolChoiceView;
import com.daquv.quvi.service.prompt.PromptManagementService;
import com.daquv.quvi.service.responseformat.ResponseFormatManagementService;
import com.daquv.quvi.service.tooltuning.ResponseRule;
import com.daquv.quvi.service.tooltuning.ToolTuning;
import com.daquv.quvi.service.tooltuning.ToolTuningService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — node wiring, prompt and response format tags and Tool Tuning change from the agent only as a card
 * a Universe Admin or System Admin who also holds a Semantic Layer level presses, on the conversation's Branch and never on main, through the Agent
 * screen's own saves; the card alone writes nothing, and a field not passed keeps its current value. A tool the node
 * requires cannot be taken off by a card. A prompt description already stored on the node's row passes in either
 * prompt field, as the screen's save takes it.
 *
 * Rule: UX-A7
 * Rule: UX-C3
 * Rule: CTX-I10
 * Rule: PL-I11
 * Rule: PL-I7b
 */
class AgentWiringSettingAreasTest {

    private static final String USER = "user1";
    private static final Long UNIVERSE = 1L;
    private static final Long BRANCH = 9L;

    private final SettingService settings = mock(SettingService.class);
    private final NodeEditorService editor = mock(NodeEditorService.class);
    private final NodeConfigEditService configs = mock(NodeConfigEditService.class);
    private final PromptManagementService prompts = mock(PromptManagementService.class);
    private final ResponseFormatManagementService formats = mock(ResponseFormatManagementService.class);
    private final ToolTuningService tuning = mock(ToolTuningService.class);
    private final SettingAreas areas = new SettingAreas(List.of(
            new AgentNodesSettingArea(editor, configs),
            new AgentTagsSettingArea(prompts, formats),
            new ToolTuningSettingArea(tuning)));
    private AgentState state;

    @BeforeEach
    void setUp() {
        state = new AgentState();
        state.setUserId(USER);
        state.setVersionId(BRANCH);
        when(settings.universeIdOf(USER)).thenReturn(UNIVERSE);
        NodeOverride override = new NodeOverride();
        override.setMaxIterations(5);
        when(editor.editor(UNIVERSE, BRANCH, NodeType.QUVI_BOT)).thenReturn(view(NodeType.QUVI_BOT,
                true, List.of(tool("ListContexts", true), tool("EditEval", false)), override));
        when(editor.editor(UNIVERSE, BRANCH, NodeType.LABEL)).thenReturn(view(NodeType.LABEL,
                true, List.of(), null));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void onMainNoCardGoesUpAndNothingIsWritten() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN, QuviRole.SL_EDITOR);
        state.setBranchOpener((name, description) -> BRANCH);
        state.setConfirmCardApply(true);

        JsonNode nodes = edit("agentNodes", "update", "QUVI_BOT", Map.of("toolNames", List.of("EditEval")));
        JsonNode tuned = edit("toolTuning", "set", null, Map.of("descriptions", Map.of("EditEval", "x")));

        assertThat(nodes.path("error").path("code").asText()).isEqualTo("PRECONDITION_NOT_MET");
        assertThat(tuned.path("error").path("code").asText()).isEqualTo("PRECONDITION_NOT_MET");
        verify(editor, never()).apply(any(), any(), any(), any());
        verify(tuning, never()).replace(any(), any());
    }

    @Test
    void wiringAToolOntoTheAgentsNodeIsACardThatWritesNothingUntilPressed() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN, QuviRole.SL_EDITOR);

        JsonNode data = edit("agentNodes", "update", "QUVI_BOT",
                Map.of("toolNames", List.of("ListContexts", "EditEval"))).path("data");

        assertThat(data.path("confirmRequired").asBoolean()).isTrue();
        assertThat(data.path("changes").get(0).path("target").asText()).isEqualTo("toolNames added");
        assertThat(data.path("changes").get(0).path("to").asText()).isEqualTo("EditEval");
        assertThat(data.path("message").asText()).contains("the agent's own Node");
        assertThat(data.path("onBranch").asBoolean()).as("the card writes to the conversation's Branch").isTrue();
        verify(editor, never()).apply(any(), any(), any(), any());
    }

    // 이름을 바꾸기 전에 대화에 띄운 카드는 옛 area 이름을 들고 있다 — 그 카드가 같은 area 에 닿아야 남은 카드가 적용된다.
    @Test
    void aCardUnderTheFormerAreaNameReachesTheSameArea() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN, QuviRole.SL_EDITOR);

        JsonNode data = edit("pipelineNodes", "update", "QUVI_BOT",
                Map.of("toolNames", List.of("ListContexts", "EditEval"))).path("data");

        assertThat(data.path("confirmRequired").asBoolean()).isTrue();
        assertThat(data.path("changes").get(0).path("to").asText()).isEqualTo("EditEval");
    }

    @Test
    void aPressSavesThroughTheNodeEditorKeepingOverrideKeysNotPassed() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN, QuviRole.SL_EDITOR);
        state.setConfirmCardApply(true);

        Map<String, Object> override = new HashMap<>();
        override.put("temperature", 0.2);
        JsonNode res = edit("agentNodes", "update", "QUVI_BOT", Map.of("override", override));

        assertThat(res.path("error").isMissingNode()).as(res.toString()).isTrue();
        ArgumentCaptor<NodeConfigPatch> patch = ArgumentCaptor.forClass(NodeConfigPatch.class);
        verify(editor).apply(eq(UNIVERSE), eq(BRANCH), eq(NodeType.QUVI_BOT), patch.capture());
        assertThat(patch.getValue().toolNames()).isNull();
        assertThat(patch.getValue().override().getMaxIterations()).isEqualTo(5);
        assertThat(patch.getValue().override().getTemperature()).isEqualTo(0.2);
    }

    @Test
    void aToolOutsideTheNodesChoicesIsRefusedWithTheChoices() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN, QuviRole.SL_EDITOR);

        JsonNode res = edit("agentNodes", "update", "QUVI_BOT", Map.of("toolNames", List.of("DropEverything")));

        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(res.path("error").path("message").asText()).contains("DropEverything", "EditEval");
    }

    @Test
    void aPromptStoredOnTheRowPassesInEitherFieldEvenWhenNoLongerLive() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN, QuviRole.SL_EDITOR);
        when(editor.editor(UNIVERSE, BRANCH, NodeType.QUVI_BOT)).thenReturn(new NodeEditorView(
                NodeType.QUVI_BOT, "ctx", false, true, true, true, null, "stale",
                List.of(new PromptChoiceView("custom", ""), new PromptChoiceView("stale", "(!) not in this scope")),
                List.of(tool("EditEval", true)), null, 10, Map.of(), Map.of(),
                List.of(), List.of(), List.of(), List.of()));

        JsonNode moved = edit("agentNodes", "update", "QUVI_BOT",
                Map.of("systemPromptDescription", "", "userPromptDescription", "stale")).path("data");
        JsonNode typo = edit("agentNodes", "update", "QUVI_BOT", Map.of("userPromptDescription", "custm"));

        assertThat(moved.path("confirmRequired").asBoolean()).as(moved.toString()).isTrue();
        assertThat(moved.path("changes").get(1).path("target").asText()).isEqualTo("userPromptDescription");
        assertThat(moved.path("changes").get(1).path("to").asText()).isEqualTo("stale");
        assertThat(typo.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(typo.path("error").path("message").asText())
                .contains("custm", "custom", "stale (!) not in this scope");
        verify(editor, never()).apply(any(), any(), any(), any());
    }

    @Test
    void aListWithoutARequiredToolRaisesNoCard() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN, QuviRole.SL_EDITOR);
        when(editor.editor(UNIVERSE, BRANCH, NodeType.QUVI_BOT)).thenReturn(view(NodeType.QUVI_BOT,
                true, List.of(new ToolChoiceView("EditContext", "", "Settings", true, "", "", false, true),
                        tool("EditEval", false)), null));

        JsonNode res = edit("agentNodes", "update", "QUVI_BOT", Map.of("toolNames", List.of("EditEval")));

        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(res.path("error").path("message").asText()).contains("EditContext", "required");
        verify(editor, never()).apply(any(), any(), any(), any());
    }

    @Test
    void onlyAnOptionalNodeTurnsOffAndItTurnsOffThroughTheScreensDelete() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN, QuviRole.SL_EDITOR);
        state.setConfirmCardApply(true);

        JsonNode required = edit("agentNodes", "disable", "QUVI_BOT", Map.of());
        JsonNode optional = edit("agentNodes", "disable", "LABEL", Map.of());

        assertThat(required.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(optional.path("error").isMissingNode()).as(optional.toString()).isTrue();
        verify(configs).delete(UNIVERSE, BRANCH, NodeType.LABEL);
        verify(configs, never()).delete(UNIVERSE, BRANCH, NodeType.QUVI_BOT);
    }

    // incident: 2026-12 — a disabled optional node has no stored row (tools null), and reading agentNodes failed whole
    @Test
    void readingAgentNodesListsADisabledNodeWithoutToolNames() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);
        NodeRowView off = new NodeRowView(NodeType.ORCHESTRATOR, true, false, true, null, null, null, null,
                null, null, null);
        NodeRowView on = new NodeRowView(NodeType.QUVI_BOT, false, true, true, null, "ctx", null, null,
                List.of(), null, null);
        when(editor.groups(UNIVERSE, BRANCH)).thenReturn(List.of(
                new NodeAgentGroup(AgentType.ORCHESTRATOR, "", List.of(off, on))));

        JsonNode read = get("pipelineNodes");

        assertThat(read.path("error").isMissingNode()).as(read.toString()).isTrue();
        JsonNode nodes = read.path("data").path("body").path("value").path("nodes");
        assertThat(nodes).as(read.toString()).hasSize(2);
        assertThat(nodes.get(0).path("agentType").asText()).isEqualTo("ORCHESTRATOR");
        assertThat(nodes.get(0).path("enabled").asBoolean()).isFalse();
        assertThat(nodes.get(0).has("toolNames")).isFalse();
        assertThat(nodes.get(1).path("toolNames").isArray()).isTrue();
    }

    @Test
    void anEditorReadsTheWiringButCannotRaiseACard() throws Exception {
        authenticateAs(QuviRole.SL_EDITOR);
        when(editor.groups(UNIVERSE, BRANCH)).thenReturn(List.of());

        JsonNode read = get("pipelineNodes");
        JsonNode res = edit("agentNodes", "update", "QUVI_BOT", Map.of("toolNames", List.of("EditEval")));

        assertThat(read.path("error").isMissingNode()).as(read.toString()).isTrue();
        assertThat(res.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
    }

    @Test
    void anAdminWithoutASemanticLayerLevelReadsTheAreasAsNotEditableAndGetsNoCard() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        when(editor.groups(UNIVERSE, BRANCH)).thenReturn(List.of());

        JsonNode read = get("agentNodes");
        List<JsonNode> refused = List.of(
                edit("agentNodes", "update", "QUVI_BOT", Map.of("toolNames", List.of("ListContexts", "EditEval"))),
                edit("agentTags", "update", "prompt:sql_agent", Map.of("agentTypes", List.of("NL2SQL"))),
                edit("toolTuning", "set", null, Map.of("descriptions", Map.of("EditEval", "x"))));

        assertThat(read.path("data").path("body").path("editable").asBoolean(true)).as(read.toString()).isFalse();
        assertThat(refused).allSatisfy(res -> {
            assertThat(res.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
            assertThat(res.path("error").path("message").asText()).contains("SL_EDITOR");
        });
    }

    @Test
    void aPromptTagPressSetsTheTagsOfThatNameThroughTheScreensSave() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN, QuviRole.SL_EDITOR);
        state.setConfirmCardApply(true);
        PromptResponseDto p = new PromptResponseDto(41L, "sql_agent", "body", List.of(), "custom", List.of(), null,
                null);
        when(prompts.getPrompts(any(), any(), eq(BRANCH))).thenReturn(new PageImpl<>(List.of(p)));
        when(prompts.getPromptById(41L, BRANCH)).thenReturn(p);

        JsonNode res = edit("agentTags", "update", "prompt:sql_agent", Map.of("pipelineTypes", List.of("NL2SQL")));

        assertThat(res.path("error").isMissingNode()).as(res.toString()).isTrue();
        verify(prompts).updateAgentTypesOnly(41L, EnumSet.of(AgentType.NL2SQL), BRANCH);
    }

    @Test
    void aToolTuningPressReplacesTheWholeValueKeepingWhatWasNotPassed() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN, QuviRole.SL_EDITOR);
        state.setConfirmCardApply(true);
        ResponseRule rule = new ResponseRule("r1", "EditEval", "SUCCESS", null, ResponseRule.Mode.APPEND, "more");
        when(tuning.current(BRANCH)).thenReturn(new ToolTuning(Map.of("ListContexts", "old"), List.of(rule)));

        JsonNode res = edit("toolTuning", "set", null, Map.of("descriptions", Map.of("EditEval", "tuned")));

        assertThat(res.path("error").isMissingNode()).as(res.toString()).isTrue();
        ArgumentCaptor<ToolTuning> next = ArgumentCaptor.forClass(ToolTuning.class);
        verify(tuning).replace(eq(BRANCH), next.capture());
        assertThat(next.getValue().descriptions()).containsEntry("ListContexts", "old").containsEntry("EditEval", "tuned");
        assertThat(next.getValue().responses()).containsExactly(rule);
    }

    @Test
    void aToolTuningTheSaveWouldRefuseRaisesNoCard() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN, QuviRole.SL_EDITOR);
        when(tuning.current(BRANCH)).thenReturn(ToolTuning.EMPTY);

        JsonNode res = edit("toolTuning", "set", null, Map.of("responses",
                List.of(Map.of("id", "r1", "tool", "EditEval", "code", "SUCCESS", "mode", "REPLACE", "text", "x"))));

        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        verify(tuning, never()).replace(anyLong(), any());
    }

    private static NodeEditorView view(NodeType node, boolean enabled, List<ToolChoiceView> tools,
                                       NodeOverride override) {
        return new NodeEditorView(node, "ctx", node.isOptional(), enabled, !tools.isEmpty(), false, null, "custom",
                List.of(new PromptChoiceView("custom", "")), tools, override, 10, Map.of(), Map.of(),
                List.of(), List.of(), List.of(), List.of());
    }

    private static ToolChoiceView tool(String name, boolean on) {
        return new ToolChoiceView(name, "", "Settings", on, "", "", false, false);
    }

    private JsonNode get(String area) throws Exception {
        ReadSettingAreasHandler handler = new ReadSettingAreasHandler(SettingBundle.CONTEXT, settings, areas);
        return JsonMappers.DEFAULT.readTree(whenSuccess(ToolName.LIST_CONTEXTS.wire(), handler.execute(state, ToolName.LIST_CONTEXTS.wire(), Map.of("area", area))));
    }

    private JsonNode edit(String area, String op, String id, Map<String, Object> values) throws Exception {
        Map<String, Object> args = new HashMap<>();
        args.put("area", area);
        args.put("op", op);
        if (id != null) {
            args.put("id", id);
        }
        args.put("values", values);
        args.put("confirm", true);
        EditSettingAreasHandler handler = new EditSettingAreasHandler(SettingBundle.CONTEXT, settings, areas);
        return JsonMappers.DEFAULT.readTree(whenSuccess(ToolName.EDIT_CONTEXT.wire(), handler.execute(state, ToolName.EDIT_CONTEXT.wire(), args)));
    }

    private static void authenticateAs(QuviRole first, QuviRole... more) {
        User user = User.builder().userId(USER).userPwd("x").userNm(USER).build();
        QuviUserDetails details = new QuviUserDetails(user, EnumSet.of(first, more));
        SecurityContext ctx = new SecurityContextImpl();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        SecurityContextHolder.setContext(ctx);
    }
}
