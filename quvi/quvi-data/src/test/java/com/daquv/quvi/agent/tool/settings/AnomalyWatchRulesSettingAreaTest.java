package com.daquv.quvi.agent.tool.settings;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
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
import com.daquv.quvi.entity.User;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.anomaly.AnomalyFloor;
import com.daquv.quvi.service.anomaly.AnomalyRules;
import com.daquv.quvi.service.anomaly.AnomalyRulesStore;
import com.daquv.quvi.service.anomaly.DetectionService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — the agent changes a Universe's Anomaly Watch rules only as a card a Universe Admin or System
 * Admin presses, through the Prospector screen's own rule save, keeping every rule it was not asked to change; the
 * agent's call writes nothing, a value below the deployment floor and excluding one's own account are refused before
 * a card stands, and an Auditor reads the rules but cannot change them.
 */
class AnomalyWatchRulesSettingAreaTest {

    private static final String USER = "user1";
    private static final Long UNIVERSE = 1L;

    private final SettingService settings = mock(SettingService.class);
    private final DetectionService service = mock(DetectionService.class);
    private final AnomalyRulesStore store = mock(AnomalyRulesStore.class);
    private final UniverseScopeGuard guard = mock(UniverseScopeGuard.class);
    private final SettingAreas areas = new SettingAreas(List.of(
            new AnomalyWatchRulesSettingArea(service, store, guard)));
    private final List<AnomalyRules.Exclusion> stored = new ArrayList<>();
    private AgentState state;

    @BeforeEach
    void setUp() {
        state = new AgentState();
        state.setUserId(USER);
        when(settings.universeIdOf(USER)).thenReturn(UNIVERSE);
        stored.add(exclusion("svc-batch", "batch account", "user2"));
        when(store.loadEffective(UNIVERSE)).thenAnswer(inv -> {
            AnomalyRules rules = new AnomalyRules();
            rules.setExclusions(new ArrayList<>(stored));
            return rules;
        });
        AnomalyFloor floor = new AnomalyFloor();
        floor.setMaxDailyLimit(200);
        when(service.floor()).thenReturn(floor);
        when(service.saveRules(anyString(), any())).thenAnswer(inv -> inv.getArgument(1));
    }

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theAgentsCallRaisesACardWithCurrentAndNewAndWritesNothing() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);

        JsonNode data = edit(Map.of("enabled", true, "dailyLimit", 180)).path("data");

        assertThat(data.path("confirmRequired").asBoolean()).as(data.toString()).isTrue();
        assertThat(data.path("changes").toString())
                .contains("\"target\":\"enabled\",\"from\":\"off\",\"to\":\"on\"")
                .contains("\"target\":\"dailyLimit\",\"from\":\"150\",\"to\":\"180\"");
        verify(service, never()).saveRules(anyString(), any());
    }

    @Test
    void thePressSavesTheWholeRulesThroughTheScreensSaveKeepingWhatWasNotGiven() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);
        state.setConfirmCardApply(true);

        JsonNode res = edit(Map.of("enabled", true));

        assertThat(res.path("error").isMissingNode()).as(res.toString()).isTrue();
        verify(guard).requireUniverse(UNIVERSE);
        ArgumentCaptor<AnomalyRules> saved = ArgumentCaptor.forClass(AnomalyRules.class);
        verify(service).saveRules(eq(USER), saved.capture());
        assertThat(saved.getValue().isEnabled()).isTrue();
        assertThat(saved.getValue().getExcessive().getDailyLimit()).isEqualTo(150);
        assertThat(saved.getValue().getPattern().getWindowMinutes()).isEqualTo(10);
        assertThat(saved.getValue().getExclusions()).extracting(AnomalyRules.Exclusion::getUserId)
                .containsExactly("svc-batch");
    }

    @Test
    void aValueBelowTheDeploymentFloorIsRefusedWithTheFloorsValue() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);

        JsonNode cap = edit(Map.of("dailyLimit", 300));
        JsonNode reading = edit(Map.of("reviewEnabled", false));
        JsonNode emptyWindow = edit(Map.of("startHour", 6));

        assertThat(cap.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(cap.toString()).contains("at most 200").contains("anomalyWatchFloor");
        assertThat(reading.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(reading.toString()).contains("reviewEnabled");
        assertThat(emptyWindow.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        verify(service, never()).saveRules(anyString(), any());
    }

    @Test
    void oneCannotExcludeOneselfButAnotherOperatorsEntryForThemStays() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        JsonNode self = edit(Map.of("exclusions", List.of(Map.of("userId", USER, "reason", "me"))));

        stored.add(exclusion(USER, "load test account", "user2"));
        state.setConfirmCardApply(true);
        JsonNode kept = edit(Map.of("enabled", true));

        assertThat(self.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(self.toString()).contains("own account");
        assertThat(kept.path("error").isMissingNode()).as(kept.toString()).isTrue();
        ArgumentCaptor<AnomalyRules> saved = ArgumentCaptor.forClass(AnomalyRules.class);
        verify(service).saveRules(eq(USER), saved.capture());
        assertThat(saved.getValue().excludes(USER)).isTrue();
    }

    @Test
    void anAuditorReadsTheRulesButCannotChangeThem() throws Exception {
        authenticateAs(QuviRole.AUDITOR);
        state.setConfirmCardApply(true);

        JsonNode res = edit(Map.of("enabled", true));
        JsonNode read = get().path("data").path("body");

        assertThat(res.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        verify(service, never()).saveRules(anyString(), any());
        assertThat(read.path("editable").asBoolean(true)).isFalse();
        assertThat(read.path("value").path("dailyLimit").asInt()).isEqualTo(150);
        assertThat(read.path("value").path("exclusions").get(0).path("addedBy").asText()).isEqualTo("user2");
    }

    private JsonNode get() throws Exception {
        ReadSettingAreasHandler handler = new ReadSettingAreasHandler(SettingBundle.PROSPECTOR, settings, areas);
        return JsonMappers.DEFAULT.readTree(whenSuccess(ToolName.READ_PROSPECTOR.wire(), handler.execute(state, ToolName.READ_PROSPECTOR.wire(),
                Map.of("area", "anomalyWatchRules"))));
    }

    private JsonNode edit(Map<String, Object> values) throws Exception {
        Map<String, Object> args = new HashMap<>();
        args.put("area", "anomalyWatchRules");
        args.put("op", "set");
        args.put("values", values);
        args.put("confirm", true);
        EditSettingAreasHandler handler = new EditSettingAreasHandler(SettingBundle.PROSPECTOR, settings, areas);
        return JsonMappers.DEFAULT.readTree(whenSuccess(ToolName.EDIT_PROSPECTOR.wire(), handler.execute(state, ToolName.EDIT_PROSPECTOR.wire(), args)));
    }

    private static AnomalyRules.Exclusion exclusion(String userId, String reason, String addedBy) {
        AnomalyRules.Exclusion e = new AnomalyRules.Exclusion();
        e.setUserId(userId);
        e.setReason(reason);
        e.setAddedBy(addedBy);
        e.setAddedAt("2026-01-05T09:00");
        return e;
    }

    private static void authenticateAs(QuviRole role) {
        User user = User.builder().userId(USER).userPwd("x").userNm(USER).build();
        QuviUserDetails details = new QuviUserDetails(user, EnumSet.of(role));
        SecurityContext ctx = new SecurityContextImpl();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        SecurityContextHolder.setContext(ctx);
    }
}
