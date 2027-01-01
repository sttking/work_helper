package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.settings.QueryGuardSettingArea;
import com.daquv.quvi.agent.tool.settings.SettingAreas;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.controller.QueryGuardRuleController;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.queryguard.QueryGuardConnectionSettingService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.universe.UniverseService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: incident — 2026-12-10 (#9860): asked for a DB Source's Guard Rules, the agent was sent by area queryGuard to
 * area dbSources, which a Universe Admin cannot read, took a `db:<number>` key from the deployment-wide DB Source history
 * as dbConnectionId and got a Java type conversion error, then a permission refusal. Area queryGuard now names its own
 * rows as where dbConnectionId comes from, and a dbConnectionId that is not a whole number is refused saying so.
 */
class QueryGuardConnectionIdTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final QueryGuardRuleController rules = mock(QueryGuardRuleController.class);
    private final SettingService settings = mock(SettingService.class);
    private final UniverseScopeGuard scopeGuard = mock(UniverseScopeGuard.class);
    private QueryGuardSettingArea area;
    private ReadSettingAreasHandler get;
    private AgentState state;

    @BeforeEach
    void setUp() {
        @SuppressWarnings("unchecked")
        ObjectProvider<QueryGuardConnectionSettingService> none = mock(ObjectProvider.class);
        area = new QueryGuardSettingArea(none, mock(UniverseService.class), mock(UniverseScopeGuard.class),
                mock(DbSourceService.class), true);
        get = new ReadSettingAreasHandler(settings, new SettingAreas(List.of(area)),
                List.of(new QueryGuardRules(rules, scopeGuard, mock(DbSourceService.class))));
        when(settings.universeIdOf("admin-1")).thenReturn(1L);
        when(rules.list(12L)).thenReturn(ResponseEntity.ok(SuccessResponse.success(List.of())));
        state = new AgentState();
        state.setUserId("admin-1");
        UserFixtures.setAuthentication(UserFixtures.createCustomerUser(), Set.of(QuviRole.UNIVERSE_ADMIN));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theAreaDoesNotSendAUniverseAdminToAreaDbSourcesForTheId() {
        assertThat(area.summary()).doesNotContain("dbSources").contains("dbConnectionId");
    }

    @Test
    void aResourcesVersionKeyIsRefusedNamingWhereTheIdComesFrom() throws Exception {
        JsonNode res = rules(Map.of("dbConnectionId", "db:12"));

        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(res.path("error").path("message").asText())
                .contains("db:<number>").contains("ReadResources area queryGuard (without view)")
                .doesNotContain("java.lang");
    }

    @Test
    void aMissingIdNamesWhereItComesFrom() throws Exception {
        // DB Source 가 하나인 Universe 는 비운 id 를 그것으로 읽는다 — 출처를 말해야 하는 것은 여럿일 때다.
        when(scopeGuard.requireCallerConnectionIds()).thenReturn(List.of(12L, 13L));

        JsonNode res = rules(Map.of());

        assertThat(res.path("error").path("code").asText()).isEqualTo("MISSING_ARGUMENT");
        assertThat(res.path("error").path("message").asText()).contains("ReadResources area queryGuard (without view)");
    }

    @Test
    void aWholeNumberWrittenAsTextIsStillRead() throws Exception {
        JsonNode res = rules(Map.of("dbConnectionId", "12"));

        assertThat(res.path("success").asBoolean()).isTrue();
    }

    private JsonNode rules(Map<String, Object> filters) throws Exception {
        Map<String, Object> args = new HashMap<>();
        args.put("area", "queryGuard");
        args.put("view", "rules");
        args.put("filters", filters);
        return MAPPER.readTree(whenSuccess("ReadResources", get.execute(state, "ReadResources", args)));
    }
}
