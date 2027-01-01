package com.daquv.quvi.service.sql;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sql.analyze.AnalysisFixtures;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessShapingFixtures;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — 참조 model 이 소스를 지목한 문장은 그 소스에서만 돈다. 지목된 소스의 연결을 읽지
 * 못하면 기본 좌표가 대신 답하지 않고 문장이 거부된다.
 *
 * <p>기본 좌표로 내려가면 다른 소스가 답한 결과가 실패로 보이지 않은 채 나간다.
 *
 * Rule: UNI-I5
 */
class DesignatedSourceIsNeverReplacedByDefaultTest {

    private static final String USER = "u-1";
    private static final Long VERSION_ID = 9L;
    private static final Long DESIGNATED_BINDING = 102L;
    private static final String SQL = "SELECT amt FROM orders";

    private UniverseService universeService;
    private DbSource defaultConnection;
    private SemanticSqlGateway gateway;

    @BeforeEach
    void setUp() {
        defaultConnection = mock(DbSource.class);
        lenient().when(defaultConnection.getId()).thenReturn(1L);

        SqlSourceRouter router = mock(SqlSourceRouter.class);
        lenient().when(router.route(any(), any(), any()))
                .thenReturn(new SqlSourceRouter.Route(DESIGNATED_BINDING, List.of("orders"), null));

        universeService = mock(UniverseService.class);
        gateway = new SemanticSqlGateway(mock(SqlServiceFactory.class), mock(SlVersionService.class), null,
                mock(ExecutionUniverseResolver.class), router,
                new StatementTargetResolver(universeService, null, null),
                AccessShapingFixtures.sameSource(), null);
    }

    @Test
    @DisplayName("지목된 소스의 연결을 못 읽으면 거부된다 — 기본 좌표가 대신 답하지 않는다")
    void unreadableDesignatedSource_isRefused() {
        lenient().when(universeService.dbConnectionForBinding(DESIGNATED_BINDING)).thenReturn(Optional.empty());

        SemanticSqlGateway.Rewritten rewritten = gateway.rewrite(request());

        assertThat(rewritten.rejected()).isTrue();
        assertThat(rewritten.sql()).isNull();
    }

    @Test
    @DisplayName("지목된 소스를 읽으면 그 소스에서 돈다")
    void readableDesignatedSource_runsThere() {
        lenient().when(universeService.dbConnectionForBinding(DESIGNATED_BINDING))
                .thenReturn(Optional.of(defaultConnection));

        SemanticSqlGateway.Rewritten rewritten = gateway.rewrite(request());

        assertThat(rewritten.rejected()).isFalse();
        assertThat(rewritten.target().connection()).isSameAs(defaultConnection);
    }

    private SemanticSqlRequest request() {
        SqlAnalysisService analysis = mock(SqlAnalysisService.class);
        lenient().when(analysis.analyze(any(), anyBoolean()))
                .thenReturn(AnalysisFixtures.analyzed().tables("orders").build());
        return SemanticSqlRequest.builder()
                .sql(SQL)
                .userId(USER)
                .connection(defaultConnection)
                .versionId(VERSION_ID)
                .dialect("postgres")
                .analysis(analysis)
                .accessShaper(mock(AccessShaper.class))
                .followsSource(true)
                .build();
    }
}
