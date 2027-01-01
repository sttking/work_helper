package com.daquv.quvi.service.queryguard;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.QueryGuardExecution;
import com.daquv.quvi.entity.QueryGuardExecutionSource;
import com.daquv.quvi.entity.QueryGuardSql;
import com.daquv.quvi.entity.QueryGuardSqlState;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.repository.QueryGuardExecutionRepository;
import com.daquv.quvi.repository.QueryGuardSqlRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.time.LocalDateTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 개요 집계의 세 시간 기준은 한 시각에서 재고, 경계에 정확히 걸린 행은 이렇게 센다: 정확히 12시간 전에
 * 후보가 된 SQL 은 "최근 12시간" 에서 빠지고, 정확히 1시간 전에 대기에 든 SQL 은 "1시간 넘은 대기" 에서 빠지며, 정확히
 * 유효기간 일수 전의 야간 실측은 아직 유효라 만료로 세지 않는다.
 */
@TestPropertySource(properties = {
        "quvi.query-guard.enabled=true",
        "quvi.query-guard.execute.timeout-ms=30000",
        TestDatabases.OWN + "yaja-sql-lifecycle" + TestDatabases.OPTIONS
})
class QueryGuardSummaryCutoffIntegrationTest extends BaseIntegrationTest {

    private static final long CONN_ID = 9_177L;
    private static final int TTL_DAYS = 30;
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 3, 10, 9, 0, 0);

    @Autowired private QueryGuardSqlQueryService queryService;
    @Autowired private QueryGuardSqlRepository sqlRepository;
    @Autowired private QueryGuardExecutionRepository executionRepository;

    private QueryGuardSql row(String hash, QueryGuardSqlState state, LocalDateTime stateChangedAt) {
        return sqlRepository.save(QueryGuardSql.builder()
                .dbConnectionId(CONN_ID).sqlHash(hash).state(state)
                .stateChangedAt(stateChangedAt).createdAt(stateChangedAt).build());
    }

    private void nightly(QueryGuardSql row, LocalDateTime at) {
        executionRepository.save(QueryGuardExecution.builder()
                .sqlId(row.getId()).observedAt(at).source(QueryGuardExecutionSource.NIGHTLY).executionTimeMs(10L)
                .timedOut(false).capped(false).build());
    }

    @Test
    @DisplayName("정확히 12시간 전 후보·1시간 전 대기·유효기간 일수 전 야간 실측은 각 집계의 경계 밖이다")
    void boundaryRowsAreExcluded() {
        row("h-sum-cand-edge", QueryGuardSqlState.CANDIDATE, NOW.minusHours(12));
        row("h-sum-cand-in", QueryGuardSqlState.CANDIDATE, NOW.minusHours(12).plusSeconds(1));
        row("h-sum-pend-edge", QueryGuardSqlState.PENDING, NOW.minusHours(1));
        row("h-sum-pend-out", QueryGuardSqlState.PENDING, NOW.minusHours(1).minusSeconds(1));
        nightly(row("h-sum-safe-edge", QueryGuardSqlState.SAFE, NOW.minusDays(60)), NOW.minusDays(TTL_DAYS));
        nightly(row("h-sum-safe-old", QueryGuardSqlState.SAFE, NOW.minusDays(60)),
                NOW.minusDays(TTL_DAYS).minusSeconds(1));

        Map<String, Object> summary = queryService.summary(CONN_ID, 1, 0.9, TTL_DAYS, NOW);

        assertThat(summary.get("candidateCount")).isEqualTo(2L);
        assertThat(summary.get("candidateRecent12hCount")).isEqualTo(1L);
        assertThat(summary.get("pendingCount")).isEqualTo(2L);
        assertThat(summary.get("pendingStale1hCount")).isEqualTo(1L);
        assertThat(summary.get("safeCount")).isEqualTo(2L);
        assertThat(summary.get("safeStaleCount")).isEqualTo(1L);
    }
}
