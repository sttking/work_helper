package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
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
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.universe.UniverseService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — a Guard Rule written through the agent only raises a card: the agent's call writes no rule, the card
 * shows the condition as it will be stored, a line the grammar cannot read is refused before any card, and only the
 * press saves, through the same path as the Rules tab. A person who is neither Universe Admin nor System Admin gets no
 * card. The card names the DB Source the rule is on by its connection line.
 *
 * Rule: DB-I9, YJ-Q048, YJ-Q050
 */
class QueryGuardRulesCardTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String SOURCE_LINE = "postgresql://db.acme:5432/sales";

    private final QueryGuardRuleController rules = mock(QueryGuardRuleController.class);
    private final SettingService settings = mock(SettingService.class);
    private final DbSourceService dbSources = mock(DbSourceService.class);
    private EditSettingAreasHandler cards;
    private AgentState state;

    @BeforeEach
    void setUp() {
        @SuppressWarnings("unchecked")
        SettingAreas areas = new SettingAreas(List.of(new QueryGuardSettingArea(
                mock(ObjectProvider.class), mock(UniverseService.class), mock(UniverseScopeGuard.class),
                dbSources, true)));
        cards = new EditSettingAreasHandler(settings, areas,
                List.of(new QueryGuardRules(rules, mock(UniverseScopeGuard.class), dbSources)));
        when(settings.universeIdOf("admin-1")).thenReturn(1L);
        when(dbSources.labelsByConnectionId()).thenReturn(Map.of(5L, SOURCE_LINE));
        state = new AgentState();
        state.setUserId("admin-1");
        state.setVersionId(7L);
        signIn(QuviRole.UNIVERSE_ADMIN);
        when(rules.list(anyLong())).thenReturn(ok(List.of()));
        when(rules.create(anyMap())).thenReturn(ok(Map.of("id", 3L, "name", "parallel-cap")));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void addingRaisesACardWithTheStoredConditionAndWritesNothing() throws Exception {
        JsonNode res = add("  COUNT  Hint parallel<=2 ");

        assertThat(res.path("data").path("confirmRequired").asBoolean()).isTrue();
        assertThat(res.path("data").path("changes").toString()).contains("count hint PARALLEL <= 2");
        verify(rules, never()).create(anyMap());
    }

    @Test
    void aLineTheGrammarCannotReadIsRefusedBeforeAnyCard() throws Exception {
        JsonNode res = add("forbid hint PARALLEL <= 2");

        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(res.path("error").path("message").asText()).contains("forbid").contains("comparison");
        verify(rules, never()).create(anyMap());
    }

    @Test
    void pressingTheCardSavesThroughTheRulesTabsPath() throws Exception {
        state.setConfirmCardApply(true);

        JsonNode res = add("count hint PARALLEL <= 2");

        assertThat(res.path("success").asBoolean()).isTrue();
        verify(rules).create(anyMap());
    }

    @Test
    void aPersonWhoIsNeitherAdminGetsNoCard() throws Exception {
        signIn(QuviRole.SL_EDITOR);

        JsonNode res = add("count hint PARALLEL <= 2");

        assertThat(res.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        verify(rules, never()).create(anyMap());
    }

    @Test
    void everyCardNamesTheConnectionLineOfTheRulesDbSource() throws Exception {
        when(rules.get(3L)).thenReturn(ok(Map.of("id", 3L, "dbConnectionId", 5L, "name", "parallel-cap",
                "condition", "count hint PARALLEL <= 2", "enabled", true)));

        JsonNode added = add("count hint PARALLEL <= 2");
        JsonNode changed = call(Map.of("area", "queryGuard", "op", "updateRule", "id", "3",
                "values", Map.of("enabled", false)));
        JsonNode deleted = call(Map.of("area", "queryGuard", "op", "deleteRule", "id", "3"));

        for (JsonNode res : List.of(added, changed, deleted)) {
            assertThat(res.path("data").path("targets").toString()).as(res.toString())
                    .contains("parallel-cap", SOURCE_LINE + " (id 5)");
            assertThat(res.path("data").path("lead").asText()).as(res.toString())
                    .contains("parallel-cap", SOURCE_LINE + " (id 5)");
        }
    }

    private JsonNode add(String condition) throws Exception {
        Map<String, Object> args = new HashMap<>();
        args.put("area", "queryGuard");
        args.put("op", "addRule");
        args.put("confirm", true);
        args.put("values", Map.of("dbConnectionId", 5, "name", "parallel-cap", "condition", condition));
        return call(args);
    }

    private JsonNode call(Map<String, Object> args) throws Exception {
        return MAPPER.readTree(whenSuccess("EditResources", cards.execute(state, "EditResources", new HashMap<>(args))));
    }

    private static <T> ResponseEntity<SuccessResponse<T>> ok(T data) {
        return ResponseEntity.ok(SuccessResponse.success(data));
    }

    private static void signIn(QuviRole role) {
        UserFixtures.setAuthentication(UserFixtures.createCustomerUser(), Set.of(role));
    }
}
