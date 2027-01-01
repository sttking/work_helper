package com.daquv.quvi.agent.tool.settings;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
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
import com.daquv.quvi.entity.User;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.drift.DriftWatchService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — the agent changes a Universe's Drift Watch switch and its DB Source switches only as a card a
 * Universe Admin or System Admin presses, through the Drift tab's own save, keeping the switch it was not asked to
 * change; anyone who opens the tab reads them; no field runs a read or hides a flag.
 *
 * Rule: SL-C13, SL-I68
 */
class DriftWatchSettingAreaTest {

    private static final String USER = "user1";
    private static final Long UNIVERSE = 1L;

    private final SettingService settings = mock(SettingService.class);
    private final DriftWatchService service = mock(DriftWatchService.class);
    private final UniverseScopeGuard guard = mock(UniverseScopeGuard.class);
    private final SettingAreas areas = new SettingAreas(List.of(new DriftWatchSettingArea(service, guard)));
    private AgentState state;
    private boolean firstReadDue = false;

    @BeforeEach
    void setUp() {
        state = new AgentState();
        state.setUserId(USER);
        when(settings.universeIdOf(USER)).thenReturn(UNIVERSE);
        when(service.view(UNIVERSE)).thenAnswer(inv -> {
            List<Map<String, Object>> sources = new ArrayList<>();
            Map<String, Object> warehouse = source(5L, "warehouse", true);
            warehouse.put("reading", firstReadDue);
            sources.add(warehouse);
            sources.add(source(6L, "billing", false));
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("enabled", false);
            view.put("periodHours", 24L);
            view.put("lastRunAt", null);
            view.put("sources", sources);
            view.put("items", List.of());
            view.put("openCount", 0);
            return view;
        });
    }

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theAgentsCallRaisesACardAndWritesNothingEvenWithConfirm() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);

        JsonNode data = edit(Map.of("enabled", true)).path("data");

        assertThat(data.path("confirmRequired").asBoolean()).isTrue();
        assertThat(data.path("card").path("tool").asText()).isEqualTo("EditTable");
        assertThat(data.path("changes").get(0).path("to").asText()).isEqualTo("on");
        verify(service, never()).saveSettings(anyLong(), anyBoolean(), any());
    }

    @Test
    void thePressSavesThroughTheTabsSaveAndKeepsTheSourcesLeftOut() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);
        state.setConfirmCardApply(true);

        JsonNode res = edit(Map.of("enabled", true));

        assertThat(res.path("error").isMissingNode()).as(res.toString()).isTrue();
        verify(guard).requireUniverse(UNIVERSE);
        verify(service).saveSettings(eq(UNIVERSE), eq(true), eq(List.of(6L)));
    }

    @Test
    void onlyTheOperatorChangesItWhileAnyoneWhoOpensTheTabReadsIt() throws Exception {
        authenticateAs(QuviRole.SL_EDITOR);
        state.setConfirmCardApply(true);

        JsonNode res = edit(Map.of("enabled", true));
        JsonNode read = get().path("data").path("body");

        assertThat(res.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        verify(service, never()).saveSettings(anyLong(), anyBoolean(), any());
        assertThat(read.path("editable").isBoolean()).isTrue();
        assertThat(read.path("editable").asBoolean()).isFalse();
        assertThat(read.path("value").path("sources").get(1).path("enabled").asBoolean()).isFalse();
    }

    @Test
    void aDbSourceWhoseFirstReadIsDueIsReadingAndTheOpenCountIsNotANumber() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        firstReadDue = true;

        JsonNode read = get().path("data").path("body").path("value");

        assertThat(read.path("sources").get(0).path("lastRead").path("result").asText()).isEqualTo("READING");
        assertThat(read.path("openFlags").isNull()).isTrue();
    }

    @Test
    void anUnboundSourceAndRunNowOrIgnoreAreNotTaken() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        state.setConfirmCardApply(true);

        JsonNode unbound = edit(Map.of("disabledSources", List.of(9)));
        JsonNode runNow = edit(Map.of("runNow", true));
        JsonNode ignore = edit(Map.of("ignored", true));

        assertThat(unbound.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(unbound.toString()).contains("warehouse");
        assertThat(runNow.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(ignore.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        verify(service, never()).saveSettings(anyLong(), anyBoolean(), any());
    }

    private JsonNode get() throws Exception {
        ReadSettingAreasHandler handler = new ReadSettingAreasHandler(SettingBundle.SEMANTIC_LAYER, settings, areas);
        return JsonMappers.DEFAULT.readTree(whenSuccess(ToolName.LIST_TABLES.wire(), handler.execute(state, ToolName.LIST_TABLES.wire(),
                Map.of("area", "driftWatch"))));
    }

    private JsonNode edit(Map<String, Object> values) throws Exception {
        Map<String, Object> args = new HashMap<>();
        args.put("area", "driftWatch");
        args.put("op", "set");
        args.put("values", values);
        args.put("confirm", true);
        EditSettingAreasHandler handler = new EditSettingAreasHandler(SettingBundle.SEMANTIC_LAYER, settings, areas);
        // 카드의 [적용]을 흉내 낸 호출 — 그 결과는 MCP 에서 사람이 정한 뒤의 결과 안에만 실린다
        return JsonMappers.DEFAULT.readTree(handler.execute(state, ToolName.EDIT_TABLE.wire(), args));
    }

    private static Map<String, Object> source(Long id, String label, boolean enabled) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("universeSourceId", id);
        row.put("label", label);
        row.put("enabled", enabled);
        row.put("schemas", List.of("public"));
        row.put("lastRead", null);
        return row;
    }

    private static void authenticateAs(QuviRole role) {
        User user = User.builder().userId(USER).userPwd("x").userNm(USER).build();
        QuviUserDetails details = new QuviUserDetails(user, EnumSet.of(role));
        SecurityContext ctx = new SecurityContextImpl();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        SecurityContextHolder.setContext(ctx);
    }
}
