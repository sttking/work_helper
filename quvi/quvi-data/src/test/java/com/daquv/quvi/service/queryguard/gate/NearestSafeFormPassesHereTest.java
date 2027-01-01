package com.daquv.quvi.service.queryguard.gate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.QueryGuardSql;
import com.daquv.quvi.entity.QueryGuardVerdict;
import com.daquv.quvi.service.queryguard.QueryGuardSettingsResolver;
import com.daquv.quvi.service.queryguard.QueryGuardSqlLifecycleService;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService.QueryGuardGateDecision;
import com.daquv.quvi.service.queryguard.gate.similarity.Neighbor;
import com.daquv.quvi.service.queryguard.gate.similarity.SafePoolEntry;
import com.daquv.quvi.service.queryguard.gate.similarity.SafePoolSource;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityService;

/**
 * Purpose: invariant — 유사도로 막힌 SQL 에 싣는 최근접 안전 SQL 은 그 DB Source 에서 지금 통과하는 것뿐이다. 리터럴만 다른 느린 실측과
 * 지문이 같은 안전 SQL 은 그대로 다시 보내면 같은 판정으로 막히므로 싣지 않고, 남는 것이 없으면 근거만 싣고 막는다.
 * 싣지 못하는 것이 앞자리를 다 차지해도 그 뒤에서 응답 개수를 채운다.
 *
 * Rule: YJ-Q005
 */
class NearestSafeFormPassesHereTest {

    private static final long SAFE_TWIN = 1L;
    private static final long SLOW_TWIN = 2L;
    private static final long OTHER_SAFE = 3L;
    private static final String SAFE_TWIN_SQL = "SELECT a, SUM(b) FROM t WHERE c = 1 GROUP BY a";
    private static final String SLOW_TWIN_SQL = "SELECT a, SUM(b) FROM t WHERE c = 2 GROUP BY a";
    private static final String OTHER_SAFE_SQL = "SELECT a FROM t WHERE c = 1";
    private static final String QUERY = "SELECT a, SUM(b) FROM t WHERE c = 3 GROUP BY a";

    private final DbSource conn = DbSource.builder()
            .id(71L).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC).databaseName("db").build();
    private final QueryGuardSqlLifecycleService lifecycle = mock(QueryGuardSqlLifecycleService.class);
    private final QueryGuardSettingsResolver settings = mock(QueryGuardSettingsResolver.class);

    @BeforeEach
    void setUp() {
        when(settings.enabledFor(any())).thenReturn(true);
        when(settings.similarityBlockThreshold(any())).thenReturn(0.5);
        when(settings.responseTopK(any())).thenReturn(3);
        when(lifecycle.findOrCreate(anyLong(), anyString(), anyString(), any(), any()))
                .thenAnswer(inv -> new QueryGuardSqlLifecycleService.Resolved(
                        QueryGuardSql.builder().id(9L).dbConnectionId(inv.getArgument(0))
                                .sqlHash(inv.getArgument(2)).state(inv.getArgument(3)).build(),
                        true));
        when(lifecycle.recordVerdict(anyLong(), anyString(), any(), any(), any(), any(), any(), any()))
                .thenReturn(QueryGuardVerdict.builder().id(1L).build());
        when(lifecycle.shownNeighbors(anyList())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    @DisplayName("느린 실측과 리터럴만 다른 안전 SQL 은 싣지 않고, 이 DB Source 에서 통과하는 다른 안전 SQL 은 싣는다")
    void aSafeTwinOfSlowEvidenceIsNotOffered() {
        QueryGuardGateDecision decision = gate(
                new SafePoolEntry(SAFE_TWIN, SAFE_TWIN_SQL),
                new SafePoolEntry(SLOW_TWIN, SLOW_TWIN_SQL, 9_000L, true),
                new SafePoolEntry(OTHER_SAFE, OTHER_SAFE_SQL)).evaluate(QUERY, conn, "user1", "wf-1");

        assertThat(decision.isSimilarityBlock()).isTrue();
        assertThat(decision.getNeighbors()).extracting(Neighbor::sqlId).containsExactly(OTHER_SAFE);
    }

    @Test
    @DisplayName("통과하는 안전 SQL 이 하나도 없으면 근거만 싣고 막는다")
    void withNothingThatPassesTheBlockCarriesGroundsOnly() {
        QueryGuardGateDecision decision = gate(
                new SafePoolEntry(SAFE_TWIN, SAFE_TWIN_SQL),
                new SafePoolEntry(SLOW_TWIN, SLOW_TWIN_SQL, 9_000L, true)).evaluate(QUERY, conn, "user1", "wf-1");

        assertThat(decision.isSimilarityBlock()).isTrue();
        assertThat(decision.getNeighbors()).isEmpty();
        assertThat(decision.getRationale()).isNotEmpty();
    }

    @Test
    @DisplayName("응답 개수만큼의 최근접이 모두 막히는 쌍둥이여도 그 뒤의 통과하는 안전 SQL 을 싣는다")
    void twinsFillingTheFirstPlacesDoNotHideAFormThatPasses() {
        QueryGuardGateDecision decision = gate(
                new SafePoolEntry(11L, SAFE_TWIN_SQL.replace("c = 1", "c = 11")),
                new SafePoolEntry(12L, SAFE_TWIN_SQL.replace("c = 1", "c = 12")),
                new SafePoolEntry(13L, SAFE_TWIN_SQL.replace("c = 1", "c = 13")),
                new SafePoolEntry(14L, SAFE_TWIN_SQL.replace("c = 1", "c = 14")),
                new SafePoolEntry(SLOW_TWIN, SLOW_TWIN_SQL, 9_000L, true),
                new SafePoolEntry(OTHER_SAFE, OTHER_SAFE_SQL)).evaluate(QUERY, conn, "user1", "wf-1");

        assertThat(decision.isSimilarityBlock()).isTrue();
        assertThat(decision.getNeighbors()).extracting(Neighbor::sqlId).containsExactly(OTHER_SAFE);
    }

    @Test
    @DisplayName("통과하는 안전 SQL 이 응답 개수보다 많으면 가까운 것부터 그 개수만 싣는다")
    void noMoreThanTheResponseCountIsOffered() {
        when(settings.responseTopK(any())).thenReturn(2);

        QueryGuardGateDecision decision = gate(
                new SafePoolEntry(SAFE_TWIN, SAFE_TWIN_SQL),
                new SafePoolEntry(SLOW_TWIN, SLOW_TWIN_SQL, 9_000L, true),
                new SafePoolEntry(21L, OTHER_SAFE_SQL),
                new SafePoolEntry(22L, OTHER_SAFE_SQL.replace("c = 1", "c = 2")),
                new SafePoolEntry(23L, OTHER_SAFE_SQL.replace("c = 1", "c = 3"))).evaluate(QUERY, conn, "user1", "wf-1");

        assertThat(decision.getNeighbors()).extracting(Neighbor::sqlId).containsExactly(21L, 22L);
    }

    private QueryGuardGateService gate(SafePoolEntry... history) {
        SafePoolSource source = mock(SafePoolSource.class);
        when(source.loadSafeEntries(anyLong())).thenReturn(List.of(history));
        @SuppressWarnings("unchecked")
        ObjectProvider<SafePoolSource> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(source);
        return new QueryGuardGateService(new SimilarityService(provider), lifecycle, settings);
    }
}
