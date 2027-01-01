package com.daquv.quvi.service.dbbrowse;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.AccessRuleType;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.audit.AuditActionKind;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;
import com.daquv.quvi.service.sql.ExecutionClearance;
import com.daquv.quvi.service.sql.ExecutableSql;
import com.daquv.quvi.service.sql.Exemption;
import com.daquv.quvi.service.sql.JdbcSubjectSession;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.service.sql.StatementTargetResolver;
import com.daquv.quvi.service.sql.WriteSettingService;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.analyze.WriteBreakdown;
import com.daquv.quvi.service.sql.write.WriteAuditLine;
import com.daquv.quvi.service.sql.write.WriteFenceLocator;
import com.daquv.quvi.service.sql.write.WriteRowRules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — a statement that is not read-only, received by the agent or MCP data surface ExecuteSql, is
 * judged top to bottom and from scratch on every call, the approved one included: refused saying writes are off on its
 * DB Source and only a System Admin turns them on, with the read-only check's reason, when its DB Source has writes
 * off; its Semantic Layer names resolved to physical ones that the person, the plan request and the run all see, and
 * refused when they cannot be resolved; refused when it touches tables on more than one DB Source, its DB Source could not be decided, or touches a fenced table — every table of its DB Source counting when its
 * tables could not all be read; refused when no person can be asked; otherwise
 * asked with its write breakdown, effects outside the DB, permission changes and unread parts first, the estimated
 * rows of a single fully read statement from one plan request. Only an approved call runs
 * it, under an approved-write exemption rather than a Query Guard judgment. Every call leaves one Write line in the
 * Audit Log — refused with its row, asked, declined with the person's reason, or run with its rows or the engine's
 * error kind — naming the DB Source the statement was judged on, whose Actor is the requester when refused and the
 * person who decided otherwise. An approved write rolled back for changing more rows than its DB Source's result row
 * cap is told to split the change into separate writes, each held to the cap on its own, since more statements in one
 * write count toward the same cap.
 *
 * Rule: SX-C6, SX-C10, AU-C9, YJ-Q029, MSF-C16
 */
class AgentWriteServiceTest {

    private static final DbSource SOURCE = DbSource.builder().id(1L).dbType(DbType.POSTGRESQL)
            .connectionType(ConnectionType.JDBC).host("db").port(5432).databaseName("shop").build();
    private static final String DELETE = "DELETE FROM orders WHERE status = 'open'";

    private final DbBrowseService browse = mock(DbBrowseService.class);
    private final WriteSettingService settings = mock(WriteSettingService.class);
    private final WriteFenceLocator fences = mock(WriteFenceLocator.class);
    private final WriteRowRules rowRules = mock(WriteRowRules.class);
    private final SqlExecutor executor = mock(SqlExecutor.class);
    private final AuditLogService audit = mock(AuditLogService.class);
    private final DbSourceService dbSources = mock(DbSourceService.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<QueryGuardGateService> gate = mock(ObjectProvider.class);
    @SuppressWarnings("unchecked")
    private final PhysicalSqlGateway gateway = new PhysicalSqlGateway(new SqlServiceFactory(),
            mock(ObjectProvider.class));
    private final AgentWriteService writes;

    AgentWriteServiceTest() {
        writes = new AgentWriteService(browse, gateway, settings, fences, rowRules, executor, gate,
                new WriteAuditLine(audit), dbSources);
        when(dbSources.labelsByConnectionId()).thenAnswer(call -> DbSourceService.labelsOf(List.of(SOURCE)));
        when(browse.resolvedVersionId(any(), anyString(), any())).thenReturn(7L);
        route(List.of(), null);
        when(settings.opens(1L)).thenReturn(true);
        when(fences.locate(eq(1L), any(), anyBoolean())).thenReturn(new WriteFenceLocator.Fence(List.of(), false));
        when(executor.execute(any(), any(), anyString(), anyString(), any(ExecutionClearance.class)))
                .thenReturn(new SqlResult(List.of(new ColumnHeader("QUERY PLAN", ColumnType.VARCHAR)),
                        List.<Object[]>of(new Object[]{"[{\"Plan\": {\"Node Type\": \"ModifyTable\", \"Plan Rows\": 0, "
                                + "\"Plans\": [{\"Node Type\": \"Seq Scan\", \"Plan Rows\": 42}]}}]"})));
        when(executor.executeWrites(anyList(), any(), anyString(), any()))
                .thenReturn(new SqlExecutor.WriteRun(List.of(42L), -1, null));
    }

    private void route(List<SqlAnalysisService.AppliedRewrite> names, String rejectReason) {
        SqlSourceRouter.Route route = new SqlSourceRouter.Route(null, List.of("orders", "events"), rejectReason);
        when(browse.writeRoute(any(), anyString(), anyString(), any())).thenReturn(new SemanticSqlGateway.Rewritten(
                DELETE, rejectReason, List.of(), names, Map.of(), Map.of(), Set.of(), null, route,
                new StatementTargetResolver.Target(SOURCE, null, "postgres", null, false)));
    }

    private AgentWriteService.Write write(String sql) {
        return writes.recognize(SOURCE, "user1", null, sql).orElseThrow();
    }

    private String line(boolean allowed) {
        ArgumentCaptor<String> summary = ArgumentCaptor.forClass(String.class);
        verify(audit).recordAs(eq("user1"), eq(AuditLogService.ACTION_WRITE), any(), eq(allowed), any(),
                summary.capture());
        return summary.getValue();
    }

    @Test
    void aReadOnlySelectIsNoWrite() {
        assertThat(writes.recognize(SOURCE, "user1", null, "SELECT id FROM orders")).isEmpty();
    }

    @Test
    void writesOffRefusesSayingWritesAreOffAndWhoTurnsThemOn() {
        when(settings.opens(1L)).thenReturn(false);

        AgentWriteService.Response response = writes.respond(write(DELETE), AgentWriteService.Mode.ASK, "user1");

        assertThat(response.refusal()).isEqualTo(AgentWriteService.Refusal.WRITES_OFF);
        assertThat(response.message()).startsWith("Not run").contains("writes are off on this DB Source",
                "System Admin", "Only read-only queries are allowed. Found: DELETE", "Nothing was written");
        assertThat(line(false)).contains("\"decision\":\"refused\"", "SX-C6 row 1", "SX-C3 row 2",
                "Only read-only queries are allowed. Found: DELETE");
    }

    private void routeWithLayer() {
        SqlAnalysisService analysis = new SqlAnalysisService(new SemanticLayerLoader("u", null) {
            @Override
            public Map<String, Object> loadSemanticLayer() {
                return Map.of("semantic_tables", List.of(Map.of("name", "open_orders", "universe_source_id", 1,
                        "node_relation", Map.of("alias", "orders", "schema_name", "sales"),
                        "columns", List.of(Map.of("name", "state", "column", "status")))),
                        "expressions", List.of(Map.of("name", "doubled", "expr", "status || status")));
            }
        }, "postgres");
        SqlSourceRouter.Route route = new SqlSourceRouter.Route(null, List.of("open_orders"), null);
        when(browse.writeRoute(any(), anyString(), anyString(), any())).thenReturn(new SemanticSqlGateway.Rewritten(
                DELETE, null, List.of(), List.of(), Map.of(), Map.of(), Set.of(), null, route,
                new StatementTargetResolver.Target(SOURCE, null, "postgres", analysis, false)));
    }

    @Test
    @SuppressWarnings("unchecked")
    void semanticLayerNamesAreResolvedAndThePlanRequestAndTheRunSeeThePhysicalTarget() {
        routeWithLayer();
        String physical = "UPDATE sales.orders SET status = 'done' WHERE status = 'open'";

        AgentWriteService.Write write = write("UPDATE open_orders SET state = 'done' WHERE state = 'open'");
        AgentWriteService.Response response = writes.respond(write, AgentWriteService.Mode.ASK, "user1");

        assertThat(response.refused()).isFalse();
        assertThat(response.ask().targets()).containsExactly("sales.orders");
        assertThat(write.formatted()).isEqualTo(physical);
        ArgumentCaptor<ExecutableSql> plan = ArgumentCaptor.forClass(ExecutableSql.class);
        verify(executor).execute(plan.capture(), eq(SOURCE), eq("write-plan"), eq("user1"),
                any(ExecutionClearance.class));
        assertThat(plan.getValue().sql()).isEqualTo("EXPLAIN (FORMAT JSON) " + physical);

        writes.respond(write, AgentWriteService.Mode.APPROVED, "user1");
        ArgumentCaptor<List<ExecutableSql>> ran = ArgumentCaptor.forClass(List.class);
        verify(executor).executeWrites(ran.capture(), eq(SOURCE), eq("user1"), any());
        assertThat(ran.getValue()).extracting(ExecutableSql::sql).containsExactly(physical);
    }

    @Test
    void aWriteThatCallsAnExpressionIsRefused() {
        routeWithLayer();

        AgentWriteService.Write write = write("UPDATE open_orders SET state = EXPRESSION('doubled')");
        AgentWriteService.Response response = writes.respond(write, AgentWriteService.Mode.ASK, "user1");

        assertThat(response.refusal()).isEqualTo(AgentWriteService.Refusal.NAMES);
        assertThat(response.message()).contains("EXPRESSION()");
        assertThat(line(false)).contains("SX-C6 row 2");
        verify(executor, never()).executeWrites(anyList(), any(), anyString(), any());
        assertThatThrownBy(() -> gateway.approvedWrite(write.postProcessed()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(gateway.writePlan(write.postProcessed())).isEmpty();
    }

    @Test
    void tablesOnSeveralSourcesAreRefused() {
        route(List.of(), "these tables sit on several DB Sources");

        assertThat(writes.respond(write(DELETE), AgentWriteService.Mode.ASK, "user1").refusal())
                .isEqualTo(AgentWriteService.Refusal.SEVERAL_SOURCES);
        verify(executor, never()).executeWrites(anyList(), any(), anyString(), any());
    }

    @Test
    void aFailedSourceDecisionRefusesWithItsReasonInsteadOfStayingOnTheCallingSource() {
        when(browse.writeRoute(any(), anyString(), anyString(), any()))
                .thenThrow(new IllegalStateException("no active main Version"));

        AgentWriteService.Response response = writes.respond(write(DELETE), AgentWriteService.Mode.ASK, "user1");

        assertThat(response.refusal()).isEqualTo(AgentWriteService.Refusal.CANNOT_RUN);
        assertThat(response.message()).contains("no active main Version").contains("Nothing was written.");
        verify(executor, never()).executeWrites(anyList(), any(), anyString(), any());
    }

    @Test
    void aFencedTableIsRefusedAndUnreadTablesAreFencedByTheWholeSource() {
        when(fences.locate(eq(1L), any(), eq(true))).thenReturn(new WriteFenceLocator.Fence(List.of("orders"), false));
        assertThat(writes.respond(write(DELETE), AgentWriteService.Mode.APPROVED, "user1").refusal())
                .isEqualTo(AgentWriteService.Refusal.FENCED);

        when(fences.locate(eq(1L), any(), eq(false))).thenReturn(new WriteFenceLocator.Fence(List.of("payroll"), false));
        AgentWriteService.Response unread = writes.respond(write("CALL archive_orders()"),
                AgentWriteService.Mode.ASK, "user1");

        assertThat(unread.refusal()).isEqualTo(AgentWriteService.Refusal.FENCED);
        assertThat(unread.message()).contains("could not all be read").doesNotContain("payroll");
        verify(executor, never()).executeWrites(anyList(), any(), anyString(), any());
    }

    @Test
    void aRowRuledTableIsWrittenHeldToItsRuleAndNothingShowsTheRulesValues() {
        when(fences.locate(eq(1L), any(), anyBoolean())).thenReturn(
                new WriteFenceLocator.Fence(List.of(), false, List.of(), List.of("orders")));
        String within = "DELETE FROM orders WHERE (status = 'open') AND (owner = 'user1@example.com')";
        when(rowRules.hold(eq(SOURCE), eq("user1"), anyList(), any(), any())).thenReturn(
                new WriteRowRules.Held(null, List.of(new WriteRowRules.Statement(within, true))));
        when(executor.executeWrites(anyList(), any(), any(), anyString(), any()))
                .thenReturn(new SqlExecutor.WriteRun(List.of(3L), -1, null));

        AgentWriteService.Response asked = writes.respond(write(DELETE), AgentWriteService.Mode.ASK, "user1");

        assertThat(asked.ask().note()).contains("Access Rule", "orders");
        assertThat(asked.ask().writeBreakdown().toString()).doesNotContain("scale").doesNotContain("user1@example.com");
        assertThat(asked.message()).doesNotContain("user1@example.com");
        verify(executor, never()).execute(any(), any(), anyString(), anyString(), any(ExecutionClearance.class));

        assertThat(writes.respond(write(DELETE), AgentWriteService.Mode.APPROVED, "user1").run().committed()).isTrue();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<ExecutableSql>> ran = ArgumentCaptor.forClass(List.class);
        verify(executor).executeWrites(ran.capture(), eq(Set.of(0)), eq(SOURCE), eq("user1"), any());
        assertThat(ran.getValue()).extracting(ExecutableSql::sql).containsExactly(within);
    }

    @Test
    void aRowRuledTableThatCannotBeHeldIsRefusedWithTheReason() {
        when(fences.locate(eq(1L), any(), anyBoolean())).thenReturn(
                new WriteFenceLocator.Fence(List.of(), false, List.of(), List.of("orders")));
        when(rowRules.hold(any(), anyString(), anyList(), any(), any())).thenReturn(
                new WriteRowRules.Held("a row rule stands on orders", List.of()));

        AgentWriteService.Response response = writes.respond(write(DELETE), AgentWriteService.Mode.APPROVED, "user1");

        assertThat(response.refusal()).isEqualTo(AgentWriteService.Refusal.FENCED);
        assertThat(response.message()).contains("a row rule stands on orders", "Nothing was written");
    }

    @Test
    void aDenyRuleRefusesAtThePolicyGradeNamingNoTableAndIsJudgedByWhoeverCallsNow() {
        WriteFenceLocator.Rule deny = new WriteFenceLocator.Rule("orders", AccessRuleType.DENY,
                "{{groups}} IN ('ops')", Map.of());
        when(fences.locate(eq(1L), any(), eq(true)))
                .thenReturn(new WriteFenceLocator.Fence(List.of(), false, List.of(deny)));
        AgentWriteService.Write write = write(DELETE);

        AgentWriteService.Response outsider = RequestAttributeContext.supplyWith(
                RequestAttributes.of(Map.of("groups", List.of("sales"))),
                () -> writes.respond(write, AgentWriteService.Mode.APPROVED, "user1"));
        AgentWriteService.Response insider = RequestAttributeContext.supplyWith(
                RequestAttributes.of(Map.of("groups", List.of("ops"))),
                () -> writes.respond(write, AgentWriteService.Mode.ASK, "user1"));

        assertThat(outsider.refusal()).isEqualTo(AgentWriteService.Refusal.ACCESS_DENIED);
        assertThat(outsider.grade()).isEqualTo("access_column_denied");
        assertThat(outsider.message()).contains("Nothing was written").doesNotContain("orders");
        assertThat(insider.refused()).isFalse();
        verify(executor, never()).executeWrites(anyList(), any(), anyString(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"DELETE FROM a; COMMIT; DELETE FROM b", "DELETE FROM a; ROLLBACK",
            "BEGIN; DELETE FROM a", "START TRANSACTION; DELETE FROM a", "DELETE FROM a; SAVEPOINT s1",
            "DELETE FROM a; END"})
    void aWriteHoldingATransactionStatementIsRefusedBeforeAndAfterApproval(String sql) {
        for (AgentWriteService.Mode mode : List.of(AgentWriteService.Mode.ASK, AgentWriteService.Mode.APPROVED)) {
            AgentWriteService.Response response = writes.respond(write(sql), mode, "user1");

            assertThat(response.refusal()).isEqualTo(AgentWriteService.Refusal.CANNOT_RUN);
            assertThat(response.message()).contains("transaction statement", "Nothing was written");
        }
        verify(executor, never()).executeWrites(anyList(), any(), anyString(), any());
    }

    /** 승인한 사람을 벗어날 수 있는 쓰기는 카드에 오르지 않는다 — 실행기의 거부만으로는 사람이 못 도는 것을 승인하게 된다. */
    @Test
    void aWriteThatCouldLeaveItsPersonIsRefusedBeforeAndAfterApproval() {
        when(executor.leavesSubject(any(), eq(List.of("SET LOCAL \"role\" = 'user2'", "DELETE FROM a"))))
                .thenReturn(true);
        for (AgentWriteService.Mode mode : List.of(AgentWriteService.Mode.ASK, AgentWriteService.Mode.APPROVED)) {
            AgentWriteService.Response response = writes.respond(
                    write("SET LOCAL \"role\" = 'user2'; DELETE FROM a"), mode, "user1");

            assertThat(response.refusal()).isEqualTo(AgentWriteService.Refusal.CANNOT_RUN);
            assertThat(response.message()).contains("who it runs as", "Nothing was written");
        }
        verify(executor, never()).executeWrites(anyList(), any(), anyString(), any());
    }

    @Test
    void aWriteStoppedForItsPersonSaysQuviRolledItBack() {
        when(executor.executeWrites(anyList(), any(), anyString(), any())).thenReturn(new SqlExecutor.WriteRun(
                List.of(1L), 1, mock(JdbcSubjectSession.SubjectChanged.class)));

        AgentWriteService.Response ran = writes.respond(write(DELETE), AgentWriteService.Mode.APPROVED, "user1");

        assertThat(ran.message()).contains("the server stopped at statement 2", "rolled back").doesNotContain("the DB refused");
        assertThat(line(false)).contains("subject_changed");
    }

    @Test
    void ordinaryWritesAndBlockWordsAreNotTransactionStatements() {
        assertThat(WriteBreakdown.controlsTransaction("DELETE FROM a; UPDATE b SET c = 1", "postgres")).isFalse();
        assertThat(WriteBreakdown.controlsTransaction("SET TRANSACTION ISOLATION LEVEL SERIALIZABLE", "postgres"))
                .isFalse();
        assertThat(WriteBreakdown.controlsTransaction("BEGIN TRY; END TRY", "mssql")).isFalse();
    }

    @Test
    void noOneToAskRefuses() {
        AgentWriteService.Response response = writes.respond(write(DELETE), AgentWriteService.Mode.NO_ONE_TO_ASK,
                "user1");

        assertThat(response.refusal()).isEqualTo(AgentWriteService.Refusal.NO_ONE_TO_ASK);
        assertThat(line(false)).contains("SX-C6 row 5");
    }

    @Test
    @SuppressWarnings("unchecked")
    void otherwiseItIsAskedWithItsBreakdownAndScale() {
        AgentWriteService.Response response = writes.respond(write(DELETE), AgentWriteService.Mode.ASK, "user1");

        assertThat(response.refused()).isFalse();
        assertThat(response.run()).isNull();
        AgentWriteService.Ask ask = response.ask();
        Map<String, Object> statement = ((List<Map<String, Object>>) ask.writeBreakdown().get("statements")).get(0);
        assertThat(statement).containsEntry("action", "DELETE").containsEntry("scale", 42L);
        assertThat(ask.targets()).containsExactly("orders");
        assertThat(line(true)).contains("\"decision\":\"asked\"", "SX-C3 row 2");
        verify(executor, never()).executeWrites(anyList(), any(), anyString(), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void effectsOutsideTheDbComeFirstAndSeveralStatementsGetNoScale() {
        AgentWriteService.Ask ask = writes.respond(write("SELECT pg_terminate_backend(123)"),
                AgentWriteService.Mode.ASK, "user1").ask();
        Map<String, Object> statement = ((List<Map<String, Object>>) ask.writeBreakdown().get("statements")).get(0);
        assertThat(statement.keySet().iterator().next()).isEqualTo("outside_effects");

        AgentWriteService.Ask two = writes.respond(write("DELETE FROM a; DELETE FROM b"),
                AgentWriteService.Mode.ASK, "user1").ask();
        ((List<Map<String, Object>>) two.writeBreakdown().get("statements"))
                .forEach(s -> assertThat(s).doesNotContainKey("scale"));
    }

    @Test
    void anApprovedCallIsJudgedAgainAndRunsUnderTheApprovedWriteExemption() {
        when(settings.opens(1L)).thenReturn(false);
        AgentWriteService.Write write = write(DELETE);
        assertThat(writes.respond(write, AgentWriteService.Mode.APPROVED, "user1").refused()).isTrue();
        verify(executor, never()).executeWrites(anyList(), any(), anyString(), any());

        when(settings.opens(1L)).thenReturn(true);
        AgentWriteService.Response ran = writes.respond(write, AgentWriteService.Mode.APPROVED, "user1");

        assertThat(ran.run().committed()).isTrue();
        ArgumentCaptor<ExecutionClearance> clearance = ArgumentCaptor.forClass(ExecutionClearance.class);
        verify(executor).executeWrites(anyList(), eq(SOURCE), eq("user1"), clearance.capture());
        assertThat(clearance.getValue()).isInstanceOf(Exemption.class);
        assertThat(((Exemption) clearance.getValue()).reason()).contains("승인한 쓰기");
        verify(gate, never()).getIfAvailable();
        assertThat(line(true)).contains("\"decision\":\"approved\"", "committed", "\"rowsChanged\":[42]",
                "SX-C3 row 2");
    }

    @Test
    void anEngineRefusalIsRecordedWithItsKind() {
        when(executor.executeWrites(anyList(), any(), anyString(), any())).thenReturn(
                new SqlExecutor.WriteRun(List.of(), 0, new SQLException("permission denied", "42501")));

        AgentWriteService.Response ran = writes.respond(write(DELETE), AgentWriteService.Mode.APPROVED, "user1");

        assertThat(ran.run().committed()).isFalse();
        assertThat(ran.message()).contains("permission_denied", "rolled back");
        ArgumentCaptor<String> reason = ArgumentCaptor.forClass(String.class);
        verify(audit).recordAs(eq("user1"), eq(AuditLogService.ACTION_WRITE), any(), eq(false), reason.capture(),
                any());
        assertThat(reason.getValue()).startsWith("permission_denied");
    }

    @Test
    void aWriteOverTheResultRowCapIsToldToSplitIntoSeparateWritesNotMoreStatements() {
        SqlExecutor.RowsChangedOverCap over = mock(SqlExecutor.RowsChangedOverCap.class);
        when(over.cap()).thenReturn(2L);
        when(over.changed()).thenReturn(3L);
        when(executor.executeWrites(anyList(), any(), anyString(), any()))
                .thenReturn(new SqlExecutor.WriteRun(List.of(1L, 2L), 1, over));

        AgentWriteService.Response ran = writes.respond(write(DELETE), AgentWriteService.Mode.APPROVED, "user1");

        assertThat(ran.message()).contains("statement 2", "rows changed to 3", "result row cap of 2", "rolled back",
                "separate writes, each approved and held to the cap on its own").doesNotContain("smaller statements");
    }

    @Test
    void aDeclineIsRecordedAsThePersonWhoDeclinedWithTheirReason() {
        writes.declined("user2", SOURCE, DELETE, "wrong table");

        ArgumentCaptor<String> summary = ArgumentCaptor.forClass(String.class);
        verify(audit).recordAs(eq("user2"), eq(AuditLogService.ACTION_WRITE), any(), eq(true), eq("wrong table"),
                summary.capture());
        assertThat(summary.getValue()).contains("\"decision\":\"declined\"", "wrong table", "SX-C3 row 2",
                "Only read-only queries are allowed. Found: DELETE");
    }

    @Test
    void aWriteLineNamesTheSx3RowThatMadeTheStatementAWrite() {
        writes.respond(write("SELECT id FROM orders FOR UPDATE"), AgentWriteService.Mode.ASK, "user1");
        assertThat(line(true)).contains("SX-C3 row 3");
    }

    @Test
    void aDeclineNamesTheDbSourceTheStatementWasJudgedOn() {
        DbSource other = DbSource.builder().id(2L).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .host("warehouse").port(5432).databaseName("dw").build();
        SqlSourceRouter.Route route = new SqlSourceRouter.Route(null, List.of("orders"), null);
        when(browse.writeRoute(any(), anyString(), anyString(), any())).thenReturn(new SemanticSqlGateway.Rewritten(
                DELETE, null, List.of(), List.of(), Map.of(), Map.of(), Set.of(), null, route,
                new StatementTargetResolver.Target(other, null, "postgres", null, false)));

        when(dbSources.labelsByConnectionId()).thenReturn(DbSourceService.labelsOf(List.of(SOURCE, other)));

        writes.declined("user2", SOURCE, DELETE, null);

        verify(audit).recordAs(eq("user2"), eq(AuditLogService.ACTION_WRITE),
                eq(DbSourceService.labelsOf(List.of(SOURCE, other)).get(2L)), eq(true), any(), anyString());
    }

    @Test
    void aWriteLineTellsTwoDbSourcesOfOneCoordinateApartByTheCatalogLabel() {
        DbSource sibling = DbSource.builder().id(3L).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .host("db").port(5432).databaseName("shop").schemaName("sales").build();
        DbSource first = DbSource.builder().id(1L).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .host("db").port(5432).databaseName("shop").schemaName("hr").build();
        when(dbSources.labelsByConnectionId()).thenReturn(DbSourceService.labelsOf(List.of(first, sibling)));
        when(settings.opens(1L)).thenReturn(false);

        writes.respond(write(DELETE), AgentWriteService.Mode.ASK, "user1");

        verify(audit).recordAs(eq("user1"), eq(AuditLogService.ACTION_WRITE),
                eq("postgresql://db:5432/shop?schema=hr"), eq(false), any(), anyString());
    }

    @Test
    void writeLinesReadAsTheWriteKind() {
        assertThat(AuditActionKind.of(AuditLogService.ACTION_WRITE, null)).isEqualTo(AuditActionKind.WRITE);
        assertThat(AuditActionKind.WRITE.isChange()).isTrue();
    }
}
