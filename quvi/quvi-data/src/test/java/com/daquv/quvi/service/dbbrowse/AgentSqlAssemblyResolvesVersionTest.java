package com.daquv.quvi.service.dbbrowse;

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
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.SqlReadOnlyGuard;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — versionId 없이 온 문장은 연결의 Universe main 으로 풀린 versionId 로 Code Mapping 을 찾는다. 보관한 결과를
 * 합친 읽기도 같다: 보관본은 코드로 남아 있으므로, 풀지 않은 null 로 찾으면 조립 결과가 이름 없이 코드로 나간다.
 *
 * Rule: CM-C1
 */
class AgentSqlAssemblyResolvesVersionTest {

    private static final String USER = "u-operator";
    private static final Long MAIN_VERSION = 7L;
    private static final String SCOPE = AgentSqlService.sessionScope("quvibot", "s-1");
    // 보관본은 보관한 신원 아래 이름에 산다 — 이 테스트의 SettingService 는 Universe 0, Request Attributes 는 비어 있다.
    private static final String KEPT = AgentSqlService.identityScope(SCOPE, USER, 0L, RequestAttributes.empty());
    private static final String SQL = "SELECT branch_cd, amount FROM t";
    private static final DbSource CONNECTION = DbSource.builder()
            .id(7L).dbType(DbType.POSTGRESQL).databaseName("db").build();

    private final FederationQueryExecutor federation = mock(FederationQueryExecutor.class);
    private final FederationSubstrate substrate = mock(FederationSubstrate.class);
    private final ReverseCodeMappingApplier reverse = reverse();
    private final AgentSqlService agentSql = new AgentSqlService(browse(), mock(SettingService.class),
            BeanProviders.absent(), federation, substrate, mock(SqlSourceRouter.class), reverse,
            mock(AccessShapingService.class), mock(DocumentFunctionRunner.class), BeanProviders.absent(), 30,
            Clock.systemUTC());

    @Test
    void anAssemblyWithoutAVersionLabelsByTheMainVersion() {
        when(substrate.loadedNames(KEPT)).thenReturn(Set.of("t"));
        when(substrate.lineage()).thenReturn(new LoadLineageRegistry());
        when(federation.analyzeAssembly(USER, SQL))
                .thenReturn(new FederationQueryExecutor.AssemblyPlan(Set.of("t"), Map.of()));
        when(federation.checkAssemblyReadOnly(USER, SQL))
                .thenReturn(new SqlReadOnlyGuard.Verdict(null, true, List.of()));
        when(federation.assembleStreaming(eq(KEPT), eq(SQL), any())).thenAnswer(inv -> {
            SqlExecutor.RowBatchHandler sink = inv.getArgument(2);
            sink.onHeader(List.of(new ColumnHeader("branch_cd", ColumnType.VARCHAR),
                    new ColumnHeader("amount", ColumnType.INTEGER)));
            sink.onBatch(new ArrayList<>(List.<Object[]>of(new Object[] {"10", 100})));
            return 1L;
        });
        AgentSqlService.Statement noVersion = AgentSqlService.Statement.of(CONNECTION, USER, null, SQL)
                .inScope(SCOPE, false, 8000);

        AgentSqlService.Result result = agentSql.read(noVersion, 0, 100, false);

        assertThat(result.rows().rows().get(0)[0]).isEqualTo("서울지점");
    }

    private static ReverseCodeMappingApplier reverse() {
        CodeMappingService codeMappings = mock(CodeMappingService.class);
        when(codeMappings.loadReversedCodeMappingsByVersion(MAIN_VERSION))
                .thenReturn(Map.of("branch_cd", Map.of("10", "서울지점")));
        return new ReverseCodeMappingApplier(new CodeMappingLoader(codeMappings), mock(JoinAdjacencyIndexLoader.class));
    }

    private DbBrowseService browse() {
        SemanticSqlGateway semantic = mock(SemanticSqlGateway.class);
        when(semantic.resolveVersionId(argThat(req -> req != null && req.versionId() == null
                && req.connection() == CONNECTION))).thenReturn(MAIN_VERSION);
        return new DbBrowseService(mock(DbSourceService.class), mock(UniverseSourceViewService.class),
                mock(SettingService.class), mock(InformationSchemaService.class), mock(SqlExecutor.class),
                semantic, mock(PhysicalSqlGateway.class), mock(TableRemarkService.class),
                mock(AccessShapingService.class), reverse);
    }
}
