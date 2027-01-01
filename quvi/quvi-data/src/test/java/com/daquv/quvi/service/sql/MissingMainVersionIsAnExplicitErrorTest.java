package com.daquv.quvi.service.sql;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.exception.RefusedBeforeExecutionException;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sql.analyze.AnalysisFixtures;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.access.AccessShapingFixtures;
import com.daquv.quvi.service.universe.UniverseService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 호출자가 versionId 를 주지 않아 관문이 Universe 의 active main 으로 풀 때, main 이 없으면
 * 명시 에러로 끝난다. "versionId 없음" 으로 내려가 Code Mapping 치환과 역매핑 없이 문장이 실행되지 않는다. 그 에러는
 * 일시적 실패가 아니라 사유를 실은 거절이라, 보고서 갱신이 옛 스냅샷 뒤에 숨기지 않고 사유를 화면까지 보낸다.
 *
 * Rule: CM-A14, CM-C1, SX-C2
 */
class MissingMainVersionIsAnExplicitErrorTest {

    private static final String USER = "u-1";
    private static final Long CONNECTION_ID = 1L;
    private static final Long UNIVERSE_ID = 7L;
    private static final Long MAIN_VERSION_ID = 42L;

    private SlVersionService versions;
    private DbSource connection;
    private SemanticSqlGateway gateway;

    @BeforeEach
    void setUp() {
        connection = mock(DbSource.class);
        lenient().when(connection.getId()).thenReturn(CONNECTION_ID);

        ExecutionUniverseResolver universes = mock(ExecutionUniverseResolver.class);
        lenient().when(universes.resolve(CONNECTION_ID, USER)).thenReturn(UNIVERSE_ID);

        SqlSourceRouter router = mock(SqlSourceRouter.class);
        lenient().when(router.route(any(), any(), any())).thenReturn(new SqlSourceRouter.Route(null, List.of(), null));

        versions = mock(SlVersionService.class);
        gateway = new SemanticSqlGateway(mock(SqlServiceFactory.class), versions, null, universes, router,
                new StatementTargetResolver(mock(UniverseService.class), null, null),
                AccessShapingFixtures.sameSource(), null);
    }

    @Test
    @DisplayName("Universe 에 active main 이 없으면 문장이 사유를 실은 거절로 끝난다 — Code Mapping 없이 실행되지 않는다")
    void missingMain_isAnExplicitError() {
        when(versions.findMainVersionForUniverse(UNIVERSE_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> gateway.rewrite(request()))
                .isInstanceOf(RefusedBeforeExecutionException.class)
                .hasMessage(AccessShapingService.NO_ACTIVE_MAIN_REASON);
    }

    @Test
    @DisplayName("저장물의 Universe 로 풀 때도(보고서 갱신) active main 이 없으면 같은 사유의 거절이다")
    void missingMainOfAKnownUniverse_isARefusal() {
        when(versions.findMainVersionForUniverse(UNIVERSE_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> gateway.mainVersionIdOf(UNIVERSE_ID))
                .isInstanceOf(RefusedBeforeExecutionException.class)
                .hasMessage(AccessShapingService.NO_ACTIVE_MAIN_REASON);
    }

    @Test
    @DisplayName("active main 이 있으면 그 versionId 로 푼다")
    void activeMain_resolvesToItsVersionId() {
        LayerVersion main = mock(LayerVersion.class);
        when(main.getVersionId()).thenReturn(MAIN_VERSION_ID);
        when(versions.findMainVersionForUniverse(UNIVERSE_ID)).thenReturn(Optional.of(main));

        assertThat(gateway.resolveVersionId(request())).isEqualTo(MAIN_VERSION_ID);
    }

    private SemanticSqlRequest request() {
        SqlAnalysisService analysis = mock(SqlAnalysisService.class);
        lenient().when(analysis.analyze(any(), anyBoolean()))
                .thenReturn(AnalysisFixtures.analyzed().tables("orders").build());
        return SemanticSqlRequest.builder()
                .sql("SELECT amt FROM orders WHERE status = '완료'")
                .userId(USER)
                .connection(connection)
                .dialect("postgres")
                .analysis(analysis)
                .accessShaper(mock(AccessShaper.class))
                .build();
    }
}
