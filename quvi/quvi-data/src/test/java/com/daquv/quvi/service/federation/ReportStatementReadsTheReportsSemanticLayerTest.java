package com.daquv.quvi.service.federation;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.fixture.BeanProviders;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.ExecutionUniverseResolver;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlRequest;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.universe.UniverseService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 저장된 보고서의 문장은 보고서의 Universe 의 Semantic Layer 로 풀리고, 그 문장이 갈 DB Source 의 binding 도
 * 같은 Universe 에서 짚인다. 소유자가 같은 DB Source 를 묶은 다른 Universe 로 옮겨 간 뒤 운영자가 소유자로 대리 갱신해도 그렇다 —
 * 실행하는 사람의 Universe 로 풀면 한 보고서가 누가 돌렸느냐에 따라 다른 Semantic Layer 를 읽는다.
 *
 * Rule: UNI-C15
 */
class ReportStatementReadsTheReportsSemanticLayerTest {

    private static final String OWNER = "owner1";
    private static final String SQL = "SELECT amount FROM sales";
    private static final long REPORT_UNIVERSE = 10L;
    private static final long OWNER_NOW_UNIVERSE = 20L;
    private static final long REPORT_VERSION = 101L;
    private static final long OWNER_NOW_VERSION = 201L;
    private static final long REPORT_BINDING = 1001L;
    private static final long OWNER_NOW_BINDING = 2001L;

    private final DbSource shared = ConnectionFixtures.createOracleConnection();
    private ExecutionUniverseResolver universes;

    @BeforeEach
    void setUp() {
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(OWNER)).thenReturn(OWNER_NOW_UNIVERSE);
        // 두 Universe 가 같은 DB Source 를 묶었다 — 소유자의 지금 Universe 가 그것을 묶으므로 실행하는 사람으로 풀면 그쪽이 이긴다.
        UniverseService universeService = mock(UniverseService.class);
        when(universeService.universeSourceIdFor(REPORT_UNIVERSE, shared.getId())).thenReturn(REPORT_BINDING);
        when(universeService.universeSourceIdFor(OWNER_NOW_UNIVERSE, shared.getId())).thenReturn(OWNER_NOW_BINDING);
        SlVersionQueryService versions = mock(SlVersionQueryService.class);
        LayerVersion reportMain = mock(LayerVersion.class);
        when(reportMain.getUniverseId()).thenReturn(REPORT_UNIVERSE);
        when(versions.findVersionById(REPORT_VERSION)).thenReturn(Optional.of(reportMain));
        universes = new ExecutionUniverseResolver(settings, universeService, versions);
    }

    @Test
    void theStatementIsResolvedUnderTheReportsUniverseMain() {
        Map<Long, Long> mainOf = Map.of(REPORT_UNIVERSE, REPORT_VERSION, OWNER_NOW_UNIVERSE, OWNER_NOW_VERSION);
        SemanticSqlGateway gateway = mock(SemanticSqlGateway.class);
        when(gateway.resolveVersionId(any())).thenAnswer(inv -> {
            SemanticSqlRequest request = inv.<SemanticSqlRequest>getArgument(0);
            return request.versionId() != null ? request.versionId()
                    : mainOf.get(universes.resolve(request.connection().getId(), request.userId()));
        });
        when(gateway.mainVersionIdOf(any())).thenAnswer(inv -> mainOf.get(inv.<Long>getArgument(0)));
        when(gateway.rewrite(any())).thenReturn(ExecutableSqlFixtures.rewritten(SQL));
        when(gateway.toExecutable(any(), any())).thenReturn(ExecutableSqlFixtures.executable(SQL));
        FederationQueryExecutor executor = new FederationQueryExecutor(
                mock(SqlExecutor.class), mock(FederationSubstrate.class), null, null, gateway,
                mock(ReverseCodeMappingApplier.class), new LoadLineageRegistry(), BeanProviders.absent(),
                BeanProviders.absent());

        executor.executeShapedStreaming(SQL, shared, REPORT_UNIVERSE, "wf-1", OWNER,
                FederationQueryExecutor.REPORT_STREAM_BATCH, mock(SqlExecutor.RowBatchHandler.class));

        ArgumentCaptor<SemanticSqlRequest> request = ArgumentCaptor.forClass(SemanticSqlRequest.class);
        verify(gateway).rewrite(request.capture());
        assertThat(request.getValue().versionId())
                .as("소유자가 지금 선 Universe 의 main 이 아니라 보고서의 Universe 의 main 으로 푼다")
                .isEqualTo(REPORT_VERSION);
    }

    @Test
    void theSourceIsPickedInTheUniverseOfTheVersion() {
        assertThat(universes.bindingOf(shared.getId(), OWNER, REPORT_VERSION))
                .as("manifest 의 semantic table 은 보고서 Universe 의 binding 을 든다 — 다른 Universe 의 binding 으로 짚으면 Access Rule 이"
                        + " 걸릴 semantic table 이 하나도 맞지 않는다")
                .isEqualTo(REPORT_BINDING);
        assertThat(universes.bindingOf(shared.getId(), OWNER, null))
                .as("Version 을 정하지 않은 문장은 실행하는 사람의 Universe 에서 짚는다")
                .isEqualTo(OWNER_NOW_BINDING);
    }
}
