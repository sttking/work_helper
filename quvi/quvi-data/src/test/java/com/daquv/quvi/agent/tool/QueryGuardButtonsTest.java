package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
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
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.settings.QueryGuardSettingArea;
import com.daquv.quvi.agent.tool.settings.SettingAreas;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.controller.QueryGuardGateLogController;
import com.daquv.quvi.controller.QueryGuardPoolController;
import com.daquv.quvi.controller.QueryGuardScheduleController;
import com.daquv.quvi.controller.QueryGuardSimilarityController;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.entity.QueryGuardSql;
import com.daquv.quvi.entity.QueryGuardSqlState;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.queryguard.QueryGuardConnectionSettingService;
import com.daquv.quvi.service.queryguard.QueryGuardSqlLifecycleService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.universe.UniverseService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — Query Guard's Safe Pool, measurement and cycle operations through the agent only raise a card: the agent's
 * call changes no pool row and runs nothing on a customer DB, a confirm it passes does not count as a press, and what the
 * Query Guard screen refuses (a person who is neither Universe Admin nor System Admin, a requeue of a SQL that is not
 * blocked) is refused before a card goes up. Reading goes to the same two roles, though the tool calls the controller
 * without passing the HTTP role matcher. A card on one DB Source names it by its connection line, so the person who
 * presses sees which data source it is.
 *
 * Rule: DB-I9, UX-I20, MSF-C16, UX-C3, YJ-Q024
 */
class QueryGuardButtonsTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String SOURCE_LINE = "postgresql://db.acme:5432/sales";

    private final QueryGuardPoolController pool = mock(QueryGuardPoolController.class);
    private final QueryGuardSimilarityController similarity = mock(QueryGuardSimilarityController.class);
    private final QueryGuardScheduleController schedule = mock(QueryGuardScheduleController.class);
    private final QueryGuardGateLogController gateLogs = mock(QueryGuardGateLogController.class);
    private final QueryGuardSqlLifecycleService lifecycle = mock(QueryGuardSqlLifecycleService.class);
    private final UniverseScopeGuard scopeGuard = mock(UniverseScopeGuard.class);
    private final UniverseService universes = mock(UniverseService.class);
    private final QueryGuardConnectionSettingService thresholds = mock(QueryGuardConnectionSettingService.class);
    private final SettingService settings = mock(SettingService.class);
    private final DbSourceService dbSources = mock(DbSourceService.class);
    private EditSettingAreasHandler cards;
    private ReadSettingAreasHandler reads;
    private AgentState state;

    @BeforeEach
    void setUp() {
        @SuppressWarnings("unchecked")
        ObjectProvider<QueryGuardConnectionSettingService> thresholdProvider = mock(ObjectProvider.class);
        when(thresholdProvider.getObject()).thenReturn(thresholds);
        SettingAreas areas = new SettingAreas(List.of(new QueryGuardSettingArea(
                thresholdProvider, universes, scopeGuard, dbSources, true)));
        cards = new EditSettingAreasHandler(settings, areas,
                List.of(new QueryGuardButtons(pool, similarity, schedule, lifecycle, scopeGuard, dbSources)));
        reads = new ReadSettingAreasHandler(settings, areas, List.of(new QueryGuardViews(pool, similarity, schedule, gateLogs)));
        when(settings.universeIdOf("admin-1")).thenReturn(1L);
        when(dbSources.labelsByConnectionId()).thenReturn(Map.of(5L, SOURCE_LINE));
        state = new AgentState();
        state.setUserId("admin-1");
        state.setVersionId(7L);
        signIn(QuviRole.UNIVERSE_ADMIN);
        when(lifecycle.findById(11L)).thenReturn(row(11L, QueryGuardSqlState.SAFE));
        when(lifecycle.findById(12L)).thenReturn(row(12L, QueryGuardSqlState.BLOCKED));
        when(lifecycle.readSql(any(Long.class))).thenReturn("SELECT 1");
        when(pool.injectSafe(anyMap())).thenReturn(ok(Map.of("id", 1L, "state", "SAFE", "outcome", "CREATED")));
        when(similarity.trialRun(anyMap())).thenReturn(ok(Map.of("elapsedMs", 12)));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void injectingRaisesACardAndRegistersNothing() throws Exception {
        JsonNode res = call(Map.of("op", "inject", "dbConnectionId", 5, "sqls", List.of("SELECT a FROM t"),
                "confirm", true));

        assertThat(res.path("data").path("confirmRequired").asBoolean()).isTrue();
        assertThat(res.path("data").path("changes").toString()).contains("SELECT a FROM t", "SAFE");
        verify(pool, never()).injectSafe(anyMap());
        verify(pool, never()).injectSafeBulk(anyMap());
    }

    @Test
    void pressingTheCardRegistersThroughTheScreensPath() throws Exception {
        state.setConfirmCardApply(true);

        JsonNode res = call(Map.of("op", "inject", "dbConnectionId", 5, "sqls", List.of("SELECT a FROM t"),
                "confirm", true));

        assertThat(res.path("success").asBoolean()).isTrue();
        assertThat(res.path("data").path("result").path("outcome").asText()).isEqualTo("CREATED");
    }

    @Test
    void aPersonWhoIsNeitherAdminGetsNoCardAndReadsNothing() throws Exception {
        signIn(QuviRole.SL_EDITOR);

        JsonNode card = call(Map.of("op", "delete", "sqlIds", List.of(11)));
        JsonNode read = MAPPER.readTree(whenSuccess("ReadResources", reads.execute(state, "ReadResources", new HashMap<>(Map.of("area",
                "queryGuard", "view", "schedule")))));

        assertThat(card.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        assertThat(read.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        verify(schedule, never()).getSchedule();
    }

    @Test
    void requeueingASqlThatIsNotBlockedIsRefusedBeforeACard() throws Exception {
        JsonNode res = call(Map.of("op", "requeue", "sqlId", 11));

        assertThat(res.path("error").path("code").asText()).isEqualTo("PRECONDITION_NOT_MET");
        assertThat(res.path("error").path("message").asText()).contains("SAFE");
    }

    @Test
    void aTrialRunsCardCarriesTheRunIdItsCancelTakes() throws Exception {
        JsonNode raised = call(Map.of("op", "trialRun", "dbConnectionId", 5, "sqlId", 11));
        JsonNode card = raised.path("data").path("card").path("arguments");
        String runId = card.path("values").path("runId").asText();
        assertThat(runId).isNotBlank();
        verify(similarity, never()).trialRun(anyMap());

        state.setConfirmCardApply(true);
        Map<String, Object> pressed = MAPPER.convertValue(card, Map.class);
        pressed.put("confirm", true);
        whenSuccess("EditResources", cards.execute(state, "EditResources", new HashMap<>(pressed)));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> body = ArgumentCaptor.forClass(Map.class);
        verify(similarity).trialRun(body.capture());
        assertThat(body.getValue()).containsEntry("runId", runId).containsEntry("sqlId", 11L);
    }

    @Test
    void everyCardOnOneDbSourceNamesItsConnectionLine() throws Exception {
        when(universes.dbSourceIdsOf(1L)).thenReturn(List.of(5L));
        when(thresholds.view(5L)).thenReturn(Map.of("minSafePoolSize", 10, "defaults", Map.of("minSafePoolSize", 10)));

        for (Map<String, Object> given : List.<Map<String, Object>>of(
                Map.of("op", "inject", "dbConnectionId", 5, "sqls", List.of("SELECT a FROM t")),
                Map.of("op", "trialRun", "dbConnectionId", 5, "sql", "SELECT a FROM t"),
                Map.of("op", "loadBench", "dbConnectionId", 5, "sqls", List.of("SELECT a FROM t")),
                Map.of("op", "cancel", "dbConnectionId", 5, "runId", "trial-1"),
                Map.of("op", "cancel", "dbConnectionId", 5, "runId", "bench-1"),
                Map.of("op", "cancel", "dbConnectionId", 5),
                Map.of("op", "update", "sqlId", 5, "minSafePoolSize", 20))) {
            JsonNode res = call(given);

            assertThat(res.path("data").path("targets").toString()).as(given + " → " + res)
                    .contains(SOURCE_LINE + " (id 5)");
            assertThat(res.path("data").path("lead").asText()).as(given + " → " + res)
                    .contains(SOURCE_LINE + " (id 5)");
        }
    }

    @Test
    void theMeasurementACancelStopsIsNamedByItsConnectionLine() throws Exception {
        JsonNode res = call(Map.of("op", "cancel", "dbConnectionId", 5));

        assertThat(res.path("data").path("changes").toString()).as(res.toString()).contains(SOURCE_LINE + " (id 5)");
    }

    @Test
    void aDbSourceTheCatalogHasNoLabelForIsNamedByItsId() throws Exception {
        when(dbSources.labelsByConnectionId()).thenReturn(Map.of());

        JsonNode res = call(Map.of("op", "trialRun", "dbConnectionId", 5, "sql", "SELECT a FROM t"));

        assertThat(res.path("data").path("targets").path(0).asText()).as(res.toString()).isEqualTo("DB Source 5");
        assertThat(res.path("data").path("lead").asText()).as(res.toString()).contains("DB Source 5");
    }

    // 2026-12-17: view gateLogs 가 RULE_BLOCK 을 거절해 Guard Rule 이 막은 기록만 읽을 수 없었다 (#10789).
    @Test
    void gateLogsReadsTheVerdictsAGuardRuleBlocked() throws Exception {
        when(gateLogs.list(any(), any(), any(), any(Integer.class), any(Integer.class))).thenReturn(ok(new PageImpl<>(List.of(), PageRequest.of(0, 20), 0)));

        JsonNode read = MAPPER.readTree(whenSuccess("ReadResources", reads.execute(state, "ReadResources", new HashMap<>(Map.of(
                "area", "queryGuard", "view", "gateLogs", "filters", Map.of("verdict", "RULE_BLOCK"))))));

        assertThat(read.path("success").asBoolean()).as(read.toString()).isTrue();
        verify(gateLogs).list(null, "RULE_BLOCK", null, 0, 20);
    }

    @Test
    void anUnwatchedTurnRaisesNoCard() throws Exception {
        state.setWorkflowType(WorkflowType.BOT_TRIGGER);

        JsonNode res = call(Map.of("op", "runCycle"));

        assertThat(res.path("error").path("code").asText()).isEqualTo("TOOL_NOT_AVAILABLE");
        verify(schedule, never()).runFull();
    }

    // Query Guard's buttons are EditResources ops of area queryGuard: a single SQL goes in id, the rest in values.
    private JsonNode call(Map<String, Object> given) throws Exception {
        Map<String, Object> values = new HashMap<>(given);
        Map<String, Object> args = new HashMap<>();
        args.put("area", "queryGuard");
        String op = (String) values.remove("op");
        args.put("op", "runCycle".equals(op) ? "run" : op);
        Object sqlId = values.remove("sqlId");
        if (sqlId != null) {
            args.put("id", String.valueOf(sqlId));
        }
        if (values.remove("confirm") != null) {
            args.put("confirm", true);
        }
        if (!values.isEmpty()) {
            args.put("values", values);
        }
        return MAPPER.readTree(whenSuccess("EditResources", cards.execute(state, "EditResources", args)));
    }

    private static void signIn(QuviRole role) {
        UserFixtures.setAuthentication(UserFixtures.createCustomerUser(), Set.of(role));
    }

    private static QueryGuardSql row(Long id, QueryGuardSqlState s) {
        return QueryGuardSql.builder().id(id).dbConnectionId(5L).state(s).build();
    }

    private static <T> ResponseEntity<SuccessResponse<T>> ok(T data) {
        return ResponseEntity.ok(SuccessResponse.success(data));
    }
}
