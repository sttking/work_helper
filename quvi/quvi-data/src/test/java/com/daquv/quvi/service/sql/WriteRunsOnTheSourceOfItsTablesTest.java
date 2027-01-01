package com.daquv.quvi.service.sql;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sl.SqlTableResolver;
import com.daquv.quvi.service.sl.manifest.ActiveMainManifestCache;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessShapingFixtures;
import com.daquv.quvi.service.sql.analyze.AnalysisFixtures;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.universe.UniverseService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — 쓰기는 그것이 닿는 테이블의 DB Source 하나에서 통째로 돈다. 다른 DB Source 의 테이블만 짚은 쓰기는
 * 그 소스로 가고, 여러 DB Source 의 테이블을 짚은 쓰기는 나뉘지 않고 거부된다 — 조회 분석기가 쓰기를 읽지 못해도 그렇다.
 *
 * Rule: SX-A7
 */
class WriteRunsOnTheSourceOfItsTablesTest {

    private static final String USER = "u-1";
    private static final Long VERSION_ID = 9L;
    private static final Long UNIVERSE_ID = 5L;
    private static final Long CALLING_ID = 1L;
    private static final Long OTHER_ID = 2L;
    private static final Long CALLING_BINDING = 101L;
    private static final Long OTHER_BINDING = 102L;

    private DbSource callingConnection;
    private DbSource otherConnection;
    private SemanticSqlGateway gateway;

    @BeforeEach
    void setUp() {
        callingConnection = connection(CALLING_ID, DbType.POSTGRESQL, "postgres");
        otherConnection = connection(OTHER_ID, DbType.MYSQL, "mysql");

        UniverseService universeService = mock(UniverseService.class);
        lenient().when(universeService.dbSourceIdsOf(UNIVERSE_ID)).thenReturn(List.of(CALLING_ID, OTHER_ID));
        lenient().when(universeService.storedDbConnection(CALLING_ID)).thenReturn(Optional.of(callingConnection));
        lenient().when(universeService.storedDbConnection(OTHER_ID)).thenReturn(Optional.of(otherConnection));
        lenient().when(universeService.dbConnectionForBinding(CALLING_BINDING))
                .thenReturn(Optional.of(callingConnection));
        lenient().when(universeService.dbConnectionForBinding(OTHER_BINDING)).thenReturn(Optional.of(otherConnection));

        LayerVersion version = mock(LayerVersion.class);
        lenient().when(version.getUniverseId()).thenReturn(UNIVERSE_ID);
        SlVersionService slVersionService = mock(SlVersionService.class);
        lenient().when(slVersionService.findVersionById(VERSION_ID)).thenReturn(Optional.of(version));

        SqlAnalysisService otherAnalysis = mock(SqlAnalysisService.class);
        lenient().when(otherAnalysis.analyze(any(), anyBoolean()))
                .thenReturn(AnalysisFixtures.unreadable("not a query"));
        SqlServiceFactory sqlServiceFactory = mock(SqlServiceFactory.class);
        lenient().when(sqlServiceFactory.createSqlAnalysis(eq("mysql"), any())).thenReturn(otherAnalysis);
        lenient().when(sqlServiceFactory.createAccessShaper(eq("mysql"), any())).thenReturn(mock(AccessShaper.class));

        List<SemanticTable> tables = List.of(semanticTable("orders", "T_ORDERS", CALLING_BINDING),
                semanticTable("ledger", "T_LEDGER", OTHER_BINDING));
        SemanticTableRepository semanticTables = mock(SemanticTableRepository.class);
        lenient().when(semanticTables.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(tables);
        SqlSourceRouter router = new SqlSourceRouter(new SqlTableResolver(semanticTables,
                mock(LayerVersionRepository.class), new ActiveMainManifestCache()));

        gateway = new SemanticSqlGateway(sqlServiceFactory, slVersionService, null,
                mock(ExecutionUniverseResolver.class), router,
                new StatementTargetResolver(universeService, sqlServiceFactory, null),
                AccessShapingFixtures.sameSource(), null);
    }

    @Test
    @DisplayName("다른 DB Source 의 테이블만 짚은 쓰기는 그 소스로 간다")
    void writeOnAnotherSourcesTable_goesToThatSource() {
        SemanticSqlGateway.Rewritten rewritten = gateway.rewriteWrite(request(
                "UPDATE ledger SET amount = 0 WHERE id = 1"));

        assertThat(rewritten.rejected()).isFalse();
        assertThat(rewritten.connection()).isSameAs(otherConnection);
        assertThat(rewritten.target().dialect()).isEqualTo("mysql");
    }

    @Test
    @DisplayName("여러 DB Source 의 테이블을 짚은 쓰기는 소스 판정이 거부한다")
    void writeTouchingTablesOfTwoSources_isRefused() {
        SemanticSqlGateway.Rewritten rewritten = gateway.rewriteWrite(request(
                "INSERT INTO ledger (id, amount) SELECT id, amount FROM orders"));

        assertThat(rewritten.rejected()).isTrue();
        assertThat(rewritten.route().rejected()).isTrue();
    }

    @Test
    @DisplayName("Semantic Layer 의 테이블을 짚지 않은 쓰기는 부른 자리의 DB Source 에 남는다")
    void writeOnNoSemanticTable_staysOnTheCallingSource() {
        SemanticSqlGateway.Rewritten rewritten = gateway.rewriteWrite(request(
                "CREATE TABLE scratch (id INT)"));

        assertThat(rewritten.rejected()).isFalse();
        assertThat(rewritten.connection()).isSameAs(callingConnection);
    }

    private SemanticSqlRequest request(String sql) {
        SqlAnalysisService callingAnalysis = mock(SqlAnalysisService.class);
        lenient().when(callingAnalysis.analyze(any(), anyBoolean()))
                .thenReturn(AnalysisFixtures.unreadable("not a query"));
        return SemanticSqlRequest.builder()
                .sql(sql)
                .userId(USER)
                .connection(callingConnection)
                .versionId(VERSION_ID)
                .dialect("postgres")
                .analysis(callingAnalysis)
                .accessShaper(mock(AccessShaper.class))
                .followsSource(true)
                .build();
    }

    private static SemanticTable semanticTable(String name, String tableName, Long universeSourceId) {
        SemanticTable table = mock(SemanticTable.class);
        lenient().when(table.getName()).thenReturn(name);
        lenient().when(table.getTableName()).thenReturn(tableName);
        lenient().when(table.getUniverseSourceId()).thenReturn(universeSourceId);
        return table;
    }

    private static DbSource connection(Long id, DbType type, String dialect) {
        DbSource connection = mock(DbSource.class);
        lenient().when(connection.getId()).thenReturn(id);
        lenient().when(connection.getDbType()).thenReturn(type);
        lenient().when(connection.resolveDialect()).thenReturn(dialect);
        return connection;
    }
}
