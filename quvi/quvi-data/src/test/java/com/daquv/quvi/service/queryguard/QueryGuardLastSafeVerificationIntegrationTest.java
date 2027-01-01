package com.daquv.quvi.service.queryguard;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.TestPropertySource;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.QueryGuardExecution;
import com.daquv.quvi.entity.QueryGuardExecutionSource;
import com.daquv.quvi.entity.QueryGuardSql;
import com.daquv.quvi.entity.QueryGuardSqlState;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.repository.QueryGuardExecutionRepository;
import com.daquv.quvi.repository.QueryGuardSqlRepository;

/**
 * Purpose: invariant — SAFE 항목의 마지막 안전 검증 시각은 안전 라벨이 난 야간 실측에서만 나온다. timeout 으로 끝난
 * 야간 실측은 검증이 아니어서, 그 뒤 운영자가 다시 등록한 항목은 재검증 표본에서 미검증으로 앞에 서고, 개요의 시효
 * 초과 수와 목록의 검증 시각에도 검증된 것으로 잡히지 않는다. 개요는 그런 항목을 유효기간이 지난 항목과 나눠 센다.
 *
 * <p>H2 실 DB 위에서 정렬·집계 질의를 돌린다 — 라벨 술어가 JPQL 안에 있어 mock 으로는 잠글 수 없다.</p>
 *
 * Rule: YJ-Q019
 */
@TestPropertySource(properties = {
        "quvi.query-guard.enabled=true",
        "quvi.query-guard.execute.timeout-ms=30000",
        TestDatabases.OWN + "yaja-sql-lifecycle" + TestDatabases.OPTIONS
})
class QueryGuardLastSafeVerificationIntegrationTest extends BaseIntegrationTest {

    private static final long CONN_ID = 9_191L;
    private static final int TTL_DAYS = 30;

    @Autowired private QueryGuardSqlLifecycleService lifecycle;
    @Autowired private QueryGuardSqlQueryService queryService;
    @Autowired private QueryGuardSqlRepository sqlRepository;
    @Autowired private QueryGuardExecutionRepository executionRepository;

    private QueryGuardSql safeRow(String hash) {
        LocalDateTime now = LocalDateTime.now();
        return sqlRepository.save(QueryGuardSql.builder()
                .dbConnectionId(CONN_ID).sqlHash(hash).state(QueryGuardSqlState.SAFE)
                .stateChangedAt(now).createdAt(now).build());
    }

    private void nightly(QueryGuardSql row, LocalDateTime at, long ms, boolean capped) {
        executionRepository.save(QueryGuardExecution.builder()
                .sqlId(row.getId()).observedAt(at).source(QueryGuardExecutionSource.NIGHTLY)
                .executionTimeMs(ms).timedOut(capped).capped(capped).build());
    }

    @Test
    @DisplayName("야간 실측이 timeout 뿐인 SAFE 항목은 오래전에 안전 검증된 항목보다 먼저 재검증된다")
    void registeredOverTimeoutIsRevalidatedFirst() {
        LocalDateTime now = LocalDateTime.now();
        QueryGuardSql verifiedLongAgo = safeRow("h-lsv-old");
        nightly(verifiedLongAgo, now.minusDays(40), 10L, false);
        QueryGuardSql registeredOverCapped = safeRow("h-lsv-capped");
        nightly(registeredOverCapped, now.minusHours(1), 30_000L, true);
        QueryGuardSql registeredOverSlow = safeRow("h-lsv-slow");
        nightly(registeredOverSlow, now.minusHours(1), 45_000L, false);
        sqlRepository.flush();

        List<Long> order = lifecycle.revalidationSample(CONN_ID, 3).stream().map(QueryGuardSql::getId).toList();

        assertThat(order).containsExactly(registeredOverCapped.getId(), registeredOverSlow.getId(),
                verifiedLongAgo.getId());
    }

    @Test
    @DisplayName("최근 야간 실측이 timeout 이면 개요는 그 항목을 시효 초과로 세고, 목록은 그 앞의 안전 실측을 검증 시각으로 낸다")
    void timeoutRunIsNotAVerification() {
        LocalDateTime now = LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS);
        QueryGuardSql fresh = safeRow("h-lsv-fresh");
        nightly(fresh, now.minusDays(1), 10L, false);
        QueryGuardSql registeredOverTimeout = safeRow("h-lsv-retimeout");
        nightly(registeredOverTimeout, now.minusDays(40), 10L, false);
        nightly(registeredOverTimeout, now.minusDays(1), 30_000L, true);
        sqlRepository.flush();

        Map<String, Object> summary = queryService.summary(CONN_ID, 1, 0.9, TTL_DAYS, now);
        assertThat(summary.get("safeStaleCount")).isEqualTo(1L);

        Map<String, Object> row = queryService
                .listByState(List.of(CONN_ID), QueryGuardSqlState.SAFE, PageRequest.of(0, 10)).getContent().stream()
                .filter(r -> registeredOverTimeout.getId().equals(r.get("id"))).findFirst().orElseThrow();
        assertThat(row.get("lastVerifiedAt")).isEqualTo(now.minusDays(40));
        assertThat(row.get("verifiedStale")).isEqualTo(true);
        assertThat(queryService.detail(registeredOverTimeout.getId()).get("lastVerifiedAt"))
                .isEqualTo(now.minusDays(40));
    }

    // 개요의 두 건수는 목록의 두 표시와 같은 행을 센다 — 검증 시각이 없는 행(검증 없음)과 있지만 지난 행(만료).
    @Test
    @DisplayName("개요는 안전 검증이 한 번도 없는 항목과 유효기간이 지난 항목을 나눠 세고, 그 갈림은 목록의 검증 시각과 같다")
    void neverVerifiedIsCountedApartFromExpired() {
        LocalDateTime now = LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS);
        safeRow("h-lsv-new");
        QueryGuardSql liveOnly = safeRow("h-lsv-live");
        executionRepository.save(QueryGuardExecution.builder()
                .sqlId(liveOnly.getId()).observedAt(now.minusDays(1)).source(QueryGuardExecutionSource.LIVE)
                .executionTimeMs(10L).timedOut(false).capped(false).build());
        nightly(safeRow("h-lsv-only-capped"), now.minusDays(1), 30_000L, true);
        nightly(safeRow("h-lsv-only-slow"), now.minusDays(1), 45_000L, false);
        nightly(safeRow("h-lsv-expired"), now.minusDays(40), 10L, false);
        nightly(safeRow("h-lsv-valid"), now.minusDays(1), 10L, false);
        sqlRepository.flush();

        Map<String, Object> summary = queryService.summary(CONN_ID, 1, 0.9, TTL_DAYS, now);
        assertThat(summary.get("safeStaleCount")).isEqualTo(5L);
        assertThat(summary.get("safeNeverVerifiedCount")).isEqualTo(4L);
        assertThat(summary.get("safeExpiredCount")).isEqualTo(1L);

        List<Map<String, Object>> rows = queryService
                .listByState(List.of(CONN_ID), QueryGuardSqlState.SAFE, PageRequest.of(0, 10)).getContent();
        assertThat(rows.stream().filter(r -> r.get("lastVerifiedAt") == null)).hasSize(4);
        assertThat(rows.stream().filter(r -> r.get("lastVerifiedAt") != null
                && Boolean.TRUE.equals(r.get("verifiedStale")))).hasSize(1);
    }
}
