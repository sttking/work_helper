package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;

/**
 * Purpose: invariant — a Semantic Layer component's address is read as the person who reads it, from the Version their
 *          connection reads: a Semantic Table closed to them, and the Expressions and Joins that use it, are as absent
 *          as one that never existed, and every way of not finding gets the same answer.
 *
 * Rule: MSF-DC6
 */
class McpComponentResourcesTest {

    private static final long UNIVERSE = 3L;
    private static final long VERSION = 11L;
    private static final String USER = "u1";
    private static final String MANIFEST = """
            {"semantic_tables":[
              {"name":"Orders","description":"Customer orders","columns":[
                {"name":"id","type":"bigint","description":"Order id"},
                {"name":"amount","type":"number","description":"Order total"}]},
              {"name":"Salary","description":"Pay","columns":[{"name":"pay","type":"number"}],
               "access_rules":[{"type":"deny","enforcement":"mandatory","expression":"{{dept}} IN ('1000')"}]}],
             "expressions":[
               {"name":"big_orders","expr":"Orders.amount > 100","referenceable":true},
               {"name":"total_pay","expr":"SUM(Salary.pay)"},
               {"expr":"Orders.id IS NOT NULL"}],
             "join_graph":{"edges":[
               {"name":"orders_salary","expr":"JOIN Salary ON Salary.pay = Orders.amount"},
               {"name":"orders_self","expr":"JOIN Orders o2 ON o2.id = Orders.id"}]}}
            """;

    private final McpDataPlaneService dataPlane = mock(McpDataPlaneService.class);
    private final SemanticService semantic = mock(SemanticService.class);
    private final SettingService settings = mock(SettingService.class);
    private final AuditLogService audit = mock(AuditLogService.class);
    private final AtomicBoolean tableSchemaOpen = new AtomicBoolean(true);
    private final McpSession session = mock(McpSession.class);
    private McpComponentResources resources;

    @BeforeEach
    void setUp() {
        when(settings.universeIdOf(USER)).thenReturn(UNIVERSE);
        when(dataPlane.versionReadBy(session, USER)).thenReturn(VERSION);
        when(semantic.findSemanticLayerJsonByVersionId(VERSION)).thenReturn(MANIFEST);
        ToolPolicyService policy = mock(ToolPolicyService.class);
        when(policy.forSurface(McpSurface.DATA.getServerName())).thenReturn((user, tool) ->
                tableSchemaOpen.get() ? ToolCallGate.Decision.ALLOW : ToolCallGate.Decision.deny("closed", "closed"));
        resources = new McpComponentResources(dataPlane, semantic, settings, policy, audit);
        RequestAttributeContext.set(RequestAttributes.of(Map.of("dept", "9000")));
    }

    @AfterEach
    void clear() {
        RequestAttributeContext.clear();
    }

    private McpSkillsResponder.Answer read(String uri) {
        return resources.read(session, USER, uri);
    }

    private JsonNode body(String uri) throws Exception {
        McpSkillsResponder.Answer answer = read(uri);
        assertThat(answer.errorMessage()).as(uri).isNull();
        JsonNode content = answer.result().path("contents").path(0);
        assertThat(content.path("uri").asText()).isEqualTo(uri);
        assertThat(content.path("mimeType").asText()).isEqualTo("application/json");
        return JsonMappers.DEFAULT.readTree(content.path("text").asText());
    }

    @Test
    void aTableIsReadWithItsColumnsAndTheirAddresses() throws Exception {
        JsonNode table = body("quvi-data://3/tables/Orders");

        assertThat(table.path("name").asText()).isEqualTo("Orders");
        assertThat(table.path("description").asText()).isEqualTo("Customer orders");
        assertThat(table.path("columns")).extracting(c -> c.path("uri").asText()).containsExactly(
                "quvi-data://3/tables/Orders/columns/id", "quvi-data://3/tables/Orders/columns/amount");
        assertThat(table.path("columns").path(1).path("type").asText()).isEqualTo("number");
    }

    @Test
    void aColumnAnExpressionAndAJoinAreRead() throws Exception {
        JsonNode column = body("quvi-data://3/tables/Orders/columns/amount");
        assertThat(column.path("table").asText()).isEqualTo("quvi-data://3/tables/Orders");
        assertThat(column.path("description").asText()).isEqualTo("Order total");

        JsonNode expression = body("quvi-data://3/expressions/big_orders");
        assertThat(expression.path("expr").asText()).isEqualTo("Orders.amount > 100");
        assertThat(expression.path("referenceable").asBoolean()).isTrue();

        assertThat(body("quvi-data://3/joins/orders_self").path("expr").asText())
                .isEqualTo("JOIN Orders o2 ON o2.id = Orders.id");
    }

    @Test
    void whatTheFilterHidesFromThePersonIsNotThereAndLooksLikeWhatNeverExisted() {
        McpSkillsResponder.Answer never = read("quvi-data://3/tables/Nowhere");
        List<String> hidden = List.of("quvi-data://3/tables/Salary", "quvi-data://3/tables/Salary/columns/pay",
                "quvi-data://3/expressions/total_pay", "quvi-data://3/joins/orders_salary");

        assertThat(never.result()).isNull();
        assertThat(never.errorCode()).isEqualTo(McpServer.ERR_RESOURCE_NOT_FOUND);
        for (String uri : hidden) {
            McpSkillsResponder.Answer answer = read(uri);
            assertThat(answer.result()).as(uri).isNull();
            assertThat(answer.errorCode()).as(uri).isEqualTo(never.errorCode());
            assertThat(answer.errorMessage()).as(uri).isEqualTo("Resource not found: " + uri);
        }
    }

    @Test
    void thePersonTheRuleLetsThroughReadsTheTableAndWhatUsesIt() throws Exception {
        RequestAttributeContext.set(RequestAttributes.of(Map.of("dept", "1000")));

        assertThat(body("quvi-data://3/tables/Salary").path("name").asText()).isEqualTo("Salary");
        assertThat(body("quvi-data://3/expressions/total_pay").path("expr").asText()).isEqualTo("SUM(Salary.pay)");
        assertThat(body("quvi-data://3/joins/orders_salary").path("name").asText()).isEqualTo("orders_salary");
    }

    @Test
    void anotherUniversesAddressAMalformedOneAndAClosedToolAreTheSameNotFound() {
        for (String uri : List.of("quvi-data://4/tables/Orders", "quvi-data://3/tables/orders",
                "quvi-data://3/tables/Orders/columns/missing", "quvi-data://3/tables/Sales Orders")) {
            McpSkillsResponder.Answer answer = read(uri);
            assertThat(answer.errorCode()).as(uri).isEqualTo(McpServer.ERR_RESOURCE_NOT_FOUND);
            assertThat(answer.errorMessage()).as(uri).isEqualTo("Resource not found: " + uri);
        }

        tableSchemaOpen.set(false);
        McpSkillsResponder.Answer closed = read("quvi-data://3/tables/Orders");
        assertThat(closed.errorCode()).isEqualTo(McpServer.ERR_RESOURCE_NOT_FOUND);
        assertThat(closed.errorMessage()).isEqualTo("Resource not found: quvi-data://3/tables/Orders");
    }

    @Test
    void theReasonANotFoundWasGivenIsOnlyInTheAuditLog() {
        read("quvi-data://4/tables/Orders");
        read("quvi-data://3/tables/Orders");

        verify(audit).recordAs(USER, "resource.read", McpSurface.DATA.getServerName(), false, "another Universe",
                "uri=quvi-data://4/tables/Orders");
        verify(audit).recordAs(USER, "resource.read", McpSurface.DATA.getServerName(), true, null,
                "uri=quvi-data://3/tables/Orders");
    }

    @Test
    void theListNamesWhatThePersonMayReadAndNoColumns() {
        ArrayNode listed = JsonMappers.DEFAULT.createArrayNode();

        resources.addTo(listed, session, USER);

        assertThat(listed).extracting(r -> r.path("uri").asText()).containsExactly(
                "quvi-data://3/tables/Orders", "quvi-data://3/expressions/big_orders",
                "quvi-data://3/joins/orders_self");
        assertThat(listed.path(0).path("description").asText()).isEqualTo("Customer orders");
    }

    @Test
    void theTemplatesGiveTheFourShapes() {
        ArrayNode templates = JsonMappers.DEFAULT.createArrayNode();

        resources.templatesTo(templates);

        assertThat(templates).extracting(t -> t.path("uriTemplate").asText()).containsExactly(
                "quvi-data://{universeId}/tables/{table}",
                "quvi-data://{universeId}/tables/{table}/columns/{column}",
                "quvi-data://{universeId}/expressions/{name}",
                "quvi-data://{universeId}/joins/{name}");
    }

    @Test
    void aPersonWithNoUniverseReadsNothing() {
        when(settings.universeIdOf(anyString())).thenReturn(null);
        ArrayNode listed = JsonMappers.DEFAULT.createArrayNode();

        resources.addTo(listed, session, USER);

        assertThat(listed).isEmpty();
        assertThat(read("quvi-data://3/tables/Orders").errorCode()).isEqualTo(McpServer.ERR_RESOURCE_NOT_FOUND);
    }
}
