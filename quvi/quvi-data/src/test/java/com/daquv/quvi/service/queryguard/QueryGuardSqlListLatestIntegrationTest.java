package com.daquv.quvi.service.queryguard;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.entity.QueryGuardExecution;
import com.daquv.quvi.entity.QueryGuardExecutionSource;
import com.daquv.quvi.entity.QueryGuardSql;
import com.daquv.quvi.entity.QueryGuardSqlState;
import com.daquv.quvi.entity.QueryGuardVerdict;
import com.daquv.quvi.repository.QueryGuardExecutionRepository;
import com.daquv.quvi.repository.QueryGuardSqlRepository;
import com.daquv.quvi.repository.QueryGuardVerdictRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.test.context.TestPropertySource;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — Query Guard SQL 목록의 행마다 그 SQL 의 최신 판정·최신 실측(출처 무관)·최신 NIGHTLY
 * 실측이 실리고, 다른 SQL 의 이력과 섞이지 않으며, 같은 시각 사건이 둘이어도 행은 하나다. 판정 로그도 주어진
 * DB Source 들의 SQL 판정만 내고, 판정 filter 를 걸어도 그 범위를 벗어나지 않는다.
 *
 * <p>H2 실 DB 위에서 sqlId 별 최신만 고르는 상관 MAX 질의와 판정 로그의 DB Source 부분 질의를 돌린다.</p>
 */
@TestPropertySource(properties = {
        "quvi.query-guard.enabled=true",
        "quvi.query-guard.execute.timeout-ms=30000",
        TestDatabases.OWN + "yaja-sql-lifecycle" + TestDatabases.OPTIONS
})
class QueryGuardSqlListLatestIntegrationTest extends BaseIntegrationTest {

    private static final long CONN_ID = 9_131L;
    private static final long OTHER_CONN_ID = 9_132L;

    @Autowired private QueryGuardSqlQueryService queryService;
    @Autowired private QueryGuardSqlRepository sqlRepository;
    @Autowired private QueryGuardVerdictRepository verdictRepository;
    @Autowired private QueryGuardExecutionRepository executionRepository;

    private QueryGuardSql safeRow(String hash) {
        return safeRow(CONN_ID, hash);
    }

    private QueryGuardSql safeRow(long dbConnectionId, String hash) {
        LocalDateTime now = LocalDateTime.now();
        return sqlRepository.save(QueryGuardSql.builder()
                .dbConnectionId(dbConnectionId).sqlHash(hash).state(QueryGuardSqlState.SAFE)
                .stateChangedAt(now).createdAt(now).build());
    }

    private QueryGuardVerdict verdict(QueryGuardSql row, double topScore, LocalDateTime at) {
        return verdictRepository.save(QueryGuardVerdict.builder()
                .sqlId(row.getId()).judgedAt(at).verdict(QueryGuardSqlLifecycleService.VERDICT_BLOCK)
                .topScore(topScore).appliedThreshold(0.8).build());
    }

    private void execution(QueryGuardSql row, QueryGuardExecutionSource source, long ms, LocalDateTime at) {
        executionRepository.save(QueryGuardExecution.builder()
                .sqlId(row.getId()).observedAt(at).source(source).executionTimeMs(ms)
                .timedOut(false).capped(false).build());
    }

    @Test
    @DisplayName("목록 행마다 그 SQL 의 최신 판정·최신 실측·최신 NIGHTLY 실측이 실리고, 같은 시각 사건은 행 하나로 접힌다")
    void listRowsCarryLatestEventsPerSql() {
        LocalDateTime t0 = LocalDateTime.now().minusDays(5).truncatedTo(ChronoUnit.SECONDS);
        QueryGuardSql a = safeRow("h-list-a");
        verdict(a, 0.10, t0);
        verdict(a, 0.30, t0.plusHours(2));
        verdict(a, 0.20, t0.plusHours(1));
        execution(a, QueryGuardExecutionSource.NIGHTLY, 100L, t0);
        execution(a, QueryGuardExecutionSource.NIGHTLY, 110L, t0.plusDays(1));
        execution(a, QueryGuardExecutionSource.LIVE, 900L, t0.plusDays(2));

        QueryGuardSql b = safeRow("h-list-b");
        verdict(b, 0.40, t0.plusDays(3));
        QueryGuardVerdict tieLater = verdict(b, 0.50, t0.plusDays(3)); // 같은 시각 — id 큰 쪽
        execution(b, QueryGuardExecutionSource.LIVE, 50L, t0.plusDays(3));
        execution(b, QueryGuardExecutionSource.LIVE, 60L, t0.plusDays(3));

        QueryGuardSql c = safeRow("h-list-c"); // 이력 없음
        sqlRepository.flush();

        Map<Object, Map<String, Object>> rows = queryService
                .listByState(List.of(CONN_ID), QueryGuardSqlState.SAFE, PageRequest.of(0, 10)).getContent().stream()
                .collect(Collectors.toMap(r -> r.get("id"), Function.identity()));
        assertThat(rows).containsOnlyKeys(a.getId(), b.getId(), c.getId());

        Map<String, Object> ra = rows.get(a.getId());
        assertThat(ra.get("topScore")).isEqualTo(0.30);
        assertThat(ra.get("lastVerdictAt")).isEqualTo(t0.plusHours(2));
        assertThat(ra.get("lastVerifiedAt")).isEqualTo(t0.plusDays(1));
        assertThat(ra.get("lastExecutionTimeMs")).isEqualTo(900L);
        assertThat(ra.get("lastExecutionSource")).isEqualTo(QueryGuardExecutionSource.LIVE);
        assertThat(ra.get("blockCount")).isEqualTo(3L);

        Map<String, Object> rb = rows.get(b.getId());
        assertThat(rb.get("topScore")).isEqualTo(tieLater.getTopScore());
        assertThat(rb.get("lastVerifiedAt")).isNull();
        assertThat(rb.get("lastExecutionTimeMs")).isEqualTo(60L);

        Map<String, Object> rc = rows.get(c.getId());
        assertThat(rc.get("topScore")).isNull();
        assertThat(rc.get("lastExecutionTimeMs")).isNull();
        assertThat(rc.get("verifiedStale")).isEqualTo(true);
    }

    @Test
    @DisplayName("판정 로그는 주어진 DB Source 의 SQL 판정만 내고, 판정 filter·건수도 그 범위 안에서 센다")
    void verdictLogReadsOnlyTheGivenDbSources() {
        LocalDateTime t0 = LocalDateTime.now().minusDays(1).truncatedTo(ChronoUnit.SECONDS);
        QueryGuardSql own = safeRow("h-log-own");
        QueryGuardSql other = safeRow(OTHER_CONN_ID, "h-log-other");
        QueryGuardVerdict ownBlock = verdict(own, 0.10, t0);
        QueryGuardVerdict ownPass = verdictRepository.save(QueryGuardVerdict.builder()
                .sqlId(own.getId()).judgedAt(t0.plusMinutes(1))
                .verdict(QueryGuardSqlLifecycleService.VERDICT_PASS).build());
        verdict(other, 0.20, t0.plusMinutes(2));
        verdictRepository.flush();

        PageRequest page = PageRequest.of(0, 10, Sort.by(Sort.Direction.DESC, "judgedAt", "id"));
        Page<QueryGuardVerdict> all = queryService.listVerdicts(List.of(CONN_ID), null, page);
        assertThat(all.getContent()).extracting(QueryGuardVerdict::getId)
                .containsExactly(ownPass.getId(), ownBlock.getId());
        assertThat(all.getTotalElements()).isEqualTo(2L);

        Page<QueryGuardVerdict> blocks = queryService.listVerdicts(
                List.of(CONN_ID), QueryGuardSqlLifecycleService.VERDICT_BLOCK, page);
        assertThat(blocks.getContent()).extracting(QueryGuardVerdict::getId).containsExactly(ownBlock.getId());
        assertThat(blocks.getTotalElements()).isEqualTo(1L);

        assertThat(queryService.listVerdicts(List.of(), null, page).getTotalElements()).isZero();
    }
}
