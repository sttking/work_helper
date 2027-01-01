package com.daquv.quvi.service.dbbrowse;

import com.daquv.quvi.dto.dbbrowse.SqlQueryResultDto;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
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
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlRequest;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.service.sql.access.AccessNotices;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Access Rule 이 좁힌 행을 보관한 뒤 그 보관한 이름만 읽는 문장의 결과도 Access Rule 결과라는 고지와 규칙
 * 이름표를 싣는다. 분석 함수가 그 행으로 계산한 표를 읽어도 같다. 읽지 않은 보관본의 규칙은 싣지 않는다.
 *
 * Rule: AS-I9
 */
class AgentSqlKeptResultAccessNoticeTest {

    private static final String USER = "u-operator";
    private static final DbSource CONNECTION = DbSource.builder()
            .id(7L).dbType(DbType.POSTGRESQL).databaseName("db").build();
    private static final Set<String> DISTORTION = Set.of("aggregate");
    private static final AccessShaper.AppliedRule RULE =
            new AccessShaper.AppliedRule("orders", "where", "dept = 'A'", "Orders", "내 부서 주문만");

    private final LoadLineageRegistry lineage = new LoadLineageRegistry();
    private final FederationSubstrate substrate = new FederationSubstrate(lineage);
    private final AgentSqlService agentSql = new AgentSqlService(browse(), mock(SettingService.class),
            BeanProviders.absent(), federation(), substrate, mock(SqlSourceRouter.class),
            mock(ReverseCodeMappingApplier.class), shaping(), mock(DocumentFunctionRunner.class),
            BeanProviders.absent(), 30, Clock.systemUTC());

    @AfterEach
    void shutdown() {
        substrate.shutdown();
    }

    @Test
    void aStatementOverKeptShapedRowsCarriesTheNoticeAndRuleTags() {
        String orders = keep("SELECT x, y FROM orders");
        String regions = keep("SELECT x, y FROM regions");

        assertShaped(read("SELECT SUM(o.y) AS total FROM " + orders + " o JOIN " + regions + " r ON o.x = r.x"));
    }

    @Test
    void aFitOverKeptShapedRowsCarriesTheNoticeAndRuleTags() {
        String orders = keep("SELECT x, y FROM orders");

        assertShaped(read("SELECT term, estimate FROM LINEAR_FIT(" + orders + ", y := 'y', x := ['x'])"));
        assertShaped(read("WITH prep AS (SELECT x, y FROM " + orders + ") SELECT term, estimate "
                + "FROM LINEAR_FIT((SELECT * FROM prep), y := 'y', x := ['x'])"));
    }

    @Test
    void aStatementOverOtherKeptRowsCarriesNeither() {
        keep("SELECT x, y FROM orders");
        String regions = keep("SELECT x, y FROM regions");

        SqlQueryResultDto rows = read("SELECT SUM(y) AS total FROM " + regions);

        assertThat(rows.accessApplied()).isFalse();
        assertThat(rows.accessNotices()).isEmpty();
        assertThat(rows.accessRules()).isNull();
    }

    private static void assertShaped(SqlQueryResultDto rows) {
        assertThat(rows.rows()).isNotEmpty();
        assertThat(rows.accessApplied()).isTrue();
        assertThat(rows.accessNotices()).isEqualTo(AccessNotices.build(true, DISTORTION));
        assertThat(rows.accessRules()).singleElement()
                .satisfies(r -> assertThat(r).containsEntry("table", "Orders")
                        .containsEntry("description", "내 부서 주문만").doesNotContainKey("expression"));
    }

    private String keep(String sql) {
        return agentSql.read(statement(sql, true), 0, 100, false).load().loadedTable();
    }

    private SqlQueryResultDto read(String sql) {
        return agentSql.read(statement(sql, false), 0, 100, false).rows();
    }

    private static AgentSqlService.Statement statement(String sql, boolean load) {
        return AgentSqlService.Statement.of(CONNECTION, USER, null, sql)
                .inScope(AgentSqlService.sessionScope("mcp", "s-1"), load, 8000);
    }

    // 추출만 고객 DB 대신 정해 둔 행을 보관한다 — 조립 판정과 실행은 실제 substrate 의 것이다.
    private FederationQueryExecutor federation() {
        SemanticService semantic = mock(SemanticService.class);
        when(semantic.findActiveMainSemanticLayerJson(anyString())).thenReturn("{}");
        FederationQueryExecutor federation = spy(new FederationQueryExecutor(null, substrate, new SqlServiceFactory(),
                semantic, null, null, lineage, BeanProviders.absent(), BeanProviders.absent()));
        doAnswer(inv -> {
            String load = ((FederationQueryExecutor.Extraction) inv.getArgument(3)).loadName();
            List<ColumnHeader> header = List.of(new ColumnHeader("x", ColumnType.INTEGER),
                    new ColumnHeader("y", ColumnType.INTEGER));
            List<Object[]> rows = List.of(new Object[] {1, 2}, new Object[] {2, 5}, new Object[] {3, 5},
                    new Object[] {4, 9});
            substrate.materialize(inv.getArgument(0), load, new SqlResult(header, rows));
            SqlExecutor.RowBatchHandler view = inv.getArgument(7);
            view.onHeader(header);
            view.onBatch(new ArrayList<>(rows));
            return new FederationQueryExecutor.LoadedSlice(load, header, rows.size(), true, null);
        }).when(federation).extractAndLoad(any(), any(), any(), any(), any(), any(), any(), any());
        return federation;
    }

    private static AccessShapingService shaping() {
        AccessShapingService shaping = mock(AccessShapingService.class);
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.empty());
        return shaping;
    }

    private static DbBrowseService browse() {
        SemanticSqlGateway semantic = mock(SemanticSqlGateway.class);
        when(semantic.rewrite(any())).thenAnswer(inv -> {
            String sql = ((SemanticSqlRequest) inv.getArgument(0)).sql();
            return ExecutableSqlFixtures.rewritten(sql, sql.substring(sql.lastIndexOf(' ') + 1));
        });
        when(semantic.toExecutable(any(), any())).thenAnswer(inv -> {
            String sql = ((SemanticSqlGateway.Rewritten) inv.getArgument(0)).sql();
            return !sql.endsWith("orders") ? ExecutableSqlFixtures.executable(sql) : new SemanticSqlGateway.Executable(
                    ExecutableSqlFixtures.of("SELECT x, y FROM (SELECT * FROM orders WHERE dept = 'A') orders"), null,
                    false, null, List.of(), false, true, List.of(), List.of(RULE), List.of(), DISTORTION, sql,
                    List.of());
        });
        when(semantic.resolveVersionId(any())).thenReturn(1L);
        return new DbBrowseService(mock(DbSourceService.class), mock(UniverseSourceViewService.class),
                mock(SettingService.class), mock(InformationSchemaService.class), mock(SqlExecutor.class),
                semantic, mock(PhysicalSqlGateway.class), mock(TableRemarkService.class), shaping(),
                mock(ReverseCodeMappingApplier.class));
    }
}
