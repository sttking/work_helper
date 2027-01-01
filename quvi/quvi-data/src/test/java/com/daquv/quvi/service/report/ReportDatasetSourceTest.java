package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.manifest.ActiveMainManifestCache;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService.EndpointSql;
import com.daquv.quvi.service.mcp.server.McpDataEndpointService;
import com.daquv.quvi.service.mcp.server.McpDataEndpointStore.Endpoint;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService.ItemIndexEntry;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.SqlTableResolver;
import com.daquv.quvi.service.federation.federationsql.FederationSqlRunner;
import com.daquv.quvi.service.federation.federationsql.StatementSourcePlanner;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sl.EvalCaseSqlAnalyzer;
import com.daquv.quvi.service.sql.analyze.AnalysisFixtures;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 소스를 여럿 든 Universe 에서 보고서 데이터셋의 Saved SQL 은 기본 소스가 아니라 그 SQL 이
 * 대화에서 돈 소스, 없으면 SQL 의 테이블로 유도한 소스를 기록한다. 둘 다 정해지지 않으면 좌표를 비워 둔다 — 기본 소스를
 * 박으면 다시 돌릴 때 거절되지 않고 첫 소스에서 성공한다. 소스가 하나인 Universe 는 그 소스를 기록한다.
 *
 * <p>Purpose: incident — 2026-10-30 보고서: DB 소스 A·B 의 데이터셋을 한 보고서에 넣자 B 의
 * 데이터셋이 기본 소스(A) 계정으로 돌아 저장·갱신 모두 성공한 채 빈 표가 됐다.
 *
 * <p>Saved SQL 이 아직 없는 데이터셋(미리보기·초안)도 저장하면 박힐 그 좌표에서 돈다 — Data Endpoint 에서 온 것은 그 endpoint
 * Saved SQL 의 좌표다. 박힐 좌표가 비면 기본 소스에서 돌지 않고 거절된다 — 저장한 뒤의 실행도 거절된다. 초안의 행은 저장할 때 다시 돌지 않고 그대로 옮겨 가므로, 둘이 갈리면 맞는 좌표의 보고서가 빈 표로 저장된다. 이 수정 전에 기본 좌표로 박힌 Saved SQL 은
 * 근거가 서면 한 번 그 SQL 의 소스로 옮긴다.
 *
 * Rule: UNI-C6, CR-I21
 */
class ReportDatasetSourceTest {

    private static final String USER = "alice";
    private static final long UNIVERSE = 10L;
    private static final long OTHER_UNIVERSE = 20L;
    private static final long VERSION = 100L;
    private static final long RA = 1L;
    private static final long DM = 2L;
    private static final long FOREIGN = 9L;
    private static final long RA_CONNECTION = 51L;
    private static final long DM_CONNECTION = 52L;
    private static final long BOOKMARK = 700L;
    private static final String TURN = "wf-1";

    private final Nl2sqlResultStorageService resultStorage = mock(Nl2sqlResultStorageService.class);
    private final SqlAnalysisService analysis = mock(SqlAnalysisService.class);
    private final SqlAnalysisService oracleAnalysis = mock(SqlAnalysisService.class);
    private final SavedSqlBindingService bookmarks = mock(SavedSqlBindingService.class);
    private final UniverseService universeService = mock(UniverseService.class);
    private final DbSourceService dbConnectionService = mock(DbSourceService.class);
    private final McpDataEndpointService endpoints = mock(McpDataEndpointService.class);
    private final DbSource raConnection = mock(DbSource.class);
    private final DbSource dmConnection = mock(DbSource.class);
    private ReportDatasetSource source;

    @BeforeEach
    void setUp() {
        SettingService settingService = mock(SettingService.class);
        when(settingService.universeIdOf(USER)).thenReturn(UNIVERSE);

        when(universeService.universeIdOfBinding(RA)).thenReturn(UNIVERSE);
        when(universeService.universeIdOfBinding(DM)).thenReturn(UNIVERSE);
        when(universeService.universeIdOfBinding(FOREIGN)).thenReturn(OTHER_UNIVERSE);

        LayerVersion main = mock(LayerVersion.class);
        when(main.getVersionId()).thenReturn(VERSION);
        SlVersionService slVersionService = mock(SlVersionService.class);
        when(slVersionService.findMainVersionForUniverse(UNIVERSE)).thenReturn(Optional.of(main));

        EvalCaseSqlAnalyzer analyzer = mock(EvalCaseSqlAnalyzer.class);
        when(analyzer.createShared(eq(VERSION), eq(null), eq(USER))).thenReturn(analysis);
        when(analyzer.createShared(eq(VERSION), eq("postgres"), eq(USER))).thenReturn(analysis);
        when(analyzer.createShared(eq(VERSION), eq("oracle"), eq(USER))).thenReturn(oracleAnalysis);
        when(universeService.dbSourceIdsOf(UNIVERSE)).thenReturn(List.of(RA_CONNECTION, DM_CONNECTION));
        when(universeService.findSoleDbBindingIdForUniverse(UNIVERSE)).thenReturn(null);
        DbSource raSource = connectionOf("postgres");
        DbSource dmSource = connectionOf("oracle");

        SemanticTableRepository models = mock(SemanticTableRepository.class);
        when(models.findByVersionIdOrderByNameAsc(VERSION)).thenReturn(List.of(
                model("INVENTORY", "KRA_RA", RA),
                model("SALES_MONTHLY", "DM", DM)));

        when(dbConnectionService.defaultBindingIdForTurn(USER)).thenReturn(RA);
        when(dbConnectionService.findById(RA_CONNECTION)).thenReturn(Optional.of(raSource));
        when(dbConnectionService.findById(DM_CONNECTION)).thenReturn(Optional.of(dmSource));
        when(dbConnectionService.defaultDbSourceForTurn(USER)).thenReturn(Optional.of(raConnection));
        when(dbConnectionService.dbSourceForTurn(USER, DM)).thenReturn(Optional.of(dmConnection));

        StatementSourcePlanner planner = new StatementSourcePlanner(mock(FederationSqlRunner.class),
                new SqlSourceRouter(new SqlTableResolver(models, mock(LayerVersionRepository.class), new ActiveMainManifestCache())), analyzer, slVersionService, universeService,
                dbConnectionService);
        @SuppressWarnings("unchecked")
        ObjectProvider<McpDataEndpointService> endpointProvider = mock(ObjectProvider.class);
        when(endpointProvider.getIfAvailable()).thenReturn(endpoints);
        source = new ReportDatasetSource(resultStorage, settingService, universeService, planner,
                dbConnectionService, bookmarks, endpointProvider);
        when(resultStorage.readItemIndexEntry(anyString(), anyInt())).thenReturn(Optional.empty());
    }

    @Test
    void inlineSqlReadingAnotherSourcesTable_recordsThatSource() {
        String sql = reads("DM.SALES_MONTHLY");

        assertThat(source.forSave(sql, USER, null, null, null)).isEqualTo(DM);
    }

    @Test
    void sqlFromATurn_recordsTheSourceItRanOn() {
        ranOn(DM);
        String sql = reads("UNKNOWN_VIEW");

        assertThat(source.forSave(sql, USER, TURN, 0, false)).isEqualTo(DM);
    }

    @Test
    void editedSql_isDerivedFromItsTables_notFromTheTurn() {
        ranOn(DM);
        String sql = reads("INVENTORY");

        assertThat(source.forSave(sql, USER, TURN, 0, true)).isEqualTo(RA);
    }

    @Test
    void turnThatRanInAnotherUniverse_isNotRecorded() {
        ranOn(FOREIGN);
        String sql = reads("SALES_MONTHLY");

        assertThat(source.forSave(sql, USER, TURN, 0, false)).isEqualTo(DM);
    }

    @Test
    void sqlTouchingNoTable_leavesTheCoordinateEmpty() {
        String sql = reads("DUAL");

        assertThat(source.forSave(sql, USER, null, null, null)).isNull();
    }

    @Test
    void sqlSpanningTwoSources_leavesTheCoordinateEmpty() {
        String sql = reads("INVENTORY", "SALES_MONTHLY");

        assertThat(source.forSave(sql, USER, null, null, null)).isNull();
    }

    @Test
    void unreadableSql_leavesTheCoordinateEmpty() {
        String sql = "SELEC broken";
        when(analysis.analyze(sql, false)).thenReturn(AnalysisFixtures.unreadable("parse"));
        when(oracleAnalysis.analyze(sql, false)).thenReturn(AnalysisFixtures.unreadable("parse"));

        assertThat(source.forSave(sql, USER, null, null, null)).isNull();
    }

    @Test
    void singleSourceUniverse_recordsItsOnlySourceWhenNothingDecides() {
        when(universeService.findSoleDbBindingIdForUniverse(UNIVERSE)).thenReturn(RA);

        assertThat(source.forSave(reads("DUAL"), USER, null, null, null)).isEqualTo(RA);
    }

    @Test
    void sqlReadableOnlyInAnotherSourcesDialect_isDerivedInThatDialect() {
        String sql = "SELECT * FROM SALES_MONTHLY a, SALES_MONTHLY b WHERE a.k = b.k(+)";
        when(analysis.analyze(sql, false)).thenReturn(AnalysisFixtures.unreadable("(+)"));
        when(oracleAnalysis.analyze(sql, false))
                .thenReturn(AnalysisFixtures.analyzed().tables("SALES_MONTHLY").build());

        assertThat(source.forSave(sql, USER, null, null, null)).isEqualTo(DM);
    }

    @Test
    void derive_leavesTheCoordinateEmptyWhenNoTableIsRead() {
        assertThat(source.derive(reads("DUAL"), USER, UNIVERSE)).isNull();
        assertThat(source.derive(reads("DM.SALES_MONTHLY"), USER, UNIVERSE)).isEqualTo(DM);
    }

    @Test
    void datasetWithoutBookmark_runsWhereSavingWouldPinIt() {
        assertThat(source.forRun(inline(reads("DM.SALES_MONTHLY")), USER)).contains(dmConnection);
    }

    @Test
    void datasetWhoseSavingWouldPinNothing_isRefusedInsteadOfRunningOnTheDefaultSource() {
        assertThatThrownBy(() -> source.forRun(inline(reads("DUAL")), USER))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("DB Source");
    }

    @Test
    void singleSourceUniverse_runsDatasetOnItsOnlySourceWhenNothingDecides() {
        when(universeService.dbSourceIdsOf(UNIVERSE)).thenReturn(List.of(RA_CONNECTION));

        assertThat(source.forRun(inline(reads("DUAL")), USER)).contains(raConnection);
    }

    @Test
    void datasetFromADataEndpoint_runsWhereSavingCopiesTheEndpointsCoordinate() {
        // endpoint 의 문장은 어느 소스의 표인지 유도되지 않아, 유도로 정하면 기본 소스(RA)에서 돈다 — endpoint 는 DM 에 박혀 있다.
        when(endpoints.find(USER, "endpoint-1"))
                .thenReturn(Optional.of(new Endpoint("endpoint-1", USER, "q", null, null, 77L, null, null)));
        when(bookmarks.endpointSql(77L, USER))
                .thenReturn(Optional.of(new EndpointSql(77L, "SELECT * FROM DUAL", "[]", DM, UNIVERSE)));
        DatasetInfo ds = inline(reads("DUAL"));
        ds.setEndpointId("endpoint-1");

        assertThat(source.forRun(ds, USER)).contains(dmConnection);
    }

    @Test
    void bookmarkPinnedToTheDefaultSource_movesToTheSourceItsSqlReads() {
        when(bookmarks.coordinateOf(BOOKMARK, USER)).thenReturn(RA);

        source.repairCoordinate(saved(reads("DM.SALES_MONTHLY")), USER);

        verify(bookmarks).repointReportCoordinate(BOOKMARK, USER, DM);
        verify(bookmarks).markCoordinateChecked(BOOKMARK);
    }

    @Test
    void bookmarkPinnedElsewhere_staysWhereItWasPinned() {
        when(bookmarks.coordinateOf(BOOKMARK, USER)).thenReturn(DM);

        source.repairCoordinate(saved(reads("INVENTORY")), USER);

        verify(bookmarks, never()).repointReportCoordinate(anyLong(), any(), any());
        verify(bookmarks).markCoordinateChecked(BOOKMARK);
    }

    @Test
    void bookmarkAlreadyChecked_isNotAnalyzedAgain() {
        when(bookmarks.isCoordinateChecked(BOOKMARK)).thenReturn(true);

        source.repairCoordinate(saved("SELECT * FROM SALES_MONTHLY"), USER);

        verify(bookmarks, never()).coordinateOf(anyLong(), any());
        verify(bookmarks, never()).repointReportCoordinate(anyLong(), any(), any());
    }

    @Test
    void singleSourceUniverse_isNeverRepointed() {
        when(bookmarks.coordinateOf(BOOKMARK, USER)).thenReturn(RA);
        when(universeService.dbSourceIdsOf(UNIVERSE)).thenReturn(List.of(RA_CONNECTION));

        source.repairCoordinate(saved(reads("DM.SALES_MONTHLY")), USER);

        verify(bookmarks, never()).repointReportCoordinate(anyLong(), any(), any());
    }

    private static DatasetInfo inline(String sql) {
        DatasetInfo ds = new DatasetInfo();
        ds.setSqlQuery(sql);
        return ds;
    }

    private static DatasetInfo saved(String sql) {
        DatasetInfo ds = inline(sql);
        ds.setBookmarkId(BOOKMARK);
        return ds;
    }

    private static DbSource connectionOf(String dialect) {
        DbSource connection = mock(DbSource.class);
        when(connection.getDbType()).thenReturn(DbType.POSTGRESQL);
        when(connection.resolveDialect()).thenReturn(dialect);
        return connection;
    }

    private String reads(String... tables) {
        String sql = "SELECT * FROM " + String.join(", ", tables);
        when(analysis.analyze(sql, false)).thenReturn(AnalysisFixtures.analyzed().tables(tables).build());
        return sql;
    }

    private void ranOn(long bindingId) {
        when(resultStorage.readItemIndexEntry(TURN, 0))
                .thenReturn(Optional.of(new ItemIndexEntry(0, true, false, null, false, 3, bindingId)));
    }

    private static SemanticTable model(String table, String schema, long bindingId) {
        return SemanticTable.builder().name(table).tableName(table).schemaName(schema)
                .universeSourceId(bindingId).build();
    }
}
