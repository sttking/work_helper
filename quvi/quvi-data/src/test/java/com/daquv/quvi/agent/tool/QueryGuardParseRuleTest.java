package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.settings.QueryGuardSettingArea;
import com.daquv.quvi.agent.tool.settings.SettingAreas;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.controller.QueryGuardRuleController;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.queryguard.QueryGuardRuleService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.universe.UniverseService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — a Guard Rule condition can be read alone before it is saved, through the Resources setting pair's
 * test of area queryGuard: it saves nothing, judges no SQL and reaches no DB Source; it answers what the Rules tab's own
 * reading answers for the same text; a condition that does not read is an answer naming the kind of mistake and the words
 * it concerns, not a refusal; it takes the condition alone; and only a Universe Admin or System Admin runs it.
 *
 * Rule: YJ-Q050
 */
class QueryGuardParseRuleTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final QueryGuardRuleController rules = mock(QueryGuardRuleController.class);
    private final SettingService settings = mock(SettingService.class);
    private EditSettingAreasHandler cards;
    private AgentState state;

    @BeforeEach
    void setUp() {
        @SuppressWarnings("unchecked")
        SettingAreas areas = new SettingAreas(List.of(new QueryGuardSettingArea(
                mock(ObjectProvider.class), mock(UniverseService.class), mock(UniverseScopeGuard.class),
                mock(DbSourceService.class), true)));
        cards = new EditSettingAreasHandler(settings, areas,
                List.of(new QueryGuardRules(rules, mock(UniverseScopeGuard.class), mock(DbSourceService.class))));
        when(settings.universeIdOf("admin-1")).thenReturn(1L);
        state = new AgentState();
        state.setUserId("admin-1");
        state.setVersionId(7L);
        signIn(QuviRole.UNIVERSE_ADMIN);
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aConditionThatReads_isTheTabsReading_asItWouldBeStored() throws Exception {
        JsonNode counted = parse("count hint parallel <= 2");
        JsonNode forbidden = parse("forbid table TMP_*, scott.orders without where");

        assertThat(counted.path("data").path("result"))
                .isEqualTo(MAPPER.valueToTree(QueryGuardRuleService.parse("count hint parallel <= 2")));
        assertThat(counted.path("data").path("result").path("readable").asBoolean()).isTrue();
        assertThat(counted.path("data").path("result").path("text").asText()).isEqualTo("count hint PARALLEL <= 2");
        assertThat(forbidden.path("data").path("result").path("without").asText()).isEqualTo("where");
        assertThat(forbidden.path("data").path("result").path("comparison").isNull()).isTrue();
        verifyNoInteractions(rules);
    }

    @Test
    void aConditionThatDoesNotRead_isAnAnswerNamingTheMistake() throws Exception {
        JsonNode misspelt = parse("forbd table ORDERS");

        assertThat(misspelt.path("success").asBoolean()).isTrue();
        assertThat(misspelt.path("data").path("result").path("readable").asBoolean()).isFalse();
        assertThat(misspelt.path("data").path("result").path("problem").asText()).isEqualTo("NOT_AN_ASSERTION");
        assertThat(misspelt.path("data").path("result").path("args").path("suggestion").asText()).isEqualTo("forbid");
        assertThat(parse("count hint PARALLEL").path("data").path("result").path("args").path("expected").asText())
                .isEqualTo("COMPARISON");
        assertThat(parse("").path("data").path("result").path("problem").asText()).isEqualTo("EMPTY");
    }

    @Test
    void itTakesTheConditionAlone() throws Exception {
        JsonNode none = call(Map.of());
        JsonNode withSql = call(Map.of("condition", "forbid hint FULL", "sql", "SELECT 1"));
        JsonNode withId = call(Map.of("condition", "forbid hint FULL"), "3");

        assertThat(none.path("error").path("code").asText()).isEqualTo("MISSING_ARGUMENT");
        assertThat(withSql.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(withId.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
    }

    @Test
    void onlyAUniverseAdminOrSystemAdminRunsIt() throws Exception {
        signIn(QuviRole.SL_EDITOR);
        JsonNode editor = parse("forbid hint FULL");
        signIn(QuviRole.SYSTEM_ADMIN);
        JsonNode systemAdmin = parse("forbid hint FULL");

        assertThat(editor.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        assertThat(systemAdmin.path("data").path("result").path("readable").asBoolean()).isTrue();
    }

    private JsonNode parse(String condition) throws Exception {
        return call(Map.of("condition", condition));
    }

    private JsonNode call(Map<String, Object> values) throws Exception {
        return call(values, null);
    }

    private JsonNode call(Map<String, Object> values, String id) throws Exception {
        Map<String, Object> args = new HashMap<>();
        args.put("area", "queryGuard");
        args.put("op", "test");
        args.put("test", "parseRule");
        if (!values.isEmpty()) {
            args.put("values", values);
        }
        if (id != null) {
            args.put("id", id);
        }
        return MAPPER.readTree(whenSuccess("EditResources", cards.execute(state, "EditResources", args)));
    }

    private static void signIn(QuviRole role) {
        UserFixtures.setAuthentication(UserFixtures.createUser("admin-1"), Set.of(role));
    }
}
