package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.settings.SemanticContextSettingArea;
import com.daquv.quvi.agent.tool.settings.SemanticLayerSettingArea;
import com.daquv.quvi.agent.tool.settings.SettingAreas;
import com.daquv.quvi.agent.tool.settings.SettingBundle;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.controller.SemanticLayerController;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.sl.ReferenceGraphDto;
import com.daquv.quvi.dto.sl.SemanticContextListDto;
import com.daquv.quvi.dto.sl.SlAccessRuleDto;
import com.daquv.quvi.dto.sl.SlAccessRulePreviewDto;
import com.daquv.quvi.dto.sl.SlSourceCommentsDto;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.sl.SemanticContextQueryService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

/**
 * Purpose: invariant — the Semantic Layer screen reads through the agent's own read tool: each ListTables area
 * semanticLayer view (and ListContexts area semanticContext view items) answers, as its body, the JSON the screen's own
 * request answers on the conversation's Version — every visibility of a Semantic Column, the ids, the reference graph —
 * to the people who open that screen, an Auditor included; a preview of a Masking Format is not open to an Auditor,
 * a column visibility needs its table, and what a request would refuse is refused before it.
 *
 * Rule: SL-C15
 */
class SemanticLayerViewsTest {

    private static final String USER = "user1";
    private static final long VERSION = 70L;

    private final ObjectMapper spring = Jackson2ObjectMapperBuilder.json()
            .featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build();
    private final SettingService settingService = mock(SettingService.class);
    private final SemanticLayerController controller = mock(SemanticLayerController.class);
    private final ReadSettingAreasHandler tables = new ReadSettingAreasHandler(SettingBundle.SEMANTIC_LAYER,
            settingService, new SettingAreas(List.of(new SemanticLayerSettingArea())),
            List.of(new SemanticLayerViews(controller)));
    private final ReadSettingAreasHandler contexts = new ReadSettingAreasHandler(SettingBundle.CONTEXT,
            settingService, new SettingAreas(List.of(new SemanticContextSettingArea(mock(AgentCustomContextService.class),
                    mock(SemanticContextQueryService.class), mock(ContextVersionResolver.class),
                    mock(UniverseScopeGuard.class)))),
            List.of(new SemanticContextViews(controller)));
    private final AgentState state = new AgentState();

    @BeforeEach
    void setUp() {
        state.setUserId(USER);
        state.setVersionId(VERSION);
        when(settingService.universeIdOf(USER)).thenReturn(7L);
        UserFixtures.setAuthentication(UserFixtures.createCustomerUser(), Set.of(QuviRole.AUDITOR));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private static <T> ResponseEntity<SuccessResponse<T>> ok(T data) {
        return ResponseEntity.ok(SuccessResponse.success(data));
    }

    private static <T> T withId(T entity, String field, long id) {
        ReflectionTestUtils.setField(entity, field, id);
        ReflectionTestUtils.setField(entity, "createdAt", LocalDateTime.of(2026, 12, 16, 9, 30));
        return entity;
    }

    private static SemanticTable table() {
        return withId(SemanticTable.builder().versionId(VERSION).universeSourceId(3L).name("orders")
                .tableName("ORD_T").schemaName("SALES").description("Orders").build(), "tableId", 11L);
    }

    private static SemanticColumn column(ColumnVisibility visibility) {
        return withId(SemanticColumn.builder().versionId(VERSION).tableId(11L).name("amount").column("AMT")
                .visibility(visibility).type("NUMBER").label("Amount").notation("####-##").build(), "columnId", 21L);
    }

    @Test
    void listsAreTheScreensLists_onTheConversationsVersion() throws Exception {
        List<SemanticTable> tableRows = List.of(table());
        List<SemanticColumn> all = List.of(column(ColumnVisibility.INCLUDED), column(ColumnVisibility.DEPRECATED));
        List<SemanticExpression> expressions = List.of(withId(SemanticExpression.builder().versionId(VERSION)
                .name("net_sales").expr("SUM(orders.amount)").referenceable(true).build(), "expressionId", 31L));
        List<SemanticJoin> joins = List.of(withId(SemanticJoin.builder().versionId(VERSION).name("orders_customers")
                .expr("orders.cust_id = customers.id").build(), "joinId", 41L));
        when(controller.getSemanticTables(VERSION)).thenReturn(ok(tableRows));
        when(controller.getAllColumns(VERSION)).thenReturn(ok(all));
        when(controller.getExpressions(VERSION)).thenReturn(ok(expressions));
        when(controller.getJoins(VERSION)).thenReturn(ok(joins));

        assertThat(body(tables, "tables", Map.of())).isEqualTo(screen(tableRows));
        assertThat(body(tables, "columns", Map.of())).isEqualTo(screen(all));
        assertThat(body(tables, "expressions", Map.of())).isEqualTo(screen(expressions));
        assertThat(body(tables, "joins", Map.of())).isEqualTo(screen(joins));
    }

    @Test
    void columnsOfOneTable_takeAVisibility_butOnlyWithTheTable() throws Exception {
        List<SemanticColumn> excluded = List.of(column(ColumnVisibility.EXCLUDED));
        when(controller.getColumns(11L, VERSION, ColumnVisibility.EXCLUDED)).thenReturn(ok(excluded));
        when(controller.getColumns(11L, VERSION, null)).thenReturn(ok(excluded));

        assertThat(body(tables, "columns", Map.of("tableId", 11, "visibility", "excluded"))).isEqualTo(screen(excluded));
        assertThat(body(tables, "columns", Map.of("tableId", 11))).isEqualTo(screen(excluded));
        JsonNode refused = read(tables, SemanticLayerSettingArea.NAME, "columns", Map.of("visibility", "EXCLUDED"));
        assertThat(refused.path("error").path("code").asText()).isEqualTo(ToolResponse.INVALID_ARGUMENT);
        JsonNode unknown = read(tables, SemanticLayerSettingArea.NAME, "columns",
                Map.of("tableId", 11, "visibility", "HIDDEN"));
        assertThat(unknown.path("error").path("code").asText()).isEqualTo(ToolResponse.INVALID_ARGUMENT);
    }

    @Test
    void referenceGraphAndSourceComments_areTheScreensReads_andCommentsNeedATable() throws Exception {
        ReferenceGraphDto graph = ReferenceGraphDto.builder()
                .columns(Map.of(21L, ReferenceGraphDto.RefCount.builder().exprCount(1).testCount(2).build()))
                .expressions(Map.of(31L, ReferenceGraphDto.Refs.builder().columnIds(List.of(21L))
                        .tableIds(List.of(11L)).unchecked(List.of()).build()))
                .joins(Map.of()).build();
        SlSourceCommentsDto comments = SlSourceCommentsDto.builder().tracked(true).table("orders")
                .columns(Map.of("AMT", "order amount")).build();
        when(controller.getReferenceGraph(VERSION)).thenReturn(ok(graph));
        when(controller.getSourceComments(11L, VERSION)).thenReturn(ok(comments));

        assertThat(body(tables, "referenceGraph", Map.of())).isEqualTo(screen(graph));
        assertThat(body(tables, "sourceComments", Map.of("tableId", 11))).isEqualTo(screen(comments));
        assertThat(read(tables, SemanticLayerSettingArea.NAME, "sourceComments", Map.of())
                .path("error").path("code").asText()).isEqualTo(ToolResponse.MISSING_ARGUMENT);
    }

    @Test
    void maskFormats_carryTheDeploymentsAtRestKeyFact() throws Exception {
        List<Map<String, Object>> formats = List.of(Map.of("id", "LAST4", "spec", Map.of("keep", 4)));
        when(controller.getMaskFormats()).thenReturn(ok(formats));
        when(controller.getMaskingCapability()).thenReturn(ok(Map.of("atRestKeyPresent", false)));

        JsonNode body = body(tables, "maskFormats", Map.of());

        assertThat(body.path("formats")).isEqualTo(screen(formats));
        assertThat(body.path("atRestKeyPresent").asBoolean(true)).isFalse();
    }

    @Test
    void maskFormatPreview_isTheScreensPreview_closedToAnAuditor_andNeedsBothFields() throws Exception {
        Map<String, Object> preview = Map.of("valid", true, "token", "LAST4",
                "results", List.of(Map.of("text", "****1234", "fellBack", false)));
        when(controller.previewMaskFormat(Map.of("format", "LAST4", "values", List.of("00001234"))))
                .thenReturn(ok(preview));
        Map<String, Object> filters = Map.of("format", "LAST4", "values", List.of("00001234"));

        assertThat(read(tables, SemanticLayerSettingArea.NAME, "maskFormatPreview", filters)
                .path("error").path("code").asText()).isEqualTo(ToolResponse.NOT_AUTHORIZED);

        UserFixtures.setAuthentication(UserFixtures.createCustomerUser(), Set.of(QuviRole.SL_EDITOR));
        assertThat(body(tables, "maskFormatPreview", filters)).isEqualTo(screen(preview));
        assertThat(read(tables, SemanticLayerSettingArea.NAME, "maskFormatPreview", Map.of("format", "LAST4"))
                .path("error").path("code").asText()).isEqualTo(ToolResponse.MISSING_ARGUMENT);
    }

    @Test
    void encryptionPreview_isTheScreensPreview_forOneTable() throws Exception {
        Map<String, Object> preview = Map.of("proxy", false, "disabledReason", "not a gateway", "matchedCount", 0,
                "cases", List.of(), "columns", List.of());
        when(controller.previewEnc(eq(11L), eq(VERSION), argThat(r -> r != null && r.getSql() == null)))
                .thenReturn(ok(preview));

        assertThat(body(tables, "encryptionPreview", Map.of("tableId", 11))).isEqualTo(screen(preview));
        assertThat(read(tables, SemanticLayerSettingArea.NAME, "encryptionPreview", Map.of())
                .path("error").path("code").asText()).isEqualTo(ToolResponse.MISSING_ARGUMENT);
    }

    @Test
    void accessRules_areTheScreensRules_forOneTable() throws Exception {
        SlAccessRuleDto rules = SlAccessRuleDto.builder().tableId(11L).rules(List.of(SlAccessRuleDto.Rule.builder()
                .type("where").enforcement("mandatory").expression("region = {{region}}").build())).build();
        when(controller.getAccessRuleConfig(11L, VERSION)).thenReturn(ok(rules));

        assertThat(body(tables, "accessRules", Map.of("tableId", 11))).isEqualTo(screen(rules));
        assertThat(read(tables, SemanticLayerSettingArea.NAME, "accessRules", Map.of())
                .path("error").path("code").asText()).isEqualTo(ToolResponse.MISSING_ARGUMENT);
    }

    @Test
    void accessRulePreview_shapesTheRulesBeingWritten_asTheScreensPreviewDoes() throws Exception {
        Map<String, Object> preview = Map.of("valid", true, "matchedCount", 1, "cases", List.of(
                Map.of("originalSql", "SELECT 1", "shapedSql", "SELECT 2", "applied", true)));
        SlAccessRulePreviewDto written = SlAccessRulePreviewDto.builder()
                .rules(List.of(SlAccessRuleDto.Rule.builder().type("column").enforcement("mandatory")
                        .expression("amount").condition("{{dept}} = 'A'").build()))
                .sqls(List.of("SELECT 1")).evalProfile("analyst").build();
        when(controller.previewAccessRules(11L, VERSION, written)).thenReturn(ok(preview));

        assertThat(body(tables, "accessRulePreview", Map.of("tableId", 11,
                "rules", List.of(Map.of("type", "column", "enforcement", "mandatory", "expression", "amount",
                        "condition", "{{dept}} = 'A'")),
                "sqls", List.of("SELECT 1"), "evalProfile", "analyst"))).isEqualTo(screen(preview));
        assertThat(read(tables, SemanticLayerSettingArea.NAME, "accessRulePreview", Map.of())
                .path("error").path("code").asText()).isEqualTo(ToolResponse.MISSING_ARGUMENT);
    }

    @Test
    void semanticContextItems_areTheScreensList_withBodiesAndCitations() throws Exception {
        SemanticContextListDto context = new SemanticContextListDto(List.of(new SemanticContextListDto.Item(51L,
                "SKILL", "fiscal year", "when a question names a year", true, "universe", List.of("NL2SQL"),
                List.of("SQL_AGENT"), "Use [[orders]].", List.of(new SemanticContextListDto.Citation("orders", "TABLE",
                "LIVE")), List.of())), new SemanticContextListDto.Applicability(true, false));
        when(controller.getSemanticContext(VERSION)).thenReturn(ok(context));

        assertThat(body(contexts, "items", Map.of(), "semanticContext")).isEqualTo(screen(context));
    }

    @Test
    void anArgumentTheViewDoesNotTake_isRefusedBeforeTheRequest() throws Exception {
        assertThat(read(tables, SemanticLayerSettingArea.NAME, "tables", Map.of("universeId", 9))
                .path("error").path("code").asText()).isEqualTo(ToolResponse.INVALID_ARGUMENT);
        verifyNoInteractions(controller);
    }

    @Test
    void someoneWhoDoesNotOpenTheScreen_isRefused() throws Exception {
        UserFixtures.setAuthentication(UserFixtures.createCustomerUser(), Set.of(QuviRole.ACCESS_ADMIN));

        assertThat(read(tables, SemanticLayerSettingArea.NAME, "tables", Map.of())
                .path("error").path("code").asText()).isEqualTo(ToolResponse.NOT_AUTHORIZED);
        verifyNoInteractions(controller);
    }

    private JsonNode screen(Object data) throws Exception {
        return spring.readTree(spring.writeValueAsString(data));
    }

    private JsonNode body(ReadSettingAreasHandler handler, String view, Map<String, Object> filters) throws Exception {
        return body(handler, view, filters, SemanticLayerSettingArea.NAME);
    }

    private JsonNode body(ReadSettingAreasHandler handler, String view, Map<String, Object> filters, String area)
            throws Exception {
        JsonNode out = read(handler, area, view, filters);
        assertThat(out.path("success").asBoolean()).as("%s", out).isTrue();
        assertThat(out.path("data").path("view").asText()).isEqualTo(view);
        return out.path("data").path("body");
    }

    private JsonNode read(ReadSettingAreasHandler handler, String area, String view, Map<String, Object> filters)
            throws Exception {
        Map<String, Object> args = Map.of("area", area, "view", view, "filters", filters);
        String tool = (handler == tables ? ToolName.LIST_TABLES : ToolName.LIST_CONTEXTS).wire();
        return JsonMappers.DEFAULT.readTree(whenSuccess(tool, handler.execute(state, tool, args)));
    }
}
