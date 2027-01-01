package com.daquv.quvi.service.sql;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.fixture.BeanProviders;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.federation.LoadLineageRegistry;
import com.daquv.quvi.service.federation.FederationSubstrate;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.service.sql.analyze.AnalysisFixtures;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessShapingFixtures;
import com.daquv.quvi.service.universe.UniverseService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident (2026-09-11) — 같은 저장 문장이 <b>어느 화면에서 재실행하느냐에 따라 다른
 * 문장이 되어</b> 고객 DB 로 나갔다. 검수 화면은 권한만 걸고 이름·값을 안 풀었고, 보고서 갱신도
 * 마찬가지였다 — 그래서 테스트 러너에서 통과하는 정답이 검수 화면에서는 다른 결과를 냈다.
 * 빠뜨린 쪽은 에러가 아니라 <b>다른 결과</b>를 내서 아무도 몰랐다.
 *
 * <p>잠그는 주장: <b>보고서 갱신은 저장해 둔 문장을 원문 그대로가 아니라 후처리를 거친 문장으로 내보낸다.</b>
 * 그때의 검수 화면은 없어졌고 남은 재실행 표면이 이것이다.
 *
 * <p>협력자는 흉내내되 관문은 진짜를 쓴다. 관문까지 흉내내면 이 회귀가 안 잡힌다.
 *
 * Rule: AS-I11, SX-A1, SX-I5
 */
class StoredSqlIsPostProcessedOnEveryReexecutionTest {

    private static final String USER = "u-1";
    private static final Long CONNECTION_ID = 7L;
    private static final Long UNIVERSE_ID = 41L;
    private static final Long VERSION_ID = 9L;

    /** 저장물은 후처리 전 본문이다 — Semantic Layer 어휘로 쓰여 있다. */
    private static final String STORED = "SELECT amt FROM Orders";
    private static final String NAMES_RESOLVED = "SELECT amt FROM sales.t_order";
    private static final String SHAPED = NAMES_RESOLVED + " WHERE dept = 'D1'";

    private DbSource connection;
    private SqlExecutor sqlExecutor;
    private SemanticSqlGateway gateway;

    @BeforeEach
    void setUp() {
        connection = mock(DbSource.class);
        lenient().when(connection.getId()).thenReturn(CONNECTION_ID);
        lenient().when(connection.resolveDialect()).thenReturn("postgres");

        SqlAnalysisService analysis = mock(SqlAnalysisService.class);
        lenient().when(analysis.analyze(any(), anyBoolean())).thenReturn(
                AnalysisFixtures.analyzed().rewrittenSql(NAMES_RESOLVED).comparisonSites().build());
        lenient().when(analysis.compile(any()))
                .thenReturn(AnalysisFixtures.compiled(1, true, "SELECT"));

        AccessShaper shaper = mock(AccessShaper.class);
        lenient().when(shaper.applyAccessRules(any(), any(), any()))
                .thenReturn(AccessShaper.ShapeResult.shaped(SHAPED, List.of(), List.of()));

        SqlServiceFactory factory = mock(SqlServiceFactory.class);
        lenient().when(factory.createSqlAnalysis(eq("postgres"), any())).thenReturn(analysis);
        lenient().when(factory.createAccessShaper(eq("postgres"), any(SemanticLayerLoader.class)))
                .thenReturn(shaper);

        LayerVersion main = mock(LayerVersion.class);
        lenient().when(main.getVersionId()).thenReturn(VERSION_ID);
        SlVersionService versions = mock(SlVersionService.class);
        lenient().when(versions.findMainVersionForUniverse(UNIVERSE_ID))
                .thenReturn(Optional.of(main));

        ExecutionUniverseResolver universes = mock(ExecutionUniverseResolver.class);
        lenient().when(universes.resolve(CONNECTION_ID, USER)).thenReturn(UNIVERSE_ID);

        gateway = new SemanticSqlGateway(factory, versions, mock(SemanticService.class), universes,
                mock(SqlSourceRouter.class),
                new StatementTargetResolver(mock(UniverseService.class), null, null),
                AccessShapingFixtures.sameSource(factory, versions, mock(SemanticService.class), universes), null);

        sqlExecutor = mock(SqlExecutor.class);
        lenient().when(sqlExecutor.execute(any(), any(), any(), any(), any())).thenReturn(emptyResult());
    }

    @Test
    @DisplayName("보고서 갱신이 저장 문장을 후처리해 내보낸다 — 원문이 아니다")
    void reportRefreshSendsThePostProcessedStatement() {
        ExecutableSql fromReport = reportSurfaceExecutes();

        assertThat(fromReport.sql()).isEqualTo(SHAPED)
                .isNotEqualTo(STORED)
                .contains("sales.t_order");
    }

    /** 보고서가 물고 있는 정의의 재실행. */
    private ExecutableSql reportSurfaceExecutes() {
        FederationQueryExecutor reports = new FederationQueryExecutor(
                sqlExecutor, mock(FederationSubstrate.class), mock(SqlServiceFactory.class),
                mock(SemanticService.class), gateway,
                mock(ReverseCodeMappingApplier.class),
                new LoadLineageRegistry(), BeanProviders.absent(), BeanProviders.absent());

        reports.executeShapedStreaming(STORED, connection, "wf-1", USER, 100, mock(SqlExecutor.RowBatchHandler.class));

        return capturedStatement();
    }

    /** 마지막으로 실행에 넘어간 문장 — 보고서 갱신은 흘려 읽는다. */
    private ExecutableSql capturedStatement() {
        ArgumentCaptor<ExecutableSql> captor = ArgumentCaptor.forClass(ExecutableSql.class);
        verify(sqlExecutor, atLeastOnce())
                .executeStreaming(captor.capture(), any(), any(), any(), anyInt(), any(), any());
        return captor.getValue();
    }

    private static SqlResult emptyResult() {
        return new SqlResult(List.of(new ColumnHeader("amt", ColumnType.DECIMAL)), List.of());
    }
}
