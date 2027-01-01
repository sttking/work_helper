package com.daquv.quvi.agent.tool.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.EditSettingAreasHandler;
import com.daquv.quvi.agent.tool.ReadSettingAreasHandler;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.sl.SemanticContextListDto;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.AgentCustomContextStatus;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.sl.SemanticContextQueryService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — turning a Version's custom context on or off and moving where it loads are a person's card,
 * written on the conversation's Branch: the agent's call writes nothing, main is refused until a Branch is open, Semantic
 * Context is changed only in its own area and anything else only outside it, the card names the Memory that turning one
 * on turns off, and the press is gated by the Semantic Layer level alone — a Universe Admin without it is refused, and
 * an Editor who cannot open the Agent screen still presses it.
 *
 * Rule: ACC-C4, ACC-C6, ACC-I7c, ACC-I24, SL-C12, UX-C3
 */
class VersionCustomContextSettingAreasTest {

    private static final String USER = "user1";
    private static final Long UNIVERSE = 1L;
    private static final Long BRANCH = 9L;

    private final SettingService settings = mock(SettingService.class);
    private final AgentCustomContextService service = mock(AgentCustomContextService.class);
    private final SemanticContextQueryService queryService = mock(SemanticContextQueryService.class);
    private final ContextVersionResolver versionResolver = mock(ContextVersionResolver.class);
    private final UniverseScopeGuard guard = mock(UniverseScopeGuard.class);
    private final SettingAreas areas = new SettingAreas(List.of(
            new CustomContextSettingArea(service, guard),
            new SemanticContextSettingArea(service, queryService, versionResolver, guard)));
    private AgentState state;

    @BeforeEach
    void setUp() {
        state = new AgentState();
        state.setUserId(USER);
        state.setVersionId(BRANCH);
        when(settings.universeIdOf(USER)).thenReturn(UNIVERSE);
        when(versionResolver.resolve(BRANCH)).thenReturn(BRANCH);
        when(service.list(BRANCH)).thenAnswer(inv -> List.of(
                item(11L, AgentCustomContextKind.MEMORY, "Fiscal year", true, NodeType.SCHEMA_LINKING),
                item(12L, AgentCustomContextKind.MEMORY, "Join hints", false, NodeType.SCHEMA_LINKING),
                item(13L, AgentCustomContextKind.SKILL, "Revenue rule", true, NodeType.SQL_AGENT),
                item(14L, AgentCustomContextKind.MEMORY, "Margin note", false, NodeType.SQL_AGENT,
                        NodeType.SCHEMA_LINKING)));
        when(service.setUniverseItemActive(12L, BRANCH, true)).thenReturn(List.of("Fiscal year"));
        when(queryService.list(BRANCH)).thenReturn(new SemanticContextListDto(List.of(
                new SemanticContextListDto.Item(13L, "SKILL", "Revenue rule", "when revenue is asked", true, "*",
                        List.of("NL2SQL"), List.of("SQL_AGENT"), "body", List.of(), List.of())),
                new SemanticContextListDto.Applicability(true, true)));
    }

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theAgentsCallRaisesACardNamingTheMemoryItTurnsOffAndWritesNothing() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN, QuviRole.SL_EDITOR);

        JsonNode data = edit("customContext", "enable", "Join hints", Map.of()).path("data");

        assertThat(data.path("confirmRequired").asBoolean()).as(data.toString()).isTrue();
        assertThat(data.toString()).contains("Join hints", "Fiscal year", "Branch");
        verify(service, never()).setUniverseItemActive(anyLong(), anyLong(), anyBoolean());
    }

    @Test
    void thePressTurnsItOnThroughTheAgentScreensCallAndReportsWhatWentOff() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN, QuviRole.SL_EDITOR);
        state.setConfirmCardApply(true);

        JsonNode res = edit("customContext", "enable", "Join hints", Map.of());

        assertThat(res.path("error").isMissingNode()).as(res.toString()).isTrue();
        verify(guard).requireVersion(BRANCH);
        verify(service).setUniverseItemActive(12L, BRANCH, true);
        assertThat(res.path("data").path("result").path("turnedOff").toString()).contains("Fiscal year");
    }

    @Test
    void thePressMovesWhereItLoadsAndLeavesWhatWasNotGiven() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN, QuviRole.SL_EDITOR);
        state.setConfirmCardApply(true);

        JsonNode res = edit("customContext", "update", "Fiscal year",
                Map.of("nodes", List.of("SCHEMA_LINKING", "LABEL")));

        assertThat(res.path("error").isMissingNode()).as(res.toString()).isTrue();
        verify(service).updateUniverseItemScope(11L, BRANCH, null,
                EnumSet.of(NodeType.SCHEMA_LINKING, NodeType.LABEL));
    }

    @Test
    void semanticContextIsNotChangedAsCustomContextNorMovedIntoIt() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN, QuviRole.SL_EDITOR);
        state.setConfirmCardApply(true);

        JsonNode semantic = edit("customContext", "disable", "Revenue rule", Map.of());
        JsonNode into = edit("customContext", "update", "Fiscal year", Map.of("nodes", List.of("SQL_AGENT")));

        assertThat(semantic.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(semantic.path("error").path("message").asText()).contains("semanticContext");
        assertThat(into.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(into.path("error").path("message").asText()).contains("semanticContext");
        verify(service, never()).setUniverseItemActive(anyLong(), anyLong(), anyBoolean());
        verify(service, never()).updateUniverseItemScope(anyLong(), anyLong(), any(), any());
    }

    @Test
    void aUniverseAdminWithoutTheEditorRoleIsRefused() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        state.setConfirmCardApply(true);

        JsonNode custom = edit("customContext", "enable", "Join hints", Map.of());
        JsonNode semantic = edit("semanticContext", "disable", "Revenue rule", Map.of());

        assertThat(custom.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        assertThat(custom.path("error").path("message").asText()).contains("SL_EDITOR");
        assertThat(semantic.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        verify(service, never()).setUniverseItemActive(anyLong(), anyLong(), anyBoolean());
        verify(service, never()).setSemanticContextActive(anyLong(), anyLong(), anyBoolean());
    }

    @Test
    void anEditorWithoutUniverseAdminTurnsItOnThoughTheAgentScreenIsClosedToThem() throws Exception {
        authenticateAs(QuviRole.SL_EDITOR);
        state.setConfirmCardApply(true);

        JsonNode res = edit("customContext", "enable", "Join hints", Map.of());

        assertThat(res.path("error").isMissingNode()).as(res.toString()).isTrue();
        verify(service).setUniverseItemActive(12L, BRANCH, true);
    }

    @Test
    void onMainBothAreasAskForABranchAndWriteNothing() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN, QuviRole.SL_EDITOR);
        state.setBranchOpener((name, description) -> 10L);
        state.setConfirmCardApply(true);

        JsonNode custom = edit("customContext", "enable", "Join hints", Map.of());
        JsonNode semantic = edit("semanticContext", "disable", "Revenue rule", Map.of());

        assertThat(custom.path("error").path("code").asText()).isEqualTo("PRECONDITION_NOT_MET");
        assertThat(custom.path("error").path("message").asText()).contains("CreateBranch");
        assertThat(semantic.path("error").path("code").asText()).isEqualTo("PRECONDITION_NOT_MET");
        verify(service, never()).setUniverseItemActive(anyLong(), anyLong(), anyBoolean());
        verify(service, never()).setSemanticContextActive(anyLong(), anyLong(), anyBoolean());
    }

    @Test
    void semanticContextIsTurnedOffAndPlacedThroughTheSemanticLayerTabsCallKeepingItsText() throws Exception {
        authenticateAs(QuviRole.SL_EDITOR);
        state.setConfirmCardApply(true);

        JsonNode off = edit("semanticContext", "disable", "Revenue rule", Map.of());
        JsonNode moved = edit("semanticContext", "update", "Revenue rule",
                Map.of("nodes", List.of("SQL_AGENT", "SCHEMA_LINKING")));

        assertThat(off.path("error").isMissingNode()).as(off.toString()).isTrue();
        assertThat(moved.path("error").isMissingNode()).as(moved.toString()).isTrue();
        verify(service).setSemanticContextActive(13L, BRANCH, false);
        verify(service).editSemanticContext(13L, BRANCH, null, null, null, null,
                EnumSet.of(NodeType.SQL_AGENT, NodeType.SCHEMA_LINKING));
    }

    @Test
    void semanticContextRefusesWhatWouldReachOutsideIt() throws Exception {
        authenticateAs(QuviRole.SL_EDITOR);
        state.setConfirmCardApply(true);

        JsonNode dropped = edit("semanticContext", "update", "Revenue rule", Map.of("nodes", List.of("SCHEMA_LINKING")));
        JsonNode other = edit("semanticContext", "enable", "Join hints", Map.of());
        JsonNode rival = edit("semanticContext", "enable", "Margin note", Map.of());

        assertThat(dropped.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(other.path("error").path("message").asText()).contains("customContext");
        assertThat(rival.path("error").path("message").asText()).contains("Fiscal year", "customContext");
        verify(service, never()).editSemanticContext(anyLong(), anyLong(), any(), any(), any(), any(), any());
        verify(service, never()).setSemanticContextActive(anyLong(), anyLong(), anyBoolean());
    }

    @Test
    void aReaderSeesBothListsKeyedByNameWithSemanticContextMarked() throws Exception {
        authenticateAs(QuviRole.AUDITOR);

        JsonNode custom = get("customContext").path("data").path("body");
        JsonNode semantic = get("semanticContext").path("data").path("body");

        assertThat(custom.path("editable").asBoolean()).isFalse();
        JsonNode items = custom.path("value").path("items");
        assertThat(items.get(0).path("id").asText()).isEqualTo("Fiscal year");
        assertThat(items.get(2).path("semanticContext").asBoolean()).isTrue();
        assertThat(items.get(0).has("body")).isFalse();
        assertThat(semantic.path("value").path("items").get(0).path("id").asText()).isEqualTo("Revenue rule");
    }

    // rejectOutsideSemanticSchema 는 Version 도구가, custom·semantic context 는 Context 도구가 받는다.
    private SettingBundle bundleOf(String area) {
        return areas.find(area).map(SettingArea::bundle).orElse(SettingBundle.RESOURCES);
    }

    private JsonNode get(String area) throws Exception {
        SettingBundle bundle = bundleOf(area);
        ReadSettingAreasHandler handler = new ReadSettingAreasHandler(bundle, settings, areas);
        return JsonMappers.DEFAULT.readTree(handler.execute(state, bundle.read().wire(), Map.of("area", area)));
    }

    private JsonNode edit(String area, String op, String id, Map<String, Object> values) throws Exception {
        Map<String, Object> args = new HashMap<>();
        args.put("area", area);
        args.put("op", op);
        args.put("id", id);
        args.put("values", values);
        args.put("confirm", true);
        SettingBundle bundle = bundleOf(area);
        EditSettingAreasHandler handler = new EditSettingAreasHandler(bundle, settings, areas);
        return JsonMappers.DEFAULT.readTree(handler.execute(state, bundle.edit().wire(), args));
    }

    private static AgentCustomContext item(Long id, AgentCustomContextKind kind, String title, boolean on,
                                           NodeType... nodes) {
        AgentCustomContext item = AgentCustomContext.builder().id(id).versionId(BRANCH)
                .ownerType(AgentCustomContextOwnerType.UNIVERSE).ownerKey(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY)
                .kind(kind).title(title).description(kind == AgentCustomContextKind.SKILL ? "when it applies" : null)
                .status(on ? AgentCustomContextStatus.ACTIVE : AgentCustomContextStatus.DEACTIVE).build();
        item.setBody("body of " + title);
        item.setAgentTypes(EnumSet.of(AgentType.NL2SQL));
        item.setNodes(Set.of(nodes));
        return item;
    }

    private static void authenticateAs(QuviRole... roles) {
        User user = User.builder().userId(USER).userPwd("x").userNm(USER).build();
        QuviUserDetails details = new QuviUserDetails(user, EnumSet.copyOf(List.of(roles)));
        SecurityContext ctx = new SecurityContextImpl();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        SecurityContextHolder.setContext(ctx);
    }
}
