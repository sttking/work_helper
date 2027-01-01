package com.daquv.quvi.service.dbbrowse;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.BeanProviders;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.document.DocumentFunctionRunner;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.federation.FederationSubstrate;
import com.daquv.quvi.service.federation.LoadLineageRegistry;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlRequest;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.SqlReadOnlyGuard;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 질의 agent 밖의 ExecuteSql 도 질의 agent 와 같은 실행을 한다. 보관(load)한 결과는 그 세션의 Query Scope
 * 에 살고, 보관한 이름만 짚은 문장은 고객 DB 가 아니라 그 Query Scope 에서 돌며, 보관한 이름과 아닌 이름이 섞이면 실행 없이
 * 거절된다. 보관한 이름만 짚어도 읽기 전용 판정을 지나지 못한 문장은 Query Scope 에 닿기 전에 거절된다. 보관 이름을 읽는
 * 문장은 load 를 실었거나 그 이름이 이 Query Scope 에 없으면 고객 DB 에 닿기 전에 거절된다. 보관한 이름을 읽는 문장이 substrate
 * 문법이 아니라 소스 문법으로 쓰였어도 고객 DB 에 닿기 전에 거절된다. 문서 함수 문장은 고객 DB 가 아니라 Document Index 에서 돈다. Query Scope 는 쓰이지 않은 채 정한 시간이 지나면 닫힌다.
 *
 * Rule: FED-C7, FED-C5
 */
class AgentSqlQueryScopeTest {

    private static final String USER = "u-operator";
    private static final String SCOPE = AgentSqlService.sessionScope("quvibot", "s-1");
    // 보관본이 사는 이름 — 세션 이름에 읽는 신원(Universe 는 mock 기본값 0, Request Attributes 없음)을 더한 것이다.
    private static final String KEPT = AgentSqlService.identityScope(SCOPE, USER, 0L, RequestAttributes.empty());
    private static final DbSource CONNECTION = DbSource.builder()
            .id(7L).dbType(DbType.POSTGRESQL).databaseName("db").build();
    private static final SqlReadOnlyGuard.Verdict PASSED = new SqlReadOnlyGuard.Verdict(null, true, List.of());

    private final List<String> sentToDatabase = new ArrayList<>();
    private final FederationQueryExecutor federation = mock(FederationQueryExecutor.class);
    private final FederationSubstrate substrate = mock(FederationSubstrate.class);
    private final DocumentFunctionRunner documents = mock(DocumentFunctionRunner.class);
    private final SettingService settings = mock(SettingService.class);
    private final SqlSourceRouter sourceRouter = mock(SqlSourceRouter.class);
    private final MovableClock clock = new MovableClock();
    private final AgentSqlService agentSql = new AgentSqlService(browse(), settings, BeanProviders.absent(),
            federation, substrate, sourceRouter, mock(ReverseCodeMappingApplier.class), shaping(),
            documents, BeanProviders.absent(), 30, clock);

    @Test
    void loadKeepsTheRowsInTheSessionsQueryScopeAndStillReturnsThem() {
        when(federation.deriveLoadName(eq(KEPT), any(), any())).thenReturn("t");
        when(federation.extractAndLoad(eq(KEPT), eq(USER), eq(CONNECTION), any(), any(), any(), any(), any()))
                .thenAnswer(inv -> {
                    SqlExecutor.RowBatchHandler view = inv.getArgument(7);
                    view.onHeader(List.of(new ColumnHeader("n", ColumnType.INTEGER)));
                    view.onBatch(new ArrayList<>(List.<Object[]>of(new Object[] {1}, new Object[] {2})));
                    return new FederationQueryExecutor.LoadedSlice("t",
                            List.of(new ColumnHeader("n", ColumnType.INTEGER)), 2, true, null);
                });

        AgentSqlService.Result result = agentSql.read(statement("SELECT n FROM t", true), 0, 100, false);

        assertThat(result.load().loadedTable()).isEqualTo("t");
        assertThat(result.load().rowCount()).isEqualTo(2);
        assertThat(result.rows().rows()).hasSize(2);
    }

    @Test
    void aStatementReadingOnlyStoredNamesRunsInTheQueryScopeNotTheDatabase() {
        when(substrate.loadedNames(KEPT)).thenReturn(Set.of("t"));
        when(substrate.lineage()).thenReturn(new LoadLineageRegistry());
        when(federation.analyzeAssembly(USER, "SELECT n FROM t"))
                .thenReturn(new FederationQueryExecutor.AssemblyPlan(Set.of("t"), Map.of()));
        when(federation.checkAssemblyReadOnly(USER, "SELECT n FROM t")).thenReturn(PASSED);
        when(federation.assembleStreaming(eq(KEPT), eq("SELECT n FROM t"), any())).thenAnswer(inv -> {
            SqlExecutor.RowBatchHandler sink = inv.getArgument(2);
            sink.onHeader(List.of(new ColumnHeader("n", ColumnType.INTEGER)));
            sink.onBatch(new ArrayList<>(List.<Object[]>of(new Object[] {1})));
            return 1L;
        });

        AgentSqlService.Result result = agentSql.read(statement("SELECT n FROM t", false), 0, 100, false);

        assertThat(result.rows().rows()).hasSize(1);
        assertThat(sentToDatabase).isEmpty();
    }

    @Test
    void storedAndUnstoredNamesInOneStatementAreRefusedWithoutRunning() {
        when(substrate.loadedNames(KEPT)).thenReturn(Set.of("t"));
        when(federation.analyzeAssembly(USER, "SELECT * FROM t JOIN u ON t.n = u.n"))
                .thenReturn(new FederationQueryExecutor.AssemblyPlan(Set.of("t", "u"), Map.of()));

        assertThatThrownBy(() -> agentSql.read(statement("SELECT * FROM t JOIN u ON t.n = u.n", false), 0, 100,
                false)).isInstanceOfSatisfying(AgentSqlService.Refusal.class,
                        r -> assertThat(r.code()).isEqualTo(AgentSqlService.CROSS_SOURCE));
        assertThat(sentToDatabase).isEmpty();
        verify(federation, never()).assembleStreaming(anyString(), anyString(), any());
    }

    @Test
    void aWriteOverStoredNamesIsRefusedBeforeReachingTheQueryScope() {
        String sql = "DROP TABLE t";
        when(substrate.loadedNames(KEPT)).thenReturn(Set.of("t"));
        when(federation.analyzeAssembly(USER, sql))
                .thenReturn(new FederationQueryExecutor.AssemblyPlan(Set.of("t"), Map.of()));
        when(federation.checkAssemblyReadOnly(USER, sql))
                .thenReturn(new SqlReadOnlyGuard.Verdict("SELECT 문만 실행할 수 있습니다", true, List.of()));

        assertThatThrownBy(() -> agentSql.read(statement(sql, false), 0, 100, false))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("SELECT 문만 실행할 수 있습니다");
        assertThat(sentToDatabase).isEmpty();
        verify(federation, never()).assembleStreaming(anyString(), anyString(), any());
    }

    @Test
    void aStatementOverStoredNamesWithLoadIsRefusedBeforeReachingTheDatabase() {
        when(substrate.loadedNames(KEPT)).thenReturn(Set.of("federation_ledger"));

        assertThatThrownBy(() -> agentSql.read(statement("SELECT n FROM federation_ledger", true), 0, 100, false))
                .isInstanceOfSatisfying(AgentSqlService.Refusal.class, r -> {
                    assertThat(r.code()).isEqualTo(AgentSqlService.STORED_NAME_WITH_LOAD);
                    assertThat(r.getMessage()).contains("cannot be stored again");
                });
        assertThat(sentToDatabase).isEmpty();
        verify(federation, never()).extractAndLoad(any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void aStoredNameNotInThisQueryScopeIsRefusedBeforeReachingTheDatabase() {
        // 세션이 idle 로 닫힌 뒤 다시 보관한 다른 결과만 남은 자리다.
        when(substrate.loadedNames(KEPT)).thenReturn(Set.of("federation_orders"));

        assertThatThrownBy(() -> agentSql.read(statement("SELECT n FROM federation_ledger", false), 0, 100, false))
                .isInstanceOfSatisfying(AgentSqlService.Refusal.class, r -> {
                    assertThat(r.code()).isEqualTo(AgentSqlService.STORED_NAME_MISSING);
                    assertThat(r.getMessage()).contains("federation_ledger", "load=true", "federation_orders");
                });
        assertThat(sentToDatabase).isEmpty();
        verify(federation, never()).assembleStreaming(anyString(), anyString(), any());
    }

    @Test
    void aStoredNameIsRefusedWhenTheQueryScopeHoldsNothing() {
        assertThatThrownBy(() -> agentSql.read(statement("SELECT n FROM federation_ledger", false), 0, 100, false))
                .isInstanceOfSatisfying(AgentSqlService.Refusal.class,
                        r -> assertThat(r.code()).isEqualTo(AgentSqlService.STORED_NAME_MISSING));
        assertThat(sentToDatabase).isEmpty();
    }

    @Test
    void aStatementOverStoredNamesInTheSourcesGrammarIsRefusedWithTheSubstratesGrammarError() {
        String sql = "SELECT TOP 10 * FROM federation_ledger";
        when(substrate.loadedNames(KEPT)).thenReturn(Set.of("federation_ledger"));
        when(federation.analyzeAssembly(USER, sql))
                .thenReturn(new FederationQueryExecutor.AssemblyPlan(Set.of(), Map.of()));

        assertThatThrownBy(() -> agentSql.read(onSqlServer(sql), 0, 100, false))
                .isInstanceOfSatisfying(AgentSqlService.Refusal.class, r -> {
                    assertThat(r.code()).isEqualTo(AgentSqlService.ASSEMBLY_FAILED);
                    assertThat(r.getMessage()).contains("DuckDB", "실행하지 않았습니다: ");
                });
        assertThat(sentToDatabase).isEmpty();
        verify(federation, never()).assembleStreaming(anyString(), anyString(), any());
    }

    @Test
    void aStoredNameTheSubstrateGrammarMisreadsAwayIsStillRefused() {
        // substrate 문법으로는 오류 없이 읽히되 표가 사라지는 문장이다.
        String sql = "SELECT TOP (10) * FROM federation_ledger";
        when(substrate.loadedNames(KEPT)).thenReturn(Set.of("federation_ledger"));
        when(federation.analyzeAssembly(USER, sql))
                .thenReturn(new FederationQueryExecutor.AssemblyPlan(Set.of(), Map.of()));

        assertThatThrownBy(() -> agentSql.read(onSqlServer(sql), 0, 100, false))
                .isInstanceOfSatisfying(AgentSqlService.Refusal.class,
                        r -> assertThat(r.code()).isEqualTo(AgentSqlService.ASSEMBLY_FAILED));
        assertThat(sentToDatabase).isEmpty();
    }

    @Test
    void storedAndUnstoredNamesInTheSourcesGrammarAreRefusedAsMixed() {
        String sql = "SELECT TOP 10 * FROM federation_ledger f JOIN orders o ON f.n = o.n";
        when(substrate.loadedNames(KEPT)).thenReturn(Set.of("federation_ledger"));
        when(federation.analyzeAssembly(USER, sql))
                .thenReturn(new FederationQueryExecutor.AssemblyPlan(Set.of(), Map.of()));

        assertThatThrownBy(() -> agentSql.read(onSqlServer(sql), 0, 100, false))
                .isInstanceOfSatisfying(AgentSqlService.Refusal.class, r -> {
                    assertThat(r.code()).isEqualTo(AgentSqlService.CROSS_SOURCE);
                    assertThat(r.getMessage()).contains("orders");
                });
        assertThat(sentToDatabase).isEmpty();
    }

    @Test
    void aStatementInTheSourcesGrammarOverSourceTablesStillRunsOnTheDatabase() {
        String sql = "SELECT TOP 10 * FROM orders";
        when(substrate.loadedNames(KEPT)).thenReturn(Set.of("federation_ledger"));
        when(federation.analyzeAssembly(USER, sql))
                .thenReturn(new FederationQueryExecutor.AssemblyPlan(Set.of(), Map.of()));

        agentSql.read(onSqlServer(sql), 0, 100, false);

        assertThat(sentToDatabase).hasSize(1);
    }

    @Test
    void aSemanticTableShapedLikeAStoredNameStillRunsOnTheDatabase() {
        when(sourceRouter.reservedNames(any())).thenReturn(Set.of("federation_ledger"));

        agentSql.read(statement("SELECT n FROM federation_ledger", false), 0, 100, false);

        assertThat(sentToDatabase).hasSize(1);
    }

    @Test
    void documentFunctionsRunOnTheDocumentIndexNotTheDatabase() {
        String sql = "SELECT name FROM DOCUMENT_SEARCH('규정')";
        when(settings.universeIdOf(USER)).thenReturn(3L);
        when(documents.run(eq(3L), any(), eq(sql), anyInt())).thenReturn(new SqlResult(
                List.of(new ColumnHeader("name", ColumnType.VARCHAR)), List.<Object[]>of(new Object[] {"여신 규정"})));

        AgentSqlService.Result result = agentSql.read(statement(sql, false), 0, 100, false);

        assertThat(result.rows().rows()).hasSize(1);
        assertThat(sentToDatabase).isEmpty();
    }

    @Test
    void aQueryScopeLeftUnusedIsClosedAndOneInUseIsNot() {
        when(substrate.loadedNames(KEPT)).thenReturn(Set.of("t"));
        when(federation.analyzeAssembly(any(), any())).thenReturn(new FederationQueryExecutor.AssemblyPlan(Set.of(),
                Map.of()));
        agentSql.read(statement("SELECT 1", false), 0, 100, false);

        clock.advance(Duration.ofMinutes(29));
        agentSql.closeIdleScopes();
        verify(substrate, never()).close(KEPT);

        clock.advance(Duration.ofMinutes(2));
        agentSql.closeIdleScopes();
        verify(substrate).close(KEPT);
    }

    private static AgentSqlService.Statement statement(String sql, boolean load) {
        return AgentSqlService.Statement.of(CONNECTION, USER, null, sql).inScope(SCOPE, load, 8000);
    }

    private static AgentSqlService.Statement onSqlServer(String sql) {
        DbSource sqlServer = DbSource.builder().id(8L).dbType(DbType.MSSQL).databaseName("db").build();
        return AgentSqlService.Statement.of(sqlServer, USER, null, sql).inScope(SCOPE, false, 8000);
    }

    private static AccessShapingService shaping() {
        AccessShapingService shaping = mock(AccessShapingService.class);
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.empty());
        return shaping;
    }

    private DbBrowseService browse() {
        SemanticSqlGateway semantic = mock(SemanticSqlGateway.class);
        when(semantic.rewrite(any())).thenAnswer(inv -> ExecutableSqlFixtures.rewritten(
                ((SemanticSqlRequest) inv.getArgument(0)).sql(), "t"));
        when(semantic.toExecutable(any(), any())).thenAnswer(inv -> ExecutableSqlFixtures.executable(
                ((SemanticSqlGateway.Rewritten) inv.getArgument(0)).sql()));
        when(semantic.resolveVersionId(any())).thenReturn(1L);

        SqlExecutor executor = mock(SqlExecutor.class);
        when(executor.streamBounded(any(), any(), any(), anyString(), anyString(), any(), any())).thenAnswer(inv -> {
            sentToDatabase.add(inv.getArgument(0).toString());
            SqlExecutor.RowBatchHandler sink = inv.getArgument(5);
            sink.onHeader(List.of(new ColumnHeader("n", ColumnType.INTEGER)));
            return false;
        });

        return new DbBrowseService(mock(DbSourceService.class), mock(UniverseSourceViewService.class),
                mock(SettingService.class), mock(InformationSchemaService.class), executor,
                semantic, mock(PhysicalSqlGateway.class), mock(TableRemarkService.class), shaping(),
                mock(ReverseCodeMappingApplier.class));
    }

    private static final class MovableClock extends Clock {

        private Instant now = Instant.parse("2026-11-12T00:00:00Z");

        void advance(Duration by) {
            now = now.plus(by);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
