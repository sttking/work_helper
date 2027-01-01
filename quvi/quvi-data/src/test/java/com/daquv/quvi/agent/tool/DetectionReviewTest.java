package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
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
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.anomaly.AnomalyRulesStore;
import com.daquv.quvi.service.anomaly.DetectionService;
import com.daquv.quvi.service.anomaly.DetectionService.DetectionRow;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — reviewing a Detection from the agent writes nothing until a person presses the card: the agent's
 * call and a confirm it passes itself only raise the card, and where nobody can press one no card goes up. The press
 * runs the Prospector screen's write as the presser. A Detection on the person's own queries gets no card — another
 * Universe Admin reviews it.
 *
 * Rule: AW-I9, UX-I20, MSF-C16, UX-C3
 */
class DetectionReviewTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String ADMIN = "admin-1";

    private final DetectionController controller = mock(DetectionController.class);
    private final DetectionService service = mock(DetectionService.class);
    private final SettingService settings = mock(SettingService.class);
    private EditSettingAreasHandler handler;
    private AgentState state;

    @BeforeEach
    void setUp() {
        handler = new EditSettingAreasHandler(SettingBundle.PROSPECTOR, settings, new SettingAreas(List.of(new AnomalyWatchRulesSettingArea(service,
                mock(AnomalyRulesStore.class), mock(UniverseScopeGuard.class)))),
                List.of(new DetectionReview(controller, service)));
        when(settings.universeIdOf(ADMIN)).thenReturn(1L);
        state = new AgentState();
        state.setUserId(ADMIN);
        state.setVersionId(7L);
        UserFixtures.setAuthentication(UserFixtures.createUser(ADMIN), Set.of(QuviRole.UNIVERSE_ADMIN));
        when(service.detection(ADMIN, 12L)).thenReturn(row(12L, "user1", DetectionStatus.OPEN));
        when(service.detection(ADMIN, 13L)).thenReturn(row(13L, ADMIN, DetectionStatus.OPEN));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theFirstCallRaisesACardShowingTheDetectionAndWritesNothing() throws Exception {
        JsonNode res = call(args(12L, "FALSE_POSITIVE", null));

        verify(controller, never()).review(anyLong(), any());
        JsonNode data = res.path("data");
        assertThat(data.path("confirmRequired").asBoolean()).isTrue();
        assertThat(data.path("applied").asBoolean()).isFalse();
        assertThat(data.path("card").path("tool").asText()).isEqualTo("EditProspector");
        assertThat(data.path("card").path("arguments").path("op").asText()).isEqualTo("review");
        assertThat(data.path("card").path("arguments").has("confirm")).isFalse();
        JsonNode change = data.path("changes").get(0);
        assertThat(change.path("target").asText()).contains("#12", "user1", "OFF_HOURS", "HIGH");
        assertThat(change.path("from").asText()).isEqualTo("OPEN");
        assertThat(change.path("to").asText()).isEqualTo("FALSE_POSITIVE");
    }

    @Test
    void aConfirmTheAgentPassesItselfDoesNotWrite() throws Exception {
        JsonNode res = call(args(12L, "CONFIRMED", true));

        verify(controller, never()).review(anyLong(), any());
        assertThat(res.path("data").path("confirmRequired").asBoolean()).isTrue();
    }

    @Test
    void thePressRunsTheScreensWrite() throws Exception {
        state.setConfirmCardApply(true);
        when(controller.review(12L, Map.of("status", "CONFIRMED")))
                .thenReturn(ResponseEntity.ok(SuccessResponse.success(row(12L, "user1", DetectionStatus.CONFIRMED))));

        JsonNode res = call(args(12L, "CONFIRMED", true));

        verify(controller).review(12L, Map.of("status", "CONFIRMED"));
        assertThat(res.path("success").asBoolean()).isTrue();
        assertThat(res.path("data").path("detection").path("status").asText()).isEqualTo("CONFIRMED");
    }

    @Test
    void aDetectionOnThePersonsOwnQueriesGetsNoCard() throws Exception {
        JsonNode res = call(args(13L, "FALSE_POSITIVE", null));

        assertThat(res.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        assertThat(res.path("data").path("confirmRequired").asBoolean()).isFalse();
        verify(controller, never()).review(anyLong(), any());
    }

    @Test
    void whereNobodyCanPressACardNothingIsRaisedOrWritten() throws Exception {
        state.setWorkflowType(WorkflowType.BOT_TRIGGER);
        state.setConfirmCardApply(true);

        JsonNode res = call(args(12L, "CONFIRMED", true));

        assertThat(res.path("error").path("code").asText()).isEqualTo("TOOL_NOT_AVAILABLE");
        verify(controller, never()).review(anyLong(), any());
    }

    private JsonNode call(Map<String, Object> args) throws Exception {
        return MAPPER.readTree(whenSuccess("EditProspector", handler.execute(state, "EditProspector", args)));
    }

    // Reviewing is a button of the Prospector screen's Detections: EditResources area anomalyWatchRules, op review.
    private static Map<String, Object> args(Long id, String status, Boolean confirm) {
        Map<String, Object> a = new HashMap<>();
        a.put("area", "anomalyWatchRules");
        a.put("op", "review");
        a.put("id", String.valueOf(id));
        a.put("values", Map.of("status", status));
        if (confirm != null) {
            a.put("confirm", confirm);
        }
        return a;
    }

    private static DetectionRow row(Long id, String userId, DetectionStatus status) {
        return new DetectionRow(id, LocalDateTime.of(2026, 12, 1, 23, 10), userId, AnomalyRuleType.OFF_HOURS,
                "22~06 3 queries (threshold 1)", AnomalySeverity.HIGH, status, null, null, null, null,
                AnomalyDetectedBy.RULE, null);
    }
}
