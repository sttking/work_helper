package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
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
 * Purpose: invariant — the SQL editor learns the columns of a table under an Access Rule only from the header of a zero-row
 * query run as the person. A table refused as a whole or whose header cannot be fetched names no column, and a table no rule
 * touches costs no query.
 *
 * Rule: AS-A15, MSF-SC24
 */
class McpShapedColumnsToolTest {

    private static final String USER = "user1";
    private static final DbSource SOURCE = DbSource.builder().id(7L).dbType(DbType.POSTGRESQL).databaseName("db").build();

    private final List<String> executed = new ArrayList<>();
    private McpScreenToolService tools;

    @BeforeEach
    void setUp() {
        DbSourceService connections = mock(DbSourceService.class);
        when(connections.dbSourceForTurn(anyString(), any())).thenReturn(Optional.of(SOURCE));
        PhysicalSqlGateway physical = mock(PhysicalSqlGateway.class);
        when(physical.shaped(anyString(), any(), anyString(), any(), anyString(), any())).thenAnswer(i -> {
            String sql = i.getArgument(0);
            if (sql.contains("T_CLOSED")) {
                return new PhysicalSqlGateway.Shaped(null, "refused", true, List.of(), Set.of());
            }
            return new PhysicalSqlGateway.Shaped(ExecutableSqlFixtures.of(sql), null, !sql.contains("T_FREE"),
                    List.of(), Set.of());
        });
        SqlExecutor executor = mock(SqlExecutor.class);
        when(executor.streamBounded(any(), any(), any(), anyString(), anyString(), any(), any())).thenAnswer(i -> {
            String sql = i.<ExecutableSql>getArgument(0).sql();
            executed.add(sql);
            if (sql.contains("T_BROKEN")) {
                throw new IllegalStateException("connection lost");
            }
            i.<SqlExecutor.RowBatchHandler>getArgument(5).onHeader(List.of(
                    new ColumnHeader("ASSET_CODE", ColumnType.VARCHAR), new ColumnHeader("ST", ColumnType.VARCHAR)));
            return false;
        });
        AccessShapingService shaping = mock(AccessShapingService.class);
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.empty());
        DbBrowseService browse = new DbBrowseService(connections, mock(UniverseSourceViewService.class),
                mock(SettingService.class), mock(InformationSchemaService.class), executor,
                mock(SemanticSqlGateway.class), physical, mock(TableRemarkService.class), shaping,
                mock(ReverseCodeMappingApplier.class));
        ScreenTablesFixture tables = new ScreenTablesFixture().person(USER, 7L);
        Map.of("Assets", "T_ASSET", "Closed", "T_CLOSED", "Broken", "T_BROKEN", "Free", "T_FREE").forEach(
                (name, table) -> tables.table(7L, new ScreenTablesFixture.Table(name, 21L, "public", table, Map.of())));
        ToolPolicyService policy = mock(ToolPolicyService.class);
        when(policy.forSurface(McpSurface.DATA.getServerName())).thenReturn(ToolCallGate.ALLOW_ALL);
        tools = new McpScreenToolService(List.of(new McpShapedColumnsTool(browse, tables.build())), policy,
                mock(AuditLogService.class));
    }

    private JsonNode tablesOf(String... names) throws Exception {
        JsonNode result = tools.callTool(USER, "ShapedColumns", Map.of("tables", List.of(names)), USER);
        assertThat(result.path("isError").asBoolean()).as(result.toString()).isFalse();
        return JsonMappers.DEFAULT.readTree(result.path("content").path(0).path("text").asText())
                .path("data").path("tables");
    }

    @Test
    void aTableUnderARuleNamesTheColumnsOfItsZeroRowHeader() throws Exception {
        assertThat(tablesOf("Assets").toString())
                .isEqualTo("[{\"name\":\"Assets\",\"accessApplied\":true,\"columns\":[\"ASSET_CODE\",\"ST\"]}]");
        assertThat(executed).singleElement().asString().contains("WHERE 1 = 0");
    }

    @Test
    void aTableNoRuleTouchesIsNotQueried() throws Exception {
        assertThat(tablesOf("Free").toString()).isEqualTo("[{\"name\":\"Free\",\"accessApplied\":false}]");
        assertThat(executed).isEmpty();
    }

    @Test
    void aRefusedTableAndALostHeaderNameNoColumn_andAnUnknownTableIsLeftOut_withoutLosingTheOthers() throws Exception {
        assertThat(tablesOf("Closed", "Broken", "Nowhere", "Assets").toString()).isEqualTo(
                "[{\"name\":\"Closed\",\"accessApplied\":true,\"columns\":[]},"
                        + "{\"name\":\"Broken\",\"accessApplied\":true,\"columns\":[]},"
                        + "{\"name\":\"Assets\",\"accessApplied\":true,\"columns\":[\"ASSET_CODE\",\"ST\"]}]");
    }
}
