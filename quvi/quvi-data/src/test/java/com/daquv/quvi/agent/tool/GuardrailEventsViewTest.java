package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.settings.McpGuardrailEventsSettingArea;
import com.daquv.quvi.agent.tool.settings.SettingAreas;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.controller.GuardrailController;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.guardrail.GuardrailPolicyService;
import com.daquv.quvi.service.guardrail.GuardrailScope;
import com.daquv.quvi.service.guardrail.GuardrailService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — the agent reads the Guardrail Events with the Events list's rule filter and paging: a rule row id
 * narrows the Events to that rule in its own layer, the pages past the newest are reached through nextPage, and a rule
 * id without its layer is refused rather than read as the deployment layer's.
 *
 * Rule: UX-C3
 */
class GuardrailEventsViewTest {

    private static final String USER = "user1";
    private static final GuardrailScope.Viewer VIEWER = new GuardrailScope.Viewer(false, 1L);

    private final SettingService settings = mock(SettingService.class);
    private final GuardrailService guardrails = mock(GuardrailService.class);
    private final GuardrailScope scope = mock(GuardrailScope.class);
    private final ReadSettingAreasHandler handler = new ReadSettingAreasHandler(settings,
            new SettingAreas(List.of(new McpGuardrailEventsSettingArea(guardrails, scope))),
            List.of(new GuardrailEventsView(new GuardrailController(mock(GuardrailPolicyService.class), guardrails,
                    scope))));
    private final AgentState state = new AgentState();

    @BeforeEach
    void setUp() {
        state.setUserId(USER);
        when(settings.universeIdOf(USER)).thenReturn(1L);
        when(scope.viewer()).thenReturn(VIEWER);
        when(guardrails.events(VIEWER, null, null, 0, GuardrailEventsView.DEFAULT_SIZE))
                .thenReturn(new GuardrailService.EventPage(List.of(event(90L, "rate")), 90, 2));
        when(guardrails.events(VIEWER, GuardrailScope.UNIVERSE, "pii", 1, 20))
                .thenReturn(new GuardrailService.EventPage(List.of(event(7L, "pii")), 41, 3));
        when(guardrails.events(VIEWER, GuardrailScope.UNIVERSE, "pii", 2, 20))
                .thenReturn(new GuardrailService.EventPage(List.of(event(3L, "pii")), 41, 3));
        UserFixtures.setAuthentication(UserFixtures.createCustomerUser(), Set.of(QuviRole.UNIVERSE_ADMIN));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void oneRulesOlderEventsAreReachedPageByPage() throws Exception {
        JsonNode second = body(Map.of("rule", "universe:pii", "page", 1, "size", 20));

        assertThat(second.path("rows").get(0).path("id").asLong()).isEqualTo(7L);
        assertThat(second.path("rows").get(0).path("ruleId").asText()).isEqualTo("pii");
        assertThat(second.path("totalElements").asLong()).isEqualTo(41);
        assertThat(second.path("nextPage").asInt()).isEqualTo(2);

        JsonNode last = body(Map.of("rule", "universe:pii", "page", 2, "size", 20));

        assertThat(last.path("rows").get(0).path("id").asLong()).isEqualTo(3L);
        assertThat(last.path("nextPage").isNull()).isTrue();
    }

    @Test
    void withoutFiltersItIsTheNewestEventsOfEveryRule() throws Exception {
        JsonNode first = body(Map.of());

        assertThat(first.path("rows").get(0).path("id").asLong()).isEqualTo(90L);
        assertThat(first.path("nextPage").asInt()).isEqualTo(1);
    }

    @Test
    void aRuleIdWithoutItsLayerIsRefused() throws Exception {
        JsonNode out = read(Map.of("rule", "pii"));

        assertThat(out.path("error").path("code").asText()).isEqualTo(ToolResponse.INVALID_ARGUMENT);
    }

    private JsonNode body(Map<String, Object> filters) throws Exception {
        return read(filters).path("data").path("body");
    }

    private JsonNode read(Map<String, Object> filters) throws Exception {
        Map<String, Object> args = new HashMap<>(Map.of("area", "mcpGuardrailEvents", "view", GuardrailEventsView.VIEW,
                "filters", filters));
        return JsonMappers.DEFAULT.readTree(whenSuccess(ToolName.READ_RESOURCES.wire(), handler.execute(state, ToolName.READ_RESOURCES.wire(), args)));
    }

    private static GuardrailService.EventView event(Long id, String ruleId) {
        return new GuardrailService.EventView(id, LocalDateTime.of(2026, 12, 1, 9, 0), ruleId, 1L, "Acme", "INBOUND",
                "PATTERN", "FLAG", false, "mcp", "query", "user2", "***", false);
    }
}
