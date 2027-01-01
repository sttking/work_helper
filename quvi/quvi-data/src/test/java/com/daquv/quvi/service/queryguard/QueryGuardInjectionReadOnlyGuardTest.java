package com.daquv.quvi.service.queryguard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.sql.SqlReadOnlyGuard;
import com.daquv.quvi.entity.QueryGuardSqlState;
import com.daquv.quvi.entity.QueryGuardSql;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.QueryGuardExecutionRepository;
import com.daquv.quvi.repository.QueryGuardSqlRepository;
import com.daquv.quvi.repository.QueryGuardStateChangeRepository;
import com.daquv.quvi.repository.QueryGuardVerdictRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.PhysicalSqlGateways;
import com.daquv.quvi.service.queryguard.gate.similarity.SafePoolSource;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityService;

/**
 * Purpose: invariant — 읽기 전용이 아닌 문장은 안전 풀에 주입되지 않는다.
 *
 * <p>주입된 문장은 야간마다 고객 DB 에서 다시 돈다. 실행 시점에도 같은 판정이 걸리지만, 거기서만
 * 걸리면 운영자는 자기가 무엇을 넣었는지 모르는 채로 그것이 밤마다 도는 것을 보게 된다 — 실패는
 * 붙여 넣은 그 자리에 있어야 한다.</p>
 *
 * <p>일괄 등록은 <b>줄 단위로</b> 걸러낸다: 한 줄 때문에 나머지를 되돌리면 운영자는 파일을 고쳐
 * 처음부터 다시 올려야 한다.</p>
 *
 * Rule: SX-A5, SX-C3, YJ-Q024
 */
class QueryGuardInjectionReadOnlyGuardTest {

    private static final long CONN_ID = 9_301L;
    private static final String WRITE_SQL = "DELETE FROM orders";
    private static final String OPERATOR = "curator";
    private static final String REJECTION = "Only read-only queries are allowed. Found: DELETE";

    private final QueryGuardSqlRepository sqlRepository = mock(QueryGuardSqlRepository.class);
    private final DbSourceRepository dbConnectionRepository = mock(DbSourceRepository.class);
    private final DbSource conn = ConnectionFixtures.createConnection(CONN_ID, DbType.POSTGRESQL);

    private QueryGuardSqlLifecycleService lifecycleWith(PhysicalSqlGateway gateway) {
        when(dbConnectionRepository.findById(CONN_ID)).thenReturn(Optional.of(conn));
        return new QueryGuardSqlLifecycleService(
                sqlRepository, mock(QueryGuardVerdictRepository.class), mock(QueryGuardExecutionRepository.class),
                mock(QueryGuardStateChangeRepository.class), mock(TextStoreService.class),
                mock(QueryGuardSafePoolResyncService.class), mock(QueryGuardSettingsResolver.class),
                dbConnectionRepository, mock(QueryGuardSafePoolSyncTracker.class),
                mock(QueryGuardPoolGenerationService.class),
                mock(QueryGuardSqlRowCreator.class), gateway, mock(QueryGuardMeasurementOperator.class),
                mock(PlatformTransactionManager.class));
    }

    @Test
    @DisplayName("쓰기 문장은 안전 풀에 등록되지 않는다 — 붙여 넣은 그 자리에서 사유와 함께 실패한다")
    void writeStatementIsRejectedAtInjection() {
        QueryGuardSqlLifecycleService lifecycle =
                lifecycleWith(PhysicalSqlGateways.rejecting(REJECTION, true));

        assertThatThrownBy(() -> lifecycle.injectSafe(CONN_ID, WRITE_SQL, OPERATOR))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("read-only");
        verify(sqlRepository, never()).save(any());
    }

    @Test
    @DisplayName("일괄 등록이 여러 행을 SAFE 로 올려도 pool 재동기는 한 번만 예약된다 — 승격 행 수만큼 전량 재적재가 몰리지 않는다")
    void bulkPromotionSchedulesOnePoolResync() {
        PhysicalSqlGateway gateway = PhysicalSqlGateways.passthrough();
        when(gateway.verdictFor(any(), any())).thenReturn(new SqlReadOnlyGuard.Verdict(null, true, List.of()));
        QueryGuardPoolGenerationService generation = mock(QueryGuardPoolGenerationService.class);
        when(dbConnectionRepository.findById(CONN_ID)).thenReturn(Optional.of(conn));
        // 알던 SQL 셋이 CANDIDATE 로 있어, 등록이 셋 모두 SAFE 로 올린다.
        when(sqlRepository.findByDbConnectionIdAndSqlHash(eq(CONN_ID), any())).thenAnswer(inv -> Optional.of(
                QueryGuardSql.builder().id(1L).dbConnectionId(CONN_ID).state(QueryGuardSqlState.CANDIDATE).build()));
        @SuppressWarnings("unchecked")
        ObjectProvider<SafePoolSource> source = mock(ObjectProvider.class);
        QueryGuardSafePoolSyncTracker tracker = mock(QueryGuardSafePoolSyncTracker.class);
        QueryGuardSqlLifecycleService lifecycle = new QueryGuardSqlLifecycleService(
                sqlRepository, mock(QueryGuardVerdictRepository.class), mock(QueryGuardExecutionRepository.class),
                mock(QueryGuardStateChangeRepository.class), mock(TextStoreService.class),
                new QueryGuardSafePoolResyncService(mock(SimilarityService.class), source, dbConnectionRepository,
                        tracker, generation),
                mock(QueryGuardSettingsResolver.class),
                dbConnectionRepository, tracker, generation,
                mock(QueryGuardSqlRowCreator.class), gateway, mock(QueryGuardMeasurementOperator.class),
                mock(PlatformTransactionManager.class));
        when(source.getObject()).thenReturn(lifecycle);

        QueryGuardSqlLifecycleService.BulkInjectResult result = lifecycle.injectSafeBulk(CONN_ID,
                List.of("SELECT 1 FROM a", "SELECT 2 FROM b", "SELECT 3 FROM c"), OPERATOR);

        assertThat(result.skipped()).isEmpty();
        assertThat(result.promoted()).isEqualTo(3);
        verify(generation, times(1)).bump(CONN_ID);
    }

    @Test
    @DisplayName("일괄 등록에서 막힌 문장은 그 줄만 사유와 함께 빠진다")
    void bulkInjectionSkipsTheOffendingLineOnly() {
        QueryGuardSqlLifecycleService lifecycle =
                lifecycleWith(PhysicalSqlGateways.rejecting(REJECTION, true));

        QueryGuardSqlLifecycleService.BulkInjectResult result =
                lifecycle.injectSafeBulk(CONN_ID, List.of(WRITE_SQL), OPERATOR);

        assertThat(result.injectedIds()).isEmpty();
        assertThat(result.skipped()).singleElement()
                .satisfies(f -> {
                    assertThat(f.line()).isEqualTo(1);
                    assertThat(f.reason()).contains("read-only");
                });
        verify(sqlRepository, never()).save(any());
    }

    @Test
    @DisplayName("일괄 등록이 행 번호를 받았으면 걸러진 줄은 그 번호로 돌아온다 — 빈 행을 뺀 목록 자리가 아니다")
    void bulkInjectionReportsTheFileRowItWasGiven() {
        QueryGuardSqlLifecycleService lifecycle =
                lifecycleWith(PhysicalSqlGateways.rejecting(REJECTION, true));

        QueryGuardSqlLifecycleService.BulkInjectResult result =
                lifecycle.injectSafeBulk(CONN_ID, List.of(WRITE_SQL), List.of(7), OPERATOR);

        assertThat(result.skipped()).singleElement().satisfies(f -> assertThat(f.line()).isEqualTo(7));
    }

    @Test
    @DisplayName("연결을 못 찾으면 판정할 방언이 없다 — 등록하지 않는다")
    void unknownConnectionIsRejected() {
        QueryGuardSqlLifecycleService lifecycle =
                lifecycleWith(PhysicalSqlGateways.rejecting(REJECTION, true));
        when(dbConnectionRepository.findById(anyLong())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> lifecycle.injectSafe(CONN_ID, "SELECT 1", OPERATOR))
                .isInstanceOf(IllegalArgumentException.class);
        verify(sqlRepository, never()).save(any());
    }
}
