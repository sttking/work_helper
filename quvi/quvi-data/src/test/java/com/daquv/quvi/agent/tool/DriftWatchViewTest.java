package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.settings.SettingBundle;
import com.daquv.quvi.agent.tool.settings.DriftWatchSettingArea;
import com.daquv.quvi.agent.tool.settings.SettingAreas;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.controller.SlDriftWatchController;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.drift.DriftRead;
import com.daquv.quvi.service.sl.drift.DriftReadResult;
import com.daquv.quvi.service.sl.drift.DriftWatchService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — the agent reads Drift Watch as the Drift tab shows it: a DB Source whose read failed reads as failed,
 * with its reason, not as one where nothing was found; open Drift is listed unless another status is asked for; and while
 * Drift Watch is off no Drift is listed.
 *
 * Rule: SL-C13
 */
class DriftWatchViewTest {

    private static final String USER = "user1";
    private static final Long UNIVERSE = 1L;

    private final SettingService settings = mock(SettingService.class);
    private final DriftWatchService service = mock(DriftWatchService.class);
    private final UniverseScopeGuard scopeGuard = mock(UniverseScopeGuard.class);
    private final ReadSettingAreasHandler handler = new ReadSettingAreasHandler(SettingBundle.SEMANTIC_LAYER, settings, new SettingAreas(List.of(new DriftWatchSettingArea(service, scopeGuard))),
            List.of(new DriftWatchView(new SlDriftWatchController(scopeGuard, service))));
    private AgentState state;
    private boolean enabled = true;
    private boolean firstReadDue = false;

    @BeforeEach
    void setUp() {
        state = new AgentState();
        state.setUserId(USER);
        when(settings.universeIdOf(USER)).thenReturn(UNIVERSE);
        when(service.view(UNIVERSE)).thenAnswer(inv -> view());
        UserFixtures.setAuthentication(UserFixtures.createCustomerUser(), Set.of(QuviRole.AUDITOR));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aFailedReadIsShownWithItsReasonBesideTheOpenDrift() throws Exception {
        JsonNode data = read(Map.of());

        JsonNode failed = data.path("sources").get(1);
        assertThat(failed.path("lastRead").path("result").asText()).isEqualTo("FAILED");
        assertThat(failed.path("lastRead").path("reason").asText()).isEqualTo("permission denied");
        assertThat(data.path("total").asInt()).isEqualTo(1);
        assertThat(data.path("items").get(0).path("status").asText()).isEqualTo("OPEN");
        assertThat(read(Map.of("status", "resolved")).path("items").get(0).path("key").asText())
                .isEqualTo("b");
    }

    @Test
    void aDbSourceWhoseFirstReadIsDueIsReadingAndTheOpenCountIsNotANumber() throws Exception {
        firstReadDue = true;

        JsonNode data = read(Map.of());

        assertThat(data.path("sources").get(0).path("lastRead").path("result").asText()).isEqualTo("READING");
        assertThat(data.path("sources").get(1).path("lastRead").path("result").asText()).isEqualTo("FAILED");
        assertThat(data.path("openCount").isNull()).isTrue();
    }

    @Test
    void whileOffNoDriftIsListed() throws Exception {
        enabled = false;

        JsonNode data = read(Map.of());

        assertThat(data.path("enabled").asBoolean()).isFalse();
        assertThat(data.has("items")).isFalse();
    }

    private JsonNode read(Map<String, Object> filters) throws Exception {
        Map<String, Object> args = new HashMap<>(Map.of("area", "driftWatch", "view", "drift", "filters", filters));
        return JsonMappers.DEFAULT.readTree(whenSuccess("ListTables", handler.execute(state, "ListTables", args))).path("data").path("body");
    }

    private Map<String, Object> view() {
        List<Map<String, Object>> sources = new ArrayList<>();
        Map<String, Object> warehouse = source(5L, "warehouse", new DriftRead(LocalDateTime.of(2026, 12, 1, 3, 0),
                DriftReadResult.READ, 40, null));
        warehouse.put("reading", firstReadDue);
        sources.add(warehouse);
        sources.add(source(6L, "billing", new DriftRead(LocalDateTime.of(2026, 12, 1, 3, 0), DriftReadResult.FAILED,
                0, "permission denied")));
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("enabled", enabled);
        view.put("periodHours", 24L);
        view.put("lastRunAt", null);
        view.put("sources", sources);
        view.put("items", List.of(item("a", "OPEN"), item("b", "RESOLVED")));
        view.put("openCount", firstReadDue ? 0 : 1);
        return view;
    }

    private static Map<String, Object> source(Long id, String label, DriftRead read) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("universeSourceId", id);
        row.put("label", label);
        row.put("enabled", true);
        row.put("lastRead", read);
        return row;
    }

    private static Map<String, Object> item(String key, String status) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("key", key);
        item.put("kind", "COLUMN_GONE");
        item.put("status", status);
        return item;
    }
}
