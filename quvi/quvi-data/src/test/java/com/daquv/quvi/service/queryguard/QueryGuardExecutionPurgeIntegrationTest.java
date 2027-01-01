package com.daquv.quvi.service.queryguard;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.QueryGuardExecution;
import com.daquv.quvi.entity.QueryGuardExecutionSource;
import com.daquv.quvi.entity.QueryGuardSql;
import com.daquv.quvi.entity.QueryGuardSqlState;
import com.daquv.quvi.entity.QueryGuardVerdict;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.repository.QueryGuardExecutionRepository;
import com.daquv.quvi.repository.QueryGuardSqlRepository;
import com.daquv.quvi.repository.QueryGuardVerdictRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 야간 purge 는 보존 기간이 지난 관측이라도 그 (SQL, 출처)의 마지막 관측이면 남기고, 더 새로운
 * 관측이 있는 것만 지운다. 한 조각보다 많이 밀려 있어도 조각을 이어 모두 지운다.
 *
 * <p>H2 실 DB 위에서 {@code QueryGuardSqlLifecycleService.purgeExpiredEvents} 를 돌린다.</p>
 *
 * Rule: YJ-Q031
 */
@TestPropertySource(properties = {
        "quvi.query-guard.enabled=true",
        "quvi.query-guard.execute.timeout-ms=30000",
        TestDatabases.OWN + "yaja-sql-lifecycle" + TestDatabases.OPTIONS
})
class QueryGuardExecutionPurgeIntegrationTest extends BaseIntegrationTest {

    private static final long CONN_ID = 9_141L;

    @Autowired private QueryGuardSqlLifecycleService lifecycle;
    @Autowired private QueryGuardSqlRepository sqlRepository;
    @Autowired private QueryGuardExecutionRepository executionRepository;
    @Autowired private QueryGuardVerdictRepository verdictRepository;

    private QueryGuardSql safeRow(String hash) {
        LocalDateTime now = LocalDateTime.now();
        return sqlRepository.save(QueryGuardSql.builder()
                .dbConnectionId(CONN_ID).sqlHash(hash).state(QueryGuardSqlState.SAFE)
                .stateChangedAt(now).createdAt(now).build());
    }

    private long execution(QueryGuardSql row, QueryGuardExecutionSource source, LocalDateTime at) {
        return executionRepository.save(QueryGuardExecution.builder()
                .sqlId(row.getId()).observedAt(at).source(source).executionTimeMs(10L)
                .timedOut(false).capped(false).build()).getId();
    }

    @Test
    @DisplayName("보존 기간이 지난 관측은 더 새로운 관측이 있을 때만 지워지고, (SQL, 출처)의 마지막 관측은 나이와 무관하게 남는다")
    void purgeKeepsLatestObservationPerSqlAndSource() {
        LocalDateTime now = LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS);
        QueryGuardSql a = safeRow("h-purge-a");
        QueryGuardSql b = safeRow("h-purge-b");

        long aNightlyOldest = execution(a, QueryGuardExecutionSource.NIGHTLY, now.minusDays(400));
        long aNightlyLast = execution(a, QueryGuardExecutionSource.NIGHTLY, now.minusDays(300));
        long aLiveOnly = execution(a, QueryGuardExecutionSource.LIVE, now.minusDays(500));
        long bNightlyOld = execution(b, QueryGuardExecutionSource.NIGHTLY, now.minusDays(400));
        long bNightlyRecentOld = execution(b, QueryGuardExecutionSource.NIGHTLY, now.minusDays(2));
        long bNightlyLast = execution(b, QueryGuardExecutionSource.NIGHTLY, now.minusDays(1));

        lifecycle.purgeExpiredEvents();

        List<Long> remaining = executionRepository.findIdsBySqlIdIn(List.of(a.getId(), b.getId()));
        assertThat(remaining).containsExactlyInAnyOrder(aNightlyLast, aLiveOnly, bNightlyRecentOld, bNightlyLast);
        assertThat(remaining).doesNotContain(aNightlyOldest, bNightlyOld);
    }

    @Test
    @DisplayName("한 조각(500행)보다 많은 만료 판정·관측도 조각을 이어 모두 지우고, 보존 기간 안의 것은 남긴다")
    void purgeContinuesAcrossSlices() {
        LocalDateTime now = LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS);
        QueryGuardSql row = safeRow("h-purge-slices");
        int expired = 1_230;

        verdictRepository.saveAll(IntStream.range(0, expired + 1)
                .mapToObj(i -> QueryGuardVerdict.builder().sqlId(row.getId()).verdict("PASS")
                        .judgedAt(i == expired ? now : now.minusDays(4_000)).build())
                .toList());
        executionRepository.saveAll(IntStream.range(0, expired)
                .mapToObj(i -> QueryGuardExecution.builder().sqlId(row.getId())
                        .observedAt(now.minusDays(4_000).plusSeconds(i)).source(QueryGuardExecutionSource.NIGHTLY)
                        .executionTimeMs(10L).timedOut(false).capped(false).build())
                .toList());

        Map<String, Object> result = lifecycle.purgeExpiredEvents();

        assertThat(result.get("verdictsDeleted")).isEqualTo(expired);
        assertThat(verdictRepository.findIdsBySqlIdIn(List.of(row.getId()))).hasSize(1);
        // 마지막 관측 1건은 나이와 무관하게 남는다.
        assertThat(result.get("executionsDeleted")).isEqualTo(expired - 1);
        assertThat(executionRepository.findIdsBySqlIdIn(List.of(row.getId()))).hasSize(1);
    }
}
