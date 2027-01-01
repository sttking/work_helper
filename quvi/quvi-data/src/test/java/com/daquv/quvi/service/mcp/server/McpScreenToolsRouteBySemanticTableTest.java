package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.dto.dbbrowse.TablePreviewDto;
import com.daquv.quvi.dto.dbbrowse.TablePreviewRequest;
import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.dbbrowse.DbBrowseService;
import com.daquv.quvi.service.dbbrowse.TableRemarkService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sql.ExecutableSql;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — a screen tool names its table the way the person's table list does, by its Semantic Layer name, and
 * the table takes it to its own DB Source and database name, as ExecuteSql routes a statement: a table on a second DB Source
 * of the Universe is read from that source, a column is read by its database name, and the answer is the REST path's for the
 * resolved source. A name that is not in the person's Semantic Layer — a database name, another Universe's table — is
 * refused before anything runs, so no name reaches a source outside the person's Universe.
 *
 * Rule: MSF-SC5
 */
class McpScreenToolsRouteBySemanticTableTest {

    private static final String USER = "user1";
    private static final String OTHER = "user2";
    private static final DbSource DEFAULT = DbSource.builder().id(7L).dbType(DbType.POSTGRESQL).databaseName("db").build();
    private static final DbSource SECOND = DbSource.builder().id(8L).dbType(DbType.POSTGRESQL).databaseName("ops").build();
    private static final Long ORDERS_BINDING = 21L;
    private static final Long BRANCHES_BINDING = 22L;

    /** Each read: the person, the DB Source it ran on, and the statement. */
    private record Read(String user, Long dbSource, String statement) {
    }

    private final List<Read> reads = new ArrayList<>();
    private DbBrowseService browse;
    private McpScreenToolService tools;

    @BeforeEach
    void setUp() {
        DbSourceService connections = mock(DbSourceService.class);
        when(connections.dbSourceForTurn(anyString(), isNull())).thenReturn(Optional.of(DEFAULT));
        when(connections.dbSourceForTurn(anyString(), eq(ORDERS_BINDING))).thenReturn(Optional.of(DEFAULT));
        when(connections.dbSourceForTurn(anyString(), eq(BRANCHES_BINDING))).thenReturn(Optional.of(SECOND));

        InformationSchemaService catalog = mock(InformationSchemaService.class);
        when(catalog.getColumns(eq(7L), eq("T_ORDERS"), eq("sales"))).thenReturn(List.of(
                DbColumnMetadataDto.builder().columnName("DEPT_CD").dataType("varchar").build()));
        when(catalog.getColumns(eq(8L), eq("T_BRANCH"), eq("ops"))).thenReturn(List.of(
                DbColumnMetadataDto.builder().columnName("REGION").dataType("varchar").build()));

        PhysicalSqlGateway physical = mock(PhysicalSqlGateway.class);
        when(physical.shaped(anyString(), any(), anyString(), any(), anyString(), any())).thenAnswer(i -> {
            reads.add(new Read(i.getArgument(2), i.<DbSource>getArgument(1).getId(), i.getArgument(0)));
            return new PhysicalSqlGateway.Shaped(ExecutableSqlFixtures.of(i.getArgument(0)), null, false, List.of(),
                    Set.of(), List.of());
        });
        SqlExecutor executor = mock(SqlExecutor.class);
        when(executor.streamBounded(any(), any(), any(), anyString(), anyString(), any(), any())).thenAnswer(i -> {
            String sql = i.<ExecutableSql>getArgument(0).sql();
            SqlExecutor.RowBatchHandler handler = i.getArgument(5);
            if (sql.contains("quvi_count")) {
                handler.onHeader(List.of(new ColumnHeader("quvi_value", ColumnType.VARCHAR),
                        new ColumnHeader("quvi_count", ColumnType.BIGINT)));
                handler.onBatch(new ArrayList<>(List.<Object[]>of(new Object[]{"East", 2L})));
            } else {
                handler.onHeader(List.of(new ColumnHeader("REGION", ColumnType.VARCHAR)));
                handler.onBatch(new ArrayList<>(List.<Object[]>of(new Object[]{"East"})));
            }
            return false;
        });
        AccessShapingService shaping = mock(AccessShapingService.class);
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.empty());
        browse = new DbBrowseService(connections, mock(UniverseSourceViewService.class), mock(SettingService.class),
                catalog, executor, mock(SemanticSqlGateway.class), physical, mock(TableRemarkService.class), shaping,
                mock(ReverseCodeMappingApplier.class));

        McpScreenTables tables = new ScreenTablesFixture().person(USER, 7L).person(OTHER, 9L)
                .table(7L, new ScreenTablesFixture.Table("Orders", ORDERS_BINDING, "sales", "T_ORDERS",
                        Map.of("Dept", "DEPT_CD")))
                .table(7L, new ScreenTablesFixture.Table("Branches", BRANCHES_BINDING, "ops", "T_BRANCH",
                        Map.of("Region", "REGION")))
                .table(9L, new ScreenTablesFixture.Table("Payroll", 31L, "hr", "T_PAY", Map.of()))
                .build();
        ToolPolicyService policy = mock(ToolPolicyService.class);
        when(policy.forSurface(McpSurface.DATA.getServerName())).thenReturn(ToolCallGate.ALLOW_ALL);
        tools = new McpScreenToolService(List.of(new McpTablePreviewTool(browse, tables)), policy,
                mock(AuditLogService.class));
    }

    private JsonNode call(String user, String tool, Map<String, Object> arguments) {
        JsonNode result = tools.callTool(user, tool, arguments, user);
        String text = result.path("content").path(0).path("text").asText();
        if (result.path("isError").asBoolean()) {
            return JsonMappers.DEFAULT.createObjectNode().put("refused", text);
        }
        // the screen's part of the answer is the structured one when the tool keeps the model's part short
        if (result.has("structuredContent")) {
            return result.path("structuredContent").path("data");
        }
        try {
            return JsonMappers.DEFAULT.readTree(text).path("data");
        } catch (Exception e) {
            throw new IllegalStateException(text, e);
        }
    }

    @Test
    void aTableOnASecondDbSourceIsReadFromThatSource_byItsDatabaseName() {
        JsonNode page = call(USER, "TablePreview", Map.of("table", "Branches",
                "sort", Map.of("column", "Region", "direction", "desc")));

        assertThat(page.path("refused").isMissingNode()).as(page.toString()).isTrue();
        assertThat(reads).singleElement().satisfies(read -> {
            assertThat(read.user()).isEqualTo(USER);
            assertThat(read.dbSource()).as("not the person's default source").isEqualTo(SECOND.getId());
            assertThat(read.statement()).contains("T_BRANCH").contains("ops");
        });
        assertThat(page.path("tableName").asText()).isEqualTo("T_BRANCH");
    }

    @Test
    void theAnswerIsTheRestPathsForTheResolvedSource() {
        JsonNode page = call(USER, "TablePreview", Map.of("table", "Orders", "limit", 10,
                "filters", List.of(Map.of("column", "Dept", "values", List.of("A01")))));
        TablePreviewDto direct = browse.preview(USER, new TablePreviewRequest(ORDERS_BINDING, "T_ORDERS", "sales", 10, null,
                null, List.of(new TablePreviewRequest.ColumnFilter("DEPT_CD", List.of("A01"), false))));
        assertThat(page.toString()).isEqualTo(JsonMappers.DEFAULT.valueToTree(direct).toString());

        assertThat(reads).extracting(Read::dbSource).containsExactly(7L, 7L);
    }

    @Test
    void aNameNotInThePersonsSemanticLayerIsRefusedAsTheRestPathRefusesAnUnknownTable_beforeAnythingRuns() {
        for (String name : List.of("Nowhere", "T_BRANCH", "ops.T_BRANCH", "Payroll")) {
            assertThat(call(USER, "TablePreview", Map.of("table", name)).path("refused").asText()).as(name)
                    .contains("테이블을 찾을 수 없습니다: " + name);
        }
        assertThat(reads).isEmpty();
    }

    @Test
    void aPersonOfAnotherUniverseCannotReachThisUniversesSourceByNamingItsTable() {
        for (String name : List.of("Orders", "Branches")) {
            assertThat(call(OTHER, "TablePreview", Map.of("table", name)).path("refused").asText()).as(name)
                    .contains("테이블을 찾을 수 없습니다");
        }
        assertThat(reads).isEmpty();
    }
}
