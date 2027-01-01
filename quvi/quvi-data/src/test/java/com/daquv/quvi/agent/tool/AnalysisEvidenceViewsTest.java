package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.settings.AnalysisEvidenceSettingArea;
import com.daquv.quvi.agent.tool.settings.SettingAreas;
import com.daquv.quvi.agent.tool.settings.SettingBundle;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.controller.AnalysisEvidenceController;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

/**
 * Purpose: invariant — each ListTables area analysisEvidence view answers, as its body, what the Analysis Evidence
 * screen's own request answers for the same person with the screen's defaults, to the people who open that screen
 * (an Auditor included); no argument picks a Universe, and a date that is not an ISO date, a kind outside M, E and J
 * or a page size outside 1 to 200 is refused before the request, naming the value.
 *
 * Rule: SLR-C42
 */
class AnalysisEvidenceViewsTest {

    private final ObjectMapper spring = Jackson2ObjectMapperBuilder.json()
            .featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build();
    private final SettingService settingService = mock(SettingService.class);
    private final AnalysisEvidenceController evidence = mock(AnalysisEvidenceController.class);
    private final ReadSettingAreasHandler handler = new ReadSettingAreasHandler(SettingBundle.SEMANTIC_LAYER,
            settingService, new SettingAreas(List.of(new AnalysisEvidenceSettingArea())),
            List.of(new AnalysisEvidenceViews(evidence)));
    private final AgentState state = new AgentState();

    @BeforeEach
    void setUp() {
        state.setUserId("user1");
        state.setVersionId(70L);
        when(settingService.universeIdOf("user1")).thenReturn(7L);
        UserFixtures.setAuthentication(UserFixtures.createCustomerUser(), Set.of(QuviRole.AUDITOR));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private static <T> ResponseEntity<SuccessResponse<T>> ok(T data) {
        return ResponseEntity.ok(SuccessResponse.success(data));
    }

    @Test
    void summary_isTheScreensSummary_inThePersonsOwnUniverse() throws Exception {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("table", Map.of("name", "orders", "candidates", 4, "looked_up", 3, "selected", 3, "used", 3,
                "users", 2, "last_used", "2026-12-16T09:00:00"));
        summary.put("fragments", List.of(Map.of("kind", "E", "expr", "SUM(orders.amount)", "description", "net sales",
                "candidates", 3, "used", 2, "users", 1, "last_used", "2026-12-16T09:00:00")));
        summary.put("totalElements", 3);
        summary.put("scanned", 3);
        summary.put("truncated", false);
        when(evidence.summary("orders", null, LocalDate.of(2026, 12, 1), null, "kim", false, null))
                .thenReturn(ok(summary));

        assertThat(body("summary", Map.of("table", "orders", "from", "2026-12-01", "askedBy", "kim")))
                .isEqualTo(spring.valueToTree(summary));
    }

    @Test
    void records_isTheScreensPage_withTheScreensDefaults() throws Exception {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("stage", "used");
        row.put("used_known", true);
        row.put("rank", 1);
        row.put("workflow_id", "wf-1");
        row.put("question", "sales by region");
        row.put("version_id", 70);
        Map<String, Object> records = new LinkedHashMap<>();
        records.put("rows", List.of(row));
        records.put("page", 0);
        records.put("size", 50);
        records.put("totalElements", 1);
        records.put("totalPages", 1);
        when(evidence.records("M", "orders", null, null, null, null, false, null, null, null, 0, 50))
                .thenReturn(ok(records));
        when(evidence.records("E", "SUM(orders.amount)", null, null, null, null, true, "CHAT", "used", "at,desc", 1,
                20)).thenReturn(ok(records));

        assertThat(body("records", Map.of("kind", "M", "key", "orders"))).isEqualTo(spring.valueToTree(records));
        assertThat(body("records", Map.of("kind", "e", "key", "SUM(orders.amount)", "exactUser", true,
                "channel", "CHAT", "stage", "used", "sort", "at,desc", "page", 1, "size", 20)))
                .isEqualTo(spring.valueToTree(records));
    }

    @Test
    void whatTheScreensRequestWouldRefuse_isRefusedBeforeIt() throws Exception {
        assertThat(code("records", Map.of("kind", "M", "key", "orders", "from", "December")))
                .isEqualTo(ToolResponse.INVALID_ARGUMENT);
        assertThat(code("records", Map.of("kind", "X", "key", "orders"))).isEqualTo(ToolResponse.INVALID_ARGUMENT);
        assertThat(code("records", Map.of("kind", "M"))).isEqualTo(ToolResponse.MISSING_ARGUMENT);
        assertThat(code("records", Map.of("kind", "M", "key", "orders", "size", 500)))
                .isEqualTo(ToolResponse.INVALID_ARGUMENT);
        assertThat(code("summary", Map.of())).isEqualTo(ToolResponse.MISSING_ARGUMENT);
        assertThat(code("summary", Map.of("table", "orders", "universeId", 9))).isEqualTo(ToolResponse.INVALID_ARGUMENT);
        verifyNoInteractions(evidence);
    }

    @Test
    void someoneWhoDoesNotOpenTheScreen_isRefused() throws Exception {
        UserFixtures.setAuthentication(UserFixtures.createCustomerUser(), Set.of(QuviRole.ACCESS_ADMIN));

        assertThat(code("summary", Map.of("table", "orders"))).isEqualTo(ToolResponse.NOT_AUTHORIZED);
        verifyNoInteractions(evidence);
    }

    private JsonNode body(String view, Map<String, Object> filters) throws Exception {
        JsonNode out = read(view, filters);
        assertThat(out.path("success").asBoolean()).as("%s", out).isTrue();
        return out.path("data").path("body");
    }

    private String code(String view, Map<String, Object> filters) throws Exception {
        return read(view, filters).path("error").path("code").asText();
    }

    private JsonNode read(String view, Map<String, Object> filters) throws Exception {
        Map<String, Object> args = Map.of("area", AnalysisEvidenceSettingArea.NAME, "view", view, "filters", filters);
        String tool = ToolName.LIST_TABLES.wire();
        return JsonMappers.DEFAULT.readTree(whenSuccess(tool, handler.execute(state, tool, args)));
    }
}
