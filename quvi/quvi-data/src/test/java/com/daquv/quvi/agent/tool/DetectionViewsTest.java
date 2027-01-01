package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.settings.SettingBundle;
import com.daquv.quvi.agent.tool.settings.AnomalyWatchRulesSettingArea;
import com.daquv.quvi.agent.tool.settings.SettingAreas;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.controller.DetectionController;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.entity.AnomalyDetectedBy;
import com.daquv.quvi.entity.AnomalyRuleType;
import com.daquv.quvi.entity.AnomalySeverity;
import com.daquv.quvi.entity.DetectionStatus;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.anomaly.AnomalyRulesStore;
import com.daquv.quvi.service.anomaly.DetectionService;
import com.daquv.quvi.service.anomaly.DetectionService.DetectionRow;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — a Detection list the agent reads never looks more complete or more filtered than it is: a type or
 * range the screen would silently drop or refuse is rejected with the rule that failed, and a list cut short of what
 * matched says how many matched and how to see the rest.
 */
class DetectionViewsTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final DetectionController controller = mock(DetectionController.class);
    private final SettingService settings = mock(SettingService.class);
    private final ReadSettingAreasHandler handler = new ReadSettingAreasHandler(SettingBundle.PROSPECTOR, settings, new SettingAreas(List.of(new AnomalyWatchRulesSettingArea(
                    mock(DetectionService.class), mock(AnomalyRulesStore.class), mock(UniverseScopeGuard.class)))),
            List.of(new DetectionViews(controller)));

    @BeforeEach
    void signIn() {
        when(settings.universeIdOf("user1")).thenReturn(1L);
        UserFixtures.setAuthentication(UserFixtures.createUser("user1"), Set.of(QuviRole.AUDITOR));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void anUnknownTypeIsRejectedRatherThanReadAsNoFilter() throws Exception {
        JsonNode res = call(Map.of("type", "BULK"));

        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(res.path("error").path("message").asText()).contains("EXCESSIVE", "PATTERN");
    }

    @Test
    void aRangeLongerThanTheScreenAllowsIsRejected() throws Exception {
        JsonNode res = call(Map.of("from", "2026-01-01", "to", "2026-12-01"));

        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(res.path("error").path("message").asText()).contains("92");
    }

    @Test
    void aCutListSaysHowManyMatched() throws Exception {
        List<DetectionRow> rows = new ArrayList<>();
        for (long i = 1; i <= 5; i++) {
            rows.add(new DetectionRow(i, LocalDateTime.of(2026, 12, 1, 9, 0), "user1", AnomalyRuleType.EXCESSIVE,
                    "200 queries (threshold 150)", AnomalySeverity.MEDIUM, DetectionStatus.OPEN, null, null, null,
                    null, AnomalyDetectedBy.RULE, null));
        }
        DetectionService.Dashboard dashboard = new DetectionService.Dashboard(
                new DetectionService.Summary(700, 700, 9000, 3, 0), new int[7][24], List.of(), rows, 700, null, null);
        when(controller.dashboard(eq(LocalDate.of(2026, 11, 25)), eq(LocalDate.of(2026, 12, 1)), isNull(),
                eq("EXCESSIVE"))).thenReturn(ResponseEntity.ok(SuccessResponse.success(dashboard)));

        JsonNode res = call(Map.of("from", "2026-11-25", "to", "2026-12-01", "type", "EXCESSIVE", "size", 3));

        JsonNode body = res.path("data").path("body");
        assertThat(body.path("detectionTotal").asLong()).isEqualTo(700);
        assertThat(body.path("shown").asInt()).isEqualTo(3);
        assertThat(body.path("detections").size()).isEqualTo(3);
        assertThat(body.path("more").asText()).contains("3 of 700");
    }

    private JsonNode call(Map<String, Object> filters) throws Exception {
        AgentState state = new AgentState();
        state.setUserId("user1");
        Map<String, Object> args = new HashMap<>(Map.of("area", "anomalyWatchRules", "view", "detections",
                "filters", filters));
        return MAPPER.readTree(whenSuccess("ReadProspector", handler.execute(state, "ReadProspector", args)));
    }
}
