package com.daquv.quvi.service.sql;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.DbSource;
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
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — 한 turn 의 문장은 turn 시작에 읽은 DB Source 사본이 아니라 지금 저장된 DB Source 로 실행된다.
 * 사본으로 실행하면 그 사이 commit 된 수정·비활성화를 건너뛰어 옛 접속 정보로 실행 경로가 다시 선다.
 *
 * Rule: DB-I8
 */
class StatementRunsOnStoredDbSourceTest {

    private static final String USER = "u-1";
    private static final Long VERSION_ID = 9L;
    private static final Long BINDING = 101L;
    private static final Long CONNECTION_ID = 1L;
    private static final String SQL = "SELECT amt FROM orders";

    private UniverseService universeService;
    private SqlSourceRouter router;
    private DbSource turnCopy;
    private DbSource stored;
    private SemanticSqlGateway gateway;

    @BeforeEach
    void setUp() {
        turnCopy = mock(DbSource.class);
        lenient().when(turnCopy.getId()).thenReturn(CONNECTION_ID);
        lenient().when(turnCopy.isActive()).thenReturn(true);
        // turn 도중 비활성화가 commit 된 같은 DB Source
        stored = mock(DbSource.class);
        lenient().when(stored.getId()).thenReturn(CONNECTION_ID);
        lenient().when(stored.isActive()).thenReturn(false);

        universeService = mock(UniverseService.class);
        lenient().when(universeService.dbConnectionForBinding(BINDING)).thenReturn(Optional.of(stored));
        lenient().when(universeService.storedDbConnection(CONNECTION_ID)).thenReturn(Optional.of(stored));

        router = mock(SqlSourceRouter.class);
        gateway = new SemanticSqlGateway(mock(SqlServiceFactory.class), mock(SlVersionService.class), null,
                mock(ExecutionUniverseResolver.class), router,
                new StatementTargetResolver(universeService, null, null),
                AccessShapingFixtures.sameSource(), null);
    }

    @Test
    @DisplayName("기본 좌표의 소스를 짚은 문장은 turn 사본이 아니라 지금 저장된 DB Source 로 간다")
    void statementOnDefaultSource_runsOnStoredRow() {
        lenient().when(router.route(any(), any(), any()))
                .thenReturn(new SqlSourceRouter.Route(BINDING, List.of("orders"), null));

        SemanticSqlGateway.Rewritten rewritten = gateway.rewrite(request());

        assertThat(rewritten.rejected()).isFalse();
        assertThat(rewritten.target().connection()).isSameAs(stored);
    }

    @Test
    @DisplayName("semantic table 을 안 짚은 문장도 지금 저장된 DB Source 로 간다")
    void statementWithoutSemanticTable_runsOnStoredRow() {
        lenient().when(router.route(any(), any(), any()))
                .thenReturn(new SqlSourceRouter.Route(null, List.of(), null));

        SemanticSqlGateway.Rewritten rewritten = gateway.rewrite(request());

        assertThat(rewritten.rejected()).isFalse();
        assertThat(rewritten.target().connection()).isSameAs(stored);
    }

    private SemanticSqlRequest request() {
        SqlAnalysisService analysis = mock(SqlAnalysisService.class);
        lenient().when(analysis.analyze(any(), anyBoolean()))
                .thenReturn(AnalysisFixtures.analyzed().tables("orders").build());
        return SemanticSqlRequest.builder()
                .sql(SQL)
                .userId(USER)
                .connection(turnCopy)
                .versionId(VERSION_ID)
                .dialect("postgres")
                .analysis(analysis)
                .accessShaper(mock(AccessShaper.class))
                .followsSource(true)
                .build();
    }
}
