package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.queryguard.QueryGuardRuleService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.universe.UniverseService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — Guard Rules through the agent reach only the DB Sources bound to the Universe the person stands
 * in: an omitted DB Source means that Universe's only one, a Universe holding several names only its own as the
 * choices, and a DB Source of another Universe is refused as not bound to this one rather than as a missing role.
 *
 * Rule: YJ-Q050
 */
class QueryGuardRulesStayInTheUniverseTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String USER = "admin-1";
    private static final Long OWN = 3L;
    private static final Long OWN_SOURCE = 5L;
    private static final Long SECOND_OWN_SOURCE = 6L;
    private static final Long OTHER_UNIVERSES_SOURCE = 9L;

    private final SettingService settings = mock(SettingService.class);
    private final UniverseService universes = mock(UniverseService.class);
    private final UniverseRepository universeRepository = mock(UniverseRepository.class);
    private final QueryGuardRuleService service = mock(QueryGuardRuleService.class);
    private ReadSettingAreasHandler reads;
    private EditSettingAreasHandler cards;
    private AgentState state;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        // 범위 판정은 진짜 guard 로 — 거절 사유가 agent 에게 닿는 그대로를 본다. 쓰지 않는 저장소는 비워 둔다.
        UniverseScopeGuard guard = new UniverseScopeGuard(settings, universes, universeRepository,
                null, null, null, null, null, null, null, null);
        SettingAreas areas = new SettingAreas(List.of(new QueryGuardSettingArea(mock(ObjectProvider.class), universes,
                guard, mock(DbSourceService.class), true)));
        List<SettingAreaPart> parts = List.of(new QueryGuardRules(new QueryGuardRuleController(service, guard), guard,
                mock(DbSourceService.class)));
        reads = new ReadSettingAreasHandler(settings, areas, parts);
        cards = new EditSettingAreasHandler(settings, areas, parts);

        when(settings.universeIdOf(USER)).thenReturn(OWN);
        when(universeRepository.findById(OWN)).thenReturn(Optional.of(Universe.builder().name("u1").build()));
        when(universes.universeSourceIdFor(OWN, OWN_SOURCE)).thenReturn(50L);
        when(universes.universeSourceIdFor(OWN, SECOND_OWN_SOURCE)).thenReturn(60L);
        // Mockito 는 Long 에 0 을 돌려준다 — 묶이지 않은 것은 null 로 적어야 묶이지 않은 것이 된다.
        when(universes.universeSourceIdFor(OWN, OTHER_UNIVERSES_SOURCE)).thenReturn(null);
        when(service.list(anyLong())).thenReturn(List.of());
        when(service.list(OWN_SOURCE)).thenReturn(List.of(Map.of("id", 1L, "name", "parallel-cap")));
        UserFixtures.setAuthentication(UserFixtures.createUser(USER), Set.of(QuviRole.UNIVERSE_ADMIN));
        state = new AgentState();
        state.setUserId(USER);
        state.setVersionId(7L);
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void withoutADbSourceTheRulesAreTheUniversesOnlyOnes() throws Exception {
        when(universes.dbSourceIdsOf(OWN)).thenReturn(List.of(OWN_SOURCE));

        JsonNode res = rules(Map.of());

        assertThat(res.path("success").asBoolean()).isTrue();
        assertThat(res.path("data").path("body").toString()).contains("parallel-cap");
    }

    @Test
    void withoutADbSourceTheCardIsOnTheUniversesOnlyOne() throws Exception {
        when(universes.dbSourceIdsOf(OWN)).thenReturn(List.of(OWN_SOURCE));

        JsonNode res = addRule(Map.of("name", "join-on", "condition", "forbid join without on"));

        assertThat(res.path("data").path("confirmRequired").asBoolean()).isTrue();
        assertThat(res.path("data").toString()).contains("DB Source " + OWN_SOURCE);
    }

    @Test
    void aUniverseWithSeveralNamesOnlyItsOwnAsTheChoices() throws Exception {
        when(universes.dbSourceIdsOf(OWN)).thenReturn(List.of(OWN_SOURCE, SECOND_OWN_SOURCE));

        JsonNode res = rules(Map.of());

        assertThat(res.path("error").path("code").asText()).isEqualTo("MISSING_ARGUMENT");
        assertThat(res.path("error").path("message").asText())
                .contains("[" + OWN_SOURCE + ", " + SECOND_OWN_SOURCE + "]")
                .doesNotContain(String.valueOf(OTHER_UNIVERSES_SOURCE));
    }

    @Test
    void aDbSourceOfAnotherUniverseIsRefusedAsNotBoundToThisOne() throws Exception {
        when(universes.dbSourceIdsOf(OWN)).thenReturn(List.of(OWN_SOURCE));

        JsonNode res = rules(Map.of("dbConnectionId", OTHER_UNIVERSES_SOURCE));

        assertThat(res.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        assertThat(res.path("error").path("message").asText())
                .contains("Universe 에 묶여 있지 않습니다")
                .contains(String.valueOf(OTHER_UNIVERSES_SOURCE));
    }

    private JsonNode rules(Map<String, Object> filters) throws Exception {
        Map<String, Object> args = new HashMap<>(Map.of("area", "queryGuard", "view", "rules", "filters", filters));
        return MAPPER.readTree(whenSuccess("ReadResources", reads.execute(state, "ReadResources", args)));
    }

    private JsonNode addRule(Map<String, Object> values) throws Exception {
        Map<String, Object> args = new HashMap<>(Map.of("area", "queryGuard", "op", "addRule", "values", values));
        return MAPPER.readTree(whenSuccess("EditResources", cards.execute(state, "EditResources", args)));
    }
}
