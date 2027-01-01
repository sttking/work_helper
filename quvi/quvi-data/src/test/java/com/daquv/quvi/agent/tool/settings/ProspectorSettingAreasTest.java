package com.daquv.quvi.agent.tool.settings;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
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
import com.daquv.quvi.dto.prospector.ProspectorSettings.Mode;
import com.daquv.quvi.dto.prospector.ProspectorSettings.Overlay;
import com.daquv.quvi.dto.prospector.ProspectorSettings.ReadScope;
import com.daquv.quvi.dto.prospector.ProspectorSettings.Resolved;
import com.daquv.quvi.dto.prospector.ProspectorSettings.Schedule;
import com.daquv.quvi.dto.prospector.ProspectorSettings.UniverseDefault;
import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.prospector.ProspectorReadsService;
import com.daquv.quvi.service.prospector.ProspectorSettingsService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — the agent changes a Universe's Prospector default and a Universe Admin's own Prospector overlay
 * only as a card a Universe Admin or System Admin presses, through the Prospector screen's own saves; the overlay
 * written is always the presser's own, its LLM is one of the choices the default opens, and no other role reads
 * either.
 */
class ProspectorSettingAreasTest {

    private static final String USER = "user1";
    private static final String PRESSER = "user2";
    private static final Long UNIVERSE = 1L;

    private final SettingService settings = mock(SettingService.class);
    private final ProspectorSettingsService service = mock(ProspectorSettingsService.class);
    private final ProspectorReadsService reads = mock(ProspectorReadsService.class);
    private final UniverseScopeGuard guard = mock(UniverseScopeGuard.class);
    private final SettingAreas areas = new SettingAreas(List.of(new ProspectorSettingArea(service, reads, guard),
            new ProspectorOverlaySettingArea(service, guard)));
    private AgentState state;

    @BeforeEach
    void setUp() {
        state = new AgentState();
        state.setUserId(USER);
        when(settings.universeIdOf(USER)).thenReturn(UNIVERSE);
        when(settings.universeIdOf(PRESSER)).thenReturn(UNIVERSE);
        when(service.readDefault(UNIVERSE)).thenReturn(new UniverseDefault(false,
                EnumSet.of(ReadScope.SIGNALLED, ReadScope.VOC), Schedule.NIGHTLY, null, List.of("model-a", "model-b"),
                EnumSet.allOf(Suggestion.Kind.class), null));
        when(service.readOverlay(anyString())).thenReturn(Overlay.EMPTY);
        when(service.resolve(anyString(), any())).thenReturn(Resolved.off());
    }

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theAgentsCallRaisesACardThatSaysEnablingResetsTheReadPositionAndWritesNothing() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);

        JsonNode data = edit("prospector", "set", Map.of("enabled", true)).path("data");

        assertThat(data.path("confirmRequired").asBoolean()).isTrue();
        assertThat(data.path("changes").get(0).path("to").asText()).isEqualTo("on");
        assertThat(data.toString()).contains("read position in this Universe is reset");
        verify(service, never()).saveDefault(anyLong(), any());
    }

    @Test
    void thePressSavesTheWholeDefaultKeepingTheItemsNotGiven() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);
        state.setConfirmCardApply(true);

        JsonNode res = edit("prospector", "set", Map.of("enabled", true,
                "schedule", Map.of("mode", "ON_ENTRY")));

        assertThat(res.path("error").isMissingNode()).as(res.toString()).isTrue();
        ArgumentCaptor<UniverseDefault> saved = ArgumentCaptor.forClass(UniverseDefault.class);
        verify(service).saveDefault(eq(UNIVERSE), saved.capture());
        assertThat(saved.getValue().enabled()).isTrue();
        assertThat(saved.getValue().schedule()).isEqualTo(new Schedule(Mode.ON_ENTRY, null));
        assertThat(saved.getValue().modelChoices()).containsExactly("model-a", "model-b");
        assertThat(saved.getValue().scope()).containsExactlyInAnyOrder(ReadScope.SIGNALLED, ReadScope.VOC);
    }

    @Test
    void thePressWritesThePressersOwnOverlay() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN, PRESSER);
        state.setUserId(PRESSER);
        state.setConfirmCardApply(true);

        JsonNode res = edit("prospectorOverlay", "set", Map.of("modelName", "model-b",
                "kinds", List.of("EVAL_CASE")));

        assertThat(res.path("error").isMissingNode()).as(res.toString()).isTrue();
        ArgumentCaptor<Overlay> saved = ArgumentCaptor.forClass(Overlay.class);
        verify(service).saveOverlay(eq(PRESSER), eq(UNIVERSE), saved.capture());
        assertThat(saved.getValue().modelName()).isEqualTo("model-b");
        assertThat(saved.getValue().kinds()).containsExactly(Suggestion.Kind.EVAL_CASE);
        assertThat(saved.getValue().scope()).isNull();
        verify(service, never()).saveOverlay(eq(USER), any(), any());
    }

    @Test
    void aModelTheDefaultDoesNotOpenIsRefusedWithTheOpenChoices() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);

        JsonNode res = edit("prospectorOverlay", "set", Map.of("modelName", "model-z"));

        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(res.toString()).contains("model-a").contains("model-b");
        verify(service, never()).saveOverlay(any(), any(), any());
    }

    @Test
    void deleteRemovesTheWholeOverlay() throws Exception {
        when(service.readOverlay(USER)).thenReturn(new Overlay(true, null, null, "model-a", null));
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        state.setConfirmCardApply(true);

        JsonNode res = edit("prospectorOverlay", "delete", Map.of());

        assertThat(res.path("error").isMissingNode()).as(res.toString()).isTrue();
        verify(service).saveOverlay(USER, UNIVERSE, Overlay.EMPTY);
    }

    @Test
    void noOtherRoleReadsOrChangesEither() throws Exception {
        authenticateAs(QuviRole.AUDITOR);
        state.setConfirmCardApply(true);

        JsonNode readDefault = get("prospector");
        JsonNode readOverlay = get("prospectorOverlay");
        JsonNode setDefault = edit("prospector", "set", Map.of("enabled", true));
        JsonNode setOverlay = edit("prospectorOverlay", "set", Map.of("off", true));

        assertThat(readDefault.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        assertThat(readOverlay.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        assertThat(setDefault.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        assertThat(setOverlay.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        verify(service, never()).saveDefault(anyLong(), any());
        verify(service, never()).saveOverlay(any(), any(), any());
    }

    private JsonNode get(String area) throws Exception {
        ReadSettingAreasHandler handler = new ReadSettingAreasHandler(SettingBundle.PROSPECTOR, settings, areas);
        return JsonMappers.DEFAULT.readTree(whenSuccess(ToolName.READ_PROSPECTOR.wire(), handler.execute(state, ToolName.READ_PROSPECTOR.wire(),
                Map.of("area", area))));
    }

    private JsonNode edit(String area, String op, Map<String, Object> values) throws Exception {
        Map<String, Object> args = new HashMap<>();
        args.put("area", area);
        args.put("op", op);
        args.put("values", values);
        args.put("confirm", true);
        EditSettingAreasHandler handler = new EditSettingAreasHandler(SettingBundle.PROSPECTOR, settings, areas);
        return JsonMappers.DEFAULT.readTree(whenSuccess(ToolName.EDIT_PROSPECTOR.wire(), handler.execute(state, ToolName.EDIT_PROSPECTOR.wire(), args)));
    }

    private static void authenticateAs(QuviRole role) {
        authenticateAs(role, USER);
    }

    private static void authenticateAs(QuviRole role, String userId) {
        User user = User.builder().userId(userId).userPwd("x").userNm(userId).build();
        QuviUserDetails details = new QuviUserDetails(user, EnumSet.of(role));
        SecurityContext ctx = new SecurityContextImpl();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        SecurityContextHolder.setContext(ctx);
    }
}
