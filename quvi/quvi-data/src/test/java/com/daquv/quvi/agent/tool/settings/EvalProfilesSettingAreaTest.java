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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
import com.daquv.quvi.dto.eval.EvalProfileDto;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.eval.EvalProfileService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — the agent writes a Universe's Eval Profiles only as a card a System Admin presses, through the
 * Eval screen's own save and delete; everyone who opens Eval reads them; the card shows each Request
 * Attribute's current and new value, and what the save would refuse (a bad or folded name, a rename, an Eval Profile a
 * live Eval Case names) is refused before a card is raised.
 *
 * Rule: AS-A4, TI-I85
 */
class EvalProfilesSettingAreaTest {

    private static final String USER = "user1";
    private static final Long UNIVERSE = 1L;

    private final SettingService settings = mock(SettingService.class);
    private final EvalProfileService service = mock(EvalProfileService.class);
    private final UniverseScopeGuard guard = mock(UniverseScopeGuard.class);
    private final SettingAreas areas = new SettingAreas(List.of(
            new EvalProfilesSettingArea(service, guard)));
    private AgentState state;

    @BeforeEach
    void setUp() {
        state = new AgentState();
        state.setUserId(USER);
        when(settings.universeIdOf(USER)).thenReturn(UNIVERSE);
        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put("deptCd", "0215");
        attributes.put("branches", List.of("B10", "C10"));
        when(service.list(UNIVERSE)).thenReturn(List.of(new EvalProfileDto("branch_mgr", attributes)));
    }

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theAgentsCallShowsCurrentAndNewValuesAndWritesNothing() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);

        JsonNode data = edit("update", "branch_mgr", Map.of("attributes",
                Map.of("deptCd", "0215", "branches", List.of("B10")))).path("data");

        assertThat(data.path("confirmRequired").asBoolean()).as(data.toString()).isTrue();
        assertThat(data.path("changes")).hasSize(1);
        assertThat(data.path("changes").get(0).path("target").asText()).isEqualTo("branches");
        assertThat(data.path("changes").get(0).path("from").asText()).isEqualTo("[B10, C10]");
        assertThat(data.path("changes").get(0).path("to").asText()).isEqualTo("[B10]");
        verify(service, never()).save(anyLong(), anyString(), any());
    }

    @Test
    void thePressSavesThroughTheScreensSave() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);
        state.setConfirmCardApply(true);
        Map<String, Object> values = Map.of("region", List.of("east"));
        when(service.save(eq(UNIVERSE), eq("east_only"), any())).thenReturn(new EvalProfileDto("east_only", values));

        JsonNode res = edit("add", null, Map.of("name", "east_only", "attributes", values));

        assertThat(res.path("error").isMissingNode()).as(res.toString()).isTrue();
        assertThat(res.path("data").path("result").path("id").asText()).isEqualTo("east_only");
        verify(guard).requireUniverse(UNIVERSE);
    }

    @Test
    void anyoneWhoOpensEvalReadsButOnlyASystemAdminWrites() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        state.setConfirmCardApply(true);

        JsonNode res = edit("delete", "branch_mgr", Map.of());
        authenticateAs(QuviRole.AUDITOR);
        JsonNode read = get().path("data").path("body");

        assertThat(res.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        verify(service, never()).delete(anyLong(), anyString());
        assertThat(read.path("editable").asBoolean()).isFalse();
        assertThat(read.path("value").path("profiles").get(0).path("attributes").path("deptCd").asText())
                .isEqualTo("0215");
    }

    @Test
    void whatTheSaveRefusesIsRefusedBeforeACard() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);
        state.setConfirmCardApply(true);
        when(service.referencingCases(UNIVERSE, "branch_mgr")).thenReturn(2L);

        JsonNode badName = edit("add", null, Map.of("name", "east-only", "attributes", Map.of("a", "1")));
        JsonNode folded = edit("add", null, Map.of("name", "east_only",
                "attributes", Map.of("dept_cd", "1", "DeptCd", "2")));
        JsonNode existing = edit("add", null, Map.of("name", "branch_mgr", "attributes", Map.of("a", "1")));
        JsonNode rename = edit("update", "branch_mgr", Map.of("name", "branch_head", "attributes", Map.of("a", "1")));
        JsonNode inUse = edit("delete", "branch_mgr", Map.of());

        assertThat(badName.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(folded.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(existing.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(rename.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(inUse.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(inUse.toString()).contains("2 Eval Case");
        verify(service, never()).save(anyLong(), anyString(), any());
        verify(service, never()).delete(anyLong(), anyString());
    }

    private JsonNode get() throws Exception {
        ReadSettingAreasHandler handler = new ReadSettingAreasHandler(SettingBundle.EVAL, settings, areas);
        return JsonMappers.DEFAULT.readTree(whenSuccess(ToolName.READ_EVAL.wire(), handler.execute(state, ToolName.READ_EVAL.wire(),
                Map.of("area", "evalProfiles"))));
    }

    private JsonNode edit(String op, String id, Map<String, Object> values) throws Exception {
        Map<String, Object> args = new HashMap<>();
        args.put("area", "evalProfiles");
        args.put("op", op);
        if (id != null) {
            args.put("id", id);
        }
        args.put("values", values);
        args.put("confirm", true);
        EditSettingAreasHandler handler = new EditSettingAreasHandler(SettingBundle.EVAL, settings, areas);
        return JsonMappers.DEFAULT.readTree(whenSuccess(ToolName.EDIT_EVAL.wire(), handler.execute(state, ToolName.EDIT_EVAL.wire(), args)));
    }

    private static void authenticateAs(QuviRole role) {
        User user = User.builder().userId(USER).userPwd("x").userNm(USER).build();
        QuviUserDetails details = new QuviUserDetails(user, EnumSet.of(role));
        SecurityContext ctx = new SecurityContextImpl();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        SecurityContextHolder.setContext(ctx);
    }
}
