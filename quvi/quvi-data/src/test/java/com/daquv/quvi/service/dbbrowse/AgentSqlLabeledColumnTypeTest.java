package com.daquv.quvi.service.dbbrowse;

import com.daquv.quvi.dto.dbbrowse.TablePreviewDto;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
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
import com.daquv.quvi.service.sl.codemapping.CodeMappingLoader;
import com.daquv.quvi.service.sl.codemapping.CodeMappingService;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sl.retrieval.JoinAdjacencyIndexLoader;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlRequest;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.SqlReadOnlyGuard;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 보관한 결과를 합친 읽기와 고객 DB 에서 읽어 보관하며 앞 page 를 낸 읽기도, 역매핑이 이름으로 덮은
 * 컬럼의 헤더 타입을 {@code VARCHAR} 로 바꾼다. 이름이 찬 컬럼이 숫자로 선언되면 타입을 읽는 소비자(차트)가 그 컬럼을
 * 지표로 읽는다. 덮이지 않은 컬럼은 원래 타입 그대로다.
 *
 * Rule: CM-I10
 */
class AgentSqlLabeledColumnTypeTest {

    private static final String USER = "u-operator";
    private static final Long VERSION = 7L;
    private static final String SCOPE = AgentSqlService.sessionScope("quvibot", "s-1");
    // 보관본이 사는 이름 — 세션 이름에 읽는 신원(Universe 는 mock 기본값 0, Request Attributes 없음)을 더한 것이다.
    private static final String KEPT = AgentSqlService.identityScope(SCOPE, USER, 0L, RequestAttributes.empty());
    private static final String SQL = "SELECT branch_cd, amount FROM t";
    private static final DbSource CONNECTION = DbSource.builder()
            .id(7L).dbType(DbType.POSTGRESQL).databaseName("db").build();
    private static final List<ColumnHeader> HEADER = List.of(new ColumnHeader("branch_cd", ColumnType.INTEGER),
            new ColumnHeader("amount", ColumnType.INTEGER));

    private final FederationQueryExecutor federation = mock(FederationQueryExecutor.class);
    private final FederationSubstrate substrate = mock(FederationSubstrate.class);
    private final ReverseCodeMappingApplier reverse = reverse();
    private final AgentSqlService agentSql = new AgentSqlService(browse(), mock(SettingService.class),
            BeanProviders.absent(), federation, substrate, mock(SqlSourceRouter.class), reverse, shaping(),
            mock(DocumentFunctionRunner.class), BeanProviders.absent(), 30, Clock.systemUTC());

    @Test
    void anAssemblyOverStoredResultsRetypesTheLabeledColumn() {
        when(substrate.loadedNames(KEPT)).thenReturn(Set.of("t"));
        when(substrate.lineage()).thenReturn(new LoadLineageRegistry());
        when(federation.analyzeAssembly(USER, SQL))
                .thenReturn(new FederationQueryExecutor.AssemblyPlan(Set.of("t"), Map.of()));
        when(federation.checkAssemblyReadOnly(USER, SQL))
                .thenReturn(new SqlReadOnlyGuard.Verdict(null, true, List.of()));
        when(federation.assembleStreaming(eq(KEPT), eq(SQL), any())).thenAnswer(inv -> {
            SqlExecutor.RowBatchHandler sink = inv.getArgument(2);
            sink.onHeader(HEADER);
            sink.onBatch(rows());
            return 1L;
        });

        List<TablePreviewDto.PreviewColumn> columns = agentSql.read(statement(false), 0, 100, false).rows().columns();

        assertLabeledColumnIsText(columns);
    }

    @Test
    void theFirstPageOfALoadRetypesTheLabeledColumn() {
        when(federation.deriveLoadName(eq(KEPT), any(), any())).thenReturn("t");
        when(federation.extractAndLoad(eq(KEPT), eq(USER), eq(CONNECTION), any(), any(), any(), any(), any()))
                .thenAnswer(inv -> {
                    SqlExecutor.RowBatchHandler view = inv.getArgument(7);
                    view.onHeader(HEADER);
                    view.onBatch(rows());
                    return new FederationQueryExecutor.LoadedSlice("t", HEADER, 1, true, null);
                });

        AgentSqlService.Result result = agentSql.read(statement(true), 0, 100, false);

        assertLabeledColumnIsText(result.rows().columns());
        assertThat(result.rows().rows().get(0)[0]).isEqualTo("서울지점");
    }

    private static void assertLabeledColumnIsText(List<TablePreviewDto.PreviewColumn> columns) {
        assertThat(columns.get(0).dataType()).isEqualTo("VARCHAR");
        assertThat(columns.get(0).numeric()).isFalse();
        assertThat(columns.get(1).dataType()).isEqualTo("INTEGER");
    }

    private static List<Object[]> rows() {
        return new ArrayList<>(List.<Object[]>of(new Object[] {"10", 100}));
    }

    private static AgentSqlService.Statement statement(boolean load) {
        return AgentSqlService.Statement.of(CONNECTION, USER, VERSION, SQL).inScope(SCOPE, load, 8000);
    }

    private static ReverseCodeMappingApplier reverse() {
        CodeMappingService codeMappings = mock(CodeMappingService.class);
        when(codeMappings.loadReversedCodeMappingsByVersion(anyLong()))
                .thenReturn(Map.of("branch_cd", Map.of("10", "서울지점")));
        return new ReverseCodeMappingApplier(new CodeMappingLoader(codeMappings), mock(JoinAdjacencyIndexLoader.class));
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
        when(semantic.resolveVersionId(any())).thenReturn(VERSION);
        return new DbBrowseService(mock(DbSourceService.class), mock(UniverseSourceViewService.class),
                mock(SettingService.class), mock(InformationSchemaService.class), mock(SqlExecutor.class),
                semantic, mock(PhysicalSqlGateway.class), mock(TableRemarkService.class), shaping(), reverse);
    }
}
