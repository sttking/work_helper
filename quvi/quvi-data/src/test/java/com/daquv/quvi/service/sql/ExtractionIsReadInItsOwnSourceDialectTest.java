package com.daquv.quvi.service.sql;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.SqlSourceRouter;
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
 * Purpose: invariant — 제 소스의 방언으로만 읽히는 Extraction SQL 은 기본 소스의 문법이 못 읽는다는 이유로 기본 소스로
 * 가지 않는다. 그 소스로 유도돼 그 소스의 방언으로 풀리고, 판정은 그 엔진의 몫이다.
 *
 * Rule: FED-I3
 */
class ExtractionIsReadInItsOwnSourceDialectTest {

    private static final String USER = "u-1";
    private static final Long VERSION_ID = 9L;
    private static final Long UNIVERSE_ID = 5L;
    private static final Long DEFAULT_ID = 1L;
    private static final Long OTHER_ID = 2L;
    private static final Long OTHER_BINDING = 102L;
    // Oracle 의 (+) 조인 — PostgreSQL 문법은 읽지 못한다.
    private static final String SQL = "SELECT o.amt FROM orders o, regions r WHERE o.region_id = r.id(+)";

    private DbSource defaultConnection;
    private DbSource otherConnection;
    private SqlServiceFactory sqlServiceFactory;
    private SqlAnalysisService otherAnalysis;
    private SemanticSqlGateway gateway;

    @BeforeEach
    void setUp() {
        defaultConnection = connection(DEFAULT_ID, DbType.POSTGRESQL, "postgres");
        otherConnection = connection(OTHER_ID, DbType.ORACLE, "oracle");

        UniverseService universeService = mock(UniverseService.class);
        lenient().when(universeService.dbSourceIdsOf(UNIVERSE_ID)).thenReturn(List.of(DEFAULT_ID, OTHER_ID));
        lenient().when(universeService.storedDbConnection(DEFAULT_ID)).thenReturn(Optional.of(defaultConnection));
        lenient().when(universeService.storedDbConnection(OTHER_ID)).thenReturn(Optional.of(otherConnection));
        lenient().when(universeService.dbConnectionForBinding(OTHER_BINDING)).thenReturn(Optional.of(otherConnection));

        LayerVersion version = mock(LayerVersion.class);
        lenient().when(version.getUniverseId()).thenReturn(UNIVERSE_ID);
        SlVersionService slVersionService = mock(SlVersionService.class);
        lenient().when(slVersionService.findVersionById(VERSION_ID)).thenReturn(Optional.of(version));

        otherAnalysis = mock(SqlAnalysisService.class);
        sqlServiceFactory = mock(SqlServiceFactory.class);
        lenient().when(sqlServiceFactory.createSqlAnalysis(eq("oracle"), any())).thenReturn(otherAnalysis);
        lenient().when(sqlServiceFactory.createAccessShaper(eq("oracle"), any())).thenReturn(mock(AccessShaper.class));

        SqlSourceRouter router = mock(SqlSourceRouter.class);
        lenient().when(router.route(any(), any(), any()))
                .thenReturn(new SqlSourceRouter.Route(OTHER_BINDING, List.of("orders", "regions"), null));

        gateway = new SemanticSqlGateway(sqlServiceFactory, slVersionService, null,
                mock(ExecutionUniverseResolver.class), router,
                new StatementTargetResolver(universeService, sqlServiceFactory, null),
                AccessShapingFixtures.sameSource(), null);
    }

    @Test
    @DisplayName("기본 방언이 못 읽는 문장은 그것을 읽는 소스로 유도돼 그 소스의 방언으로 풀린다")
    void statementOnlyItsSourceReads_goesToThatSource() {
        lenient().when(otherAnalysis.analyze(any(), anyBoolean()))
                .thenReturn(AnalysisFixtures.analyzed().tables("orders", "regions").build());

        SemanticSqlGateway.Rewritten rewritten = gateway.rewrite(request());

        assertThat(rewritten.rejected()).isFalse();
        assertThat(rewritten.connection()).isSameAs(otherConnection);
        assertThat(rewritten.target().dialect()).isEqualTo("oracle");
        assertThat(rewritten.analysis()).isSameAs(otherAnalysis);
    }

    @Test
    @DisplayName("어느 소스의 방언으로도 읽히지 않으면 고치지 않은 채 기본 소스의 판정에 맡긴다")
    void statementNoSourceReads_staysUntouchedOnDefault() {
        lenient().when(otherAnalysis.analyze(any(), anyBoolean()))
                .thenReturn(AnalysisFixtures.unreadable("parse error"));

        SemanticSqlGateway.Rewritten rewritten = gateway.rewrite(request());

        assertThat(rewritten.rejected()).isFalse();
        assertThat(rewritten.route().universeSourceId()).isNull();
        assertThat(rewritten.connection()).isSameAs(defaultConnection);
        assertThat(rewritten.sql()).isEqualTo(SQL);
    }

    private SemanticSqlRequest request() {
        SqlAnalysisService defaultAnalysis = mock(SqlAnalysisService.class);
        lenient().when(defaultAnalysis.analyze(any(), anyBoolean()))
                .thenReturn(AnalysisFixtures.unreadable("Invalid expression / Unexpected token"));
        return SemanticSqlRequest.builder()
                .sql(SQL)
                .userId(USER)
                .connection(defaultConnection)
                .versionId(VERSION_ID)
                .dialect("postgres")
                .analysis(defaultAnalysis)
                .accessShaper(mock(AccessShaper.class))
                .followsSource(true)
                .build();
    }

    private static DbSource connection(Long id, DbType type, String dialect) {
        DbSource connection = mock(DbSource.class);
        lenient().when(connection.getId()).thenReturn(id);
        lenient().when(connection.getDbType()).thenReturn(type);
        lenient().when(connection.resolveDialect()).thenReturn(dialect);
        return connection;
    }
}
