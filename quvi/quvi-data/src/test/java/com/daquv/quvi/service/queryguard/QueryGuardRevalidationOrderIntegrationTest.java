package com.daquv.quvi.service.queryguard;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.TestPropertySource;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.QueryGuardExecution;
import com.daquv.quvi.entity.QueryGuardExecutionSource;
import com.daquv.quvi.entity.QueryGuardSql;
import com.daquv.quvi.entity.QueryGuardSqlState;
import com.daquv.quvi.repository.QueryGuardExecutionRepository;
import com.daquv.quvi.repository.QueryGuardSqlRepository;

/**
 * Purpose: invariant — 재검증 표본에서 실측 없이 끝난 시도도 그 항목을 순서 뒤로 보낸다. 실측이 안 나오는 항목이
 * 예산을 채워도 뒤의 항목이 차례를 받는다.
 *
 * <p>H2 실 DB 위에서 정렬 질의를 돌린다 — 미검증 우선·id 순 안정성도 함께 지킨다.</p>
 *
 * Rule: YJ-Q032
 */
@TestPropertySource(properties = {
        "quvi.query-guard.enabled=true",
        "quvi.query-guard.execute.timeout-ms=30000",
        TestDatabases.OWN + "yaja-sql-lifecycle" + TestDatabases.OPTIONS
})
class QueryGuardRevalidationOrderIntegrationTest extends BaseIntegrationTest {

    private static final long CONN_ID = 9_121L;

    @Autowired private QueryGuardSqlLifecycleService lifecycle;
    @Autowired private QueryGuardSqlRepository sqlRepository;
    @Autowired private QueryGuardExecutionRepository executionRepository;

    private QueryGuardSql safeRow(String sql) {
        LocalDateTime now = LocalDateTime.now();
        return sqlRepository.save(QueryGuardSql.builder()
                .dbConnectionId(CONN_ID).sqlHash(QueryGuardSqlLifecycleService.sqlHash(sql, DbType.POSTGRESQL.toDialect()))
                .state(QueryGuardSqlState.SAFE).stateChangedAt(now).createdAt(now).build());
    }

    private void nightly(QueryGuardSql row, LocalDateTime at) {
        executionRepository.save(QueryGuardExecution.builder()
                .sqlId(row.getId()).observedAt(at).source(QueryGuardExecutionSource.NIGHTLY)
                .executionTimeMs(10L).timedOut(false).capped(false).build());
    }

    private void attempted(QueryGuardSql row, LocalDateTime at) {
        sqlRepository.markRevalidationAttempted(row.getId(), at);
    }

    private List<Long> order(int budget) {
        sqlRepository.flush();
        return lifecycle.revalidationSample(CONN_ID, budget).stream().map(QueryGuardSql::getId).toList();
    }

    @Test
    @DisplayName("실측 없이 시도된 미검증 항목은 아직 시도 안 된 미검증 항목 뒤로 물러난다")
    void attemptedUnverifiedMovesBehindUntried() {
        QueryGuardSql unmeasurable = safeRow("SELECT 1 FROM a");
        QueryGuardSql untriedLater = safeRow("SELECT 1 FROM b");
        QueryGuardSql untriedLast = safeRow("SELECT 1 FROM c");
        assertThat(order(1)).containsExactly(unmeasurable.getId());

        attempted(unmeasurable, LocalDateTime.now());

        assertThat(order(2)).containsExactly(untriedLater.getId(), untriedLast.getId());
    }

    @Test
    @DisplayName("시도 시각이 마지막 야간 실측보다 늦은 항목만 시도 시각으로 정렬되고, 옛 시도는 새 실측을 가리지 않는다")
    void attemptCountsOnlyWhenLaterThanLastMeasurement() {
        LocalDateTime now = LocalDateTime.now();
        QueryGuardSql failedRecently = safeRow("SELECT 1 FROM d");
        nightly(failedRecently, now.minusDays(10));
        attempted(failedRecently, now.minusDays(1));
        QueryGuardSql measuredAfterOldAttempt = safeRow("SELECT 1 FROM e");
        attempted(measuredAfterOldAttempt, now.minusDays(20));
        nightly(measuredAfterOldAttempt, now.minusDays(5));
        QueryGuardSql measuredLongAgo = safeRow("SELECT 1 FROM f");
        nightly(measuredLongAgo, now.minusDays(30));

        assertThat(order(3)).containsExactly(measuredLongAgo.getId(), measuredAfterOldAttempt.getId(),
                failedRecently.getId());
    }

    @Test
    @DisplayName("시도 기록은 마지막 야간 실측을 바꾸지 않아 미검증·시효 판정은 그대로다")
    void attemptIsNotAVerification() {
        QueryGuardSql row = safeRow("SELECT 1 FROM g");
        attempted(row, LocalDateTime.now());

        assertThat(sqlRepository.countStaleSafe(CONN_ID, LocalDateTime.now().minusDays(1), 30_000L)).isEqualTo(1);
    }
}
