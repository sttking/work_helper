package com.daquv.quvi.service.dbbrowse;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import com.daquv.quvi.dto.query.ExecutionRewrite;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.service.sql.StatementTargetResolver;
import com.daquv.quvi.service.sql.WriteSettingService;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.write.WriteAuditLine;
import com.daquv.quvi.service.sql.write.WriteFenceLocator;
import com.daquv.quvi.service.sql.write.WriteRowRules;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — an approved write keeps the list of what its post-processing changed, in the same shape the
 * read paths keep: a substituted format, a resolved Semantic Layer name and a table name qualified with the DB
 * Source's schema each stay as one entry from what was written to what ran, and the decision line holds that list
 * beside the statement as written.
 *
 * Rule: SX-C4
 */
class ApprovedWriteKeepsItsRewritesTest {

    private static final DbSource CUBRID = DbSource.builder().id(1L).dbType(DbType.CUBRID)
            .connectionType(ConnectionType.JDBC).host("db").port(33000).databaseName("demodb").dbUserId("user1")
            .schemaName("sales").build();
    private static final String WRITTEN = "DELETE FROM open_orders WHERE state = 'open' "
            + "AND id IN (SELECT order_id FROM returns) AND created < '{{today}}'";

    private final DbBrowseService browse = mock(DbBrowseService.class);
    private final WriteSettingService settings = mock(WriteSettingService.class);
    private final WriteFenceLocator fences = mock(WriteFenceLocator.class);
    private final SqlExecutor executor = mock(SqlExecutor.class);
    private final AuditLogService audit = mock(AuditLogService.class);
    private final DbSourceService dbSources = mock(DbSourceService.class);
    private final AgentWriteService writes;

    @SuppressWarnings("unchecked")
    ApprovedWriteKeepsItsRewritesTest() {
        writes = new AgentWriteService(browse, new PhysicalSqlGateway(new SqlServiceFactory(),
                mock(ObjectProvider.class)), settings, fences, mock(WriteRowRules.class), executor,
                (ObjectProvider<QueryGuardGateService>) mock(ObjectProvider.class), new WriteAuditLine(audit),
                dbSources);
        when(dbSources.labelsByConnectionId()).thenAnswer(call -> DbSourceService.labelsOf(List.of(CUBRID)));
        when(settings.opens(any())).thenReturn(true);
        when(fences.locate(any(), any(), anyBoolean())).thenReturn(new WriteFenceLocator.Fence(List.of(), false));
        when(executor.executeWrites(anyList(), any(), anyString(), any()))
                .thenReturn(new SqlExecutor.WriteRun(List.of(3L), -1, null));
        SqlAnalysisService analysis = new SqlAnalysisService(new SemanticLayerLoader("u", null) {
            @Override
            public Map<String, Object> loadSemanticLayer() {
                return Map.of("semantic_tables", List.of(Map.of("name", "open_orders", "universe_source_id", 1,
                        "node_relation", Map.of("alias", "orders", "schema_name", "sales"),
                        "columns", List.of(Map.of("name", "state", "column", "status")))));
            }
        }, "cubrid");
        when(browse.resolvedVersionId(any(), anyString(), any())).thenReturn(7L);
        when(browse.writeRoute(any(), anyString(), anyString(), any())).thenReturn(new SemanticSqlGateway.Rewritten(
                WRITTEN, null, List.of(), List.of(), Map.of(), Map.of(), Set.of(), null,
                new SqlSourceRouter.Route(null, List.of("open_orders", "returns"), null),
                new StatementTargetResolver.Target(CUBRID, null, "cubrid", analysis, false)));
    }

    @Test
    void theDecisionLineHoldsWhatTheFormatTheNamesAndTheSchemaChanged() throws Exception {
        AgentWriteService.Write write = writes.recognize(CUBRID, "user1", null, WRITTEN).orElseThrow();

        assertThat(write.formatted()).startsWith("DELETE FROM sales.orders WHERE status = 'open' "
                + "AND id IN (SELECT order_id FROM sales.returns) AND created < '");
        assertThat(write.rewrites()).extracting(ExecutionRewrite::kind, ExecutionRewrite::from).containsExactly(
                tuple(ExecutionRewrite.Kind.DATE, "{{today}}"),
                tuple(ExecutionRewrite.Kind.SL, "open_orders"),
                tuple(ExecutionRewrite.Kind.SL, "state"),
                tuple(ExecutionRewrite.Kind.SL, "returns"));
        assertThat(write.rewrites()).filteredOn(r -> "returns".equals(r.from()))
                .extracting(ExecutionRewrite::to).containsExactly("sales.returns");

        assertThat(writes.respond(write, AgentWriteService.Mode.APPROVED, "user1").run().committed()).isTrue();

        ArgumentCaptor<String> summary = ArgumentCaptor.forClass(String.class);
        verify(audit).recordAs(eq("user1"), eq(AuditLogService.ACTION_WRITE), any(), eq(true), any(),
                summary.capture());
        JsonNode line = JsonMappers.DEFAULT.readTree(summary.getValue());
        assertThat(line.path("statement").asText()).isEqualTo(WRITTEN);
        assertThat(line.path("rewrites")).hasSize(write.rewrites().size());
        for (int i = 0; i < write.rewrites().size(); i++) {
            ExecutionRewrite expected = write.rewrites().get(i);
            assertThat(line.path("rewrites").get(i).path("kind").asText()).isEqualTo(expected.kind().name());
            assertThat(line.path("rewrites").get(i).path("from").asText()).isEqualTo(expected.from());
            assertThat(line.path("rewrites").get(i).path("to").asText()).isEqualTo(expected.to());
        }
    }
}
