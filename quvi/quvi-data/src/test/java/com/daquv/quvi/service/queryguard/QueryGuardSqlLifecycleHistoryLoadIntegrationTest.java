package com.daquv.quvi.service.queryguard;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.QueryGuardExecutionRepository;
import com.daquv.quvi.repository.QueryGuardSqlRepository;
import com.daquv.quvi.repository.QueryGuardStateChangeRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.queryguard.gate.similarity.SafePoolEntry;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.QueryGuardExecution;
import com.daquv.quvi.entity.QueryGuardExecutionSource;
import com.daquv.quvi.entity.QueryGuardSql;
import com.daquv.quvi.entity.QueryGuardStateChange;
import com.daquv.quvi.entity.QueryGuardStateChangeReason;
import com.daquv.quvi.entity.QueryGuardSqlState;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import com.daquv.quvi.fixture.TestDatabases;

/**
 * Purpose: invariant — 판정측 pool 로 나가는 이력은 SAFE 전량 + <b>느린 증거인</b> BLOCKED 행이고, 각 행에는
 * 최신 실측만 실리며, 실측이 없는 SAFE 행에는 측정을 지어내지 않는다.
 *
 * <p>BLOCKED 가 느린 증거가 되는 길은 둘이다: timeout 실측이 붙었거나, 운영자가 직접 내렸거나. 후자는
 * 실측 없이 실리되 소요는 <b>적재 시점에 캡으로 파생</b>하고 관측으로 저장하지 않는다. 실측도 선언도 없는
 * BLOCKED(유사도로만 막힌 행)는 느린 증거가 아니라 빠른 pool 의 희석이므로 싣지 않는다.</p>
 *
 * <p>실리는 safe/timeout 은 측정 당시 저장된 라벨이 아니라 실행시간과 <b>지금</b> 임계로 파생한다 — 임계를 바꾸면
 * 다음 적재부터 판정이 새 임계를 쓴다. 캡에 막힌 관측(capped)은 그 소요가 끝난 시간이 아니므로 임계를 올려도
 * timeout 으로 남고, 끊겼는지 모르는 옛 관측(capped 없음)은 저장된 timeout 을 지킨다.</p>
 *
 * <p>H2 실 DB 위에서 {@code QueryGuardSqlLifecycleService.loadSafeEntries} 를 돌린다 — 배치 실측·전이 조회와
 * text_store 결합이 함께 지나간다.</p>
 *
 * Rule: YJ-Q014, YJ-Q038, YJ-Q039, YJ-Q043
 */
@TestPropertySource(properties = {
        "quvi.query-guard.enabled=true",
        "quvi.query-guard.execute.timeout-ms=30000",
        TestDatabases.OWN + "yaja-sql-lifecycle" + TestDatabases.OPTIONS
})
class QueryGuardSqlLifecycleHistoryLoadIntegrationTest extends BaseIntegrationTest {

    private static final long CONN_ID = 9_101L;

    @Autowired private QueryGuardSqlLifecycleService lifecycle;
    @Autowired private QueryGuardSqlRepository sqlRepository;
    @Autowired private QueryGuardExecutionRepository executionRepository;
    @Autowired private QueryGuardStateChangeRepository stateChangeRepository;
    @Autowired private TextStoreService textStoreService;

    private QueryGuardSql row(QueryGuardSqlState state, String sql) {
        LocalDateTime now = LocalDateTime.now();
        QueryGuardSql saved = sqlRepository.save(QueryGuardSql.builder()
                .dbConnectionId(CONN_ID).sqlHash(QueryGuardSqlLifecycleService.sqlHash(sql, DbType.POSTGRESQL.toDialect())).state(state)
                .stateChangedAt(now).createdAt(now).build());
        textStoreService.write(TextStoreEntityType.YAJA_SQL, String.valueOf(saved.getId()),
                QueryGuardSqlLifecycleService.FIELD_SQL, sql);
        return saved;
    }

    private void execution(QueryGuardSql row, QueryGuardExecutionSource source, Long ms, boolean timedOut, LocalDateTime at) {
        execution(row, source, ms, timedOut, null, at);
    }

    private void execution(QueryGuardSql row, QueryGuardExecutionSource source, Long ms, boolean timedOut, Boolean capped,
                           LocalDateTime at) {
        executionRepository.save(QueryGuardExecution.builder()
                .sqlId(row.getId()).observedAt(at).source(source).executionTimeMs(ms).timedOut(timedOut)
                .capped(capped).build());
    }

    /** 운영자 강등 흔적 — {@code demoteSafe} 가 남기는 전이 그대로(SAFE → BLOCKED, HUMAN_DECLARE_SLOW). */
    private void demotedByOperator(QueryGuardSql row, LocalDateTime at) {
        stateChange(row, QueryGuardSqlState.SAFE, QueryGuardSqlState.BLOCKED, QueryGuardStateChangeReason.HUMAN_DECLARE_SLOW, at);
    }

    private void stateChange(QueryGuardSql row, QueryGuardSqlState from, QueryGuardSqlState to, QueryGuardStateChangeReason reason,
                             LocalDateTime at) {
        stateChangeRepository.save(QueryGuardStateChange.builder()
                .sqlId(row.getId()).changedAt(at).fromState(from).toState(to).reason(reason).build());
    }

    @Test
    @DisplayName("SAFE 는 전량(실측 유무 무관), BLOCKED 는 timeout 실측이 있는 행만 — 각각 최신 실측을 달고 나간다 (강등 선언 없는 경우)")
    void loadSafeEntries_returnsHistoryWithLatestMeasurement() {
        LocalDateTime t0 = LocalDateTime.of(2026, 8, 1, 3, 0);
        QueryGuardSql safeMeasured = row(QueryGuardSqlState.SAFE, "SELECT a FROM t1 WHERE x = 1");
        execution(safeMeasured, QueryGuardExecutionSource.NIGHTLY, 900L, false, t0);
        execution(safeMeasured, QueryGuardExecutionSource.LIVE, 1500L, false, t0.plusDays(1)); // 최신 — 이것이 실린다
        QueryGuardSql safeUnmeasured = row(QueryGuardSqlState.SAFE, "SELECT b FROM t2 WHERE y = 2");
        QueryGuardSql blockedTimedOut = row(QueryGuardSqlState.BLOCKED, "SELECT c FROM t3 JOIN t4 ON t3.k = t4.k");
        execution(blockedTimedOut, QueryGuardExecutionSource.LIVE, 30_000L, true, t0);
        QueryGuardSql blockedNoExecution = row(QueryGuardSqlState.BLOCKED, "SELECT d FROM t5 WHERE z = 5");
        QueryGuardSql blockedFastExecution = row(QueryGuardSqlState.BLOCKED, "SELECT e FROM t6 WHERE w = 6");
        execution(blockedFastExecution, QueryGuardExecutionSource.LIVE, 200L, false, t0);
        // 다른 연결의 SAFE 는 섞이지 않는다.
        QueryGuardSql other = sqlRepository.save(QueryGuardSql.builder().dbConnectionId(CONN_ID + 1)
                .sqlHash("h-other").state(QueryGuardSqlState.SAFE).stateChangedAt(t0).createdAt(t0).build());
        textStoreService.write(TextStoreEntityType.YAJA_SQL, String.valueOf(other.getId()),
                QueryGuardSqlLifecycleService.FIELD_SQL, "SELECT 1 FROM dual");

        List<SafePoolEntry> entries = lifecycle.loadSafeEntries(CONN_ID);

        Map<Long, SafePoolEntry> byId = entries.stream()
                .collect(Collectors.toMap(SafePoolEntry::sqlId, Function.identity()));
        assertThat(byId.keySet()).containsExactlyInAnyOrder(
                safeMeasured.getId(), safeUnmeasured.getId(), blockedTimedOut.getId());

        SafePoolEntry m = byId.get(safeMeasured.getId());
        assertThat(m.physicalSql()).isEqualTo("SELECT a FROM t1 WHERE x = 1");
        assertThat(m.hasMeasurement()).isTrue();
        assertThat(m.executionTimeMs()).isEqualTo(1500L);
        assertThat(m.timedOut()).isFalse();

        SafePoolEntry u = byId.get(safeUnmeasured.getId());
        assertThat(u.hasMeasurement()).isFalse();
        assertThat(u.executionTimeMs()).isNull();
        assertThat(u.timedOut()).isNull();

        SafePoolEntry b = byId.get(blockedTimedOut.getId());
        assertThat(b.hasMeasurement()).isTrue();
        assertThat(b.executionTimeMs()).isEqualTo(30_000L);
        assertThat(b.timedOut()).isTrue();

        assertThat(byId).doesNotContainKeys(blockedNoExecution.getId(), blockedFastExecution.getId(), other.getId());
    }

    @Test
    @DisplayName("최신 실측 조회는 이력이 쌓여도 sqlId 당 최신 시각의 관측만 읽는다 — 출처 무관")
    void findLatestBySqlIdIn_readsOnlyTheLatestObservationPerSql() {
        LocalDateTime t0 = LocalDateTime.of(2026, 8, 1, 3, 0);
        QueryGuardSql repeated = row(QueryGuardSqlState.SAFE, "SELECT f FROM t7 WHERE v = 7");
        for (int i = 0; i < 50; i++) {
            execution(repeated, QueryGuardExecutionSource.LIVE, 100L + i, false, t0.plusMinutes(i));
        }
        execution(repeated, QueryGuardExecutionSource.NIGHTLY, 700L, false, t0.plusDays(1)); // 최신
        QueryGuardSql single = row(QueryGuardSqlState.SAFE, "SELECT g FROM t8 WHERE u = 8");
        execution(single, QueryGuardExecutionSource.LIVE, 300L, false, t0);
        executionRepository.flush();

        List<QueryGuardExecution> latest = executionRepository.findLatestBySqlIdIn(
                List.of(repeated.getId(), single.getId()));

        assertThat(latest).extracting(QueryGuardExecution::getSqlId, QueryGuardExecution::getExecutionTimeMs)
                .containsExactlyInAnyOrder(
                        tuple(repeated.getId(), 700L),
                        tuple(single.getId(), 300L));
    }

    @Test
    @DisplayName("운영자가 직접 내린 BLOCKED 는 실측 없이도 느린 증거 — 소요는 캡으로 파생해 싣고 관측으로 저장하지 않는다")
    void loadSafeEntries_operatorDemotedCountsAsSlowEvidenceWithoutMeasurement() {
        LocalDateTime t0 = LocalDateTime.of(2026, 8, 20, 9, 21);
        // timeout 을 확신하고 내린 행 — 다시 재라고 하면 그 확신을 확인하려고 고객 DB 를 한 번 더 때린다.
        QueryGuardSql demoted = row(QueryGuardSqlState.BLOCKED, "SELECT * FROM big1 CROSS JOIN big2");
        demotedByOperator(demoted, t0);
        // 한 번 빠르게 측정된 적 있어도 강등이 더 나중의 판단이라 선언이 실린다.
        QueryGuardSql demotedAfterFastRun = row(QueryGuardSqlState.BLOCKED, "SELECT * FROM big3 CROSS JOIN big4");
        execution(demotedAfterFastRun, QueryGuardExecutionSource.NIGHTLY, 200L, false, t0.minusDays(1));
        demotedByOperator(demotedAfterFastRun, t0);
        // 게이트가 유사도로만 막은 행은 그대로 제외 — 선언도 실측도 없다.
        QueryGuardSql gateBlocked = row(QueryGuardSqlState.BLOCKED, "SELECT f FROM t7 WHERE v = 7");

        Map<Long, SafePoolEntry> byId = lifecycle.loadSafeEntries(CONN_ID).stream()
                .collect(Collectors.toMap(SafePoolEntry::sqlId, Function.identity()));

        assertThat(byId.keySet()).containsExactlyInAnyOrder(demoted.getId(), demotedAfterFastRun.getId());
        assertThat(byId.get(demoted.getId()).timedOut()).isTrue();
        assertThat(byId.get(demoted.getId()).executionTimeMs()).isEqualTo(30_000L);
        assertThat(byId.get(demotedAfterFastRun.getId()).timedOut()).isTrue();
        assertThat(byId.get(demotedAfterFastRun.getId()).executionTimeMs()).isEqualTo(30_000L);
        assertThat(byId).doesNotContainKey(gateBlocked.getId());
        // 선언은 관측이 아니다 — 실행한 적 없는 행에 실측 기록이 생기면 상세 화면이 거짓말하고
        // purge 의 "출처별 최신 1건 보존"에 걸려 영구히 남는다.
        assertThat(executionRepository.findBySqlIdInOrderByObservedAtDesc(List.of(demoted.getId()))).isEmpty();
    }

    @Test
    @DisplayName("BLOCKED 를 느린 증거로 만드는 것은 전이 사유 HUMAN_DECLARE_SLOW 하나다 — 같은 상태에 다른 운영자 사유가 남아도 실리지 않는다")
    void loadSafeEntries_operatorEvidenceDecidedByReasonAlone() {
        LocalDateTime t0 = LocalDateTime.of(2026, 9, 10, 10, 0);
        QueryGuardSql declaredSlow = row(QueryGuardSqlState.BLOCKED, "SELECT * FROM big5 CROSS JOIN big6");
        demotedByOperator(declaredSlow, t0);
        // 재실측 요청 사유를 달고 BLOCKED 에 남은 행 — 지금 코드엔 그런 경로가 없지만, 그런 경로가 생겨도
        // 이 행이 실측 없는 느린 증거로 둔갑해서는 안 된다. 상태가 아니라 사유가 판정한다.
        QueryGuardSql requeuedButStillBlocked = row(QueryGuardSqlState.BLOCKED, "SELECT g FROM t8 WHERE u = 8");
        stateChange(requeuedButStillBlocked, QueryGuardSqlState.SAFE, QueryGuardSqlState.BLOCKED,
                QueryGuardStateChangeReason.HUMAN_REQUEUE, t0);
        // 최신 전이만 본다 — 예전에 강등됐다가 재실측 요청이 그 뒤에 남은 행도 마찬가지로 빠진다.
        QueryGuardSql demotedThenRequeued = row(QueryGuardSqlState.BLOCKED, "SELECT h FROM t9 WHERE q = 9");
        demotedByOperator(demotedThenRequeued, t0.minusDays(1));
        stateChange(demotedThenRequeued, QueryGuardSqlState.BLOCKED, QueryGuardSqlState.BLOCKED,
                QueryGuardStateChangeReason.HUMAN_REQUEUE, t0);

        Map<Long, SafePoolEntry> byId = lifecycle.loadSafeEntries(CONN_ID).stream()
                .collect(Collectors.toMap(SafePoolEntry::sqlId, Function.identity()));

        assertThat(byId.keySet()).containsExactly(declaredSlow.getId());
        assertThat(byId.get(declaredSlow.getId()).timedOut()).isTrue();
        assertThat(byId.get(declaredSlow.getId()).executionTimeMs()).isEqualTo(30_000L);
        assertThat(lifecycle.declaredSlowMeasurement(CONN_ID, List.of(
                declaredSlow.getId(), requeuedButStillBlocked.getId(), demotedThenRequeued.getId())))
                .containsOnlyKeys(declaredSlow.getId());
    }

    @Test
    @DisplayName("safe/timeout 은 저장된 라벨이 아니라 지금 임계로 파생해 싣는다 — 캡에 막힌 관측과 옛 관측만 저장된 timeout 을 지킨다")
    void loadSafeEntries_labelDerivedFromCurrentThreshold() {
        LocalDateTime t0 = LocalDateTime.of(2026, 10, 1, 3, 0);
        // 지금 임계는 30s. 아래 관측들은 임계가 달랐던 때 저장된 라벨을 달고 있다.
        // 임계 60s 때 40s 로 끝나 safe 로 적힌 SAFE 항목 — 지금은 timeout 이다.
        QueryGuardSql safeNowSlow = row(QueryGuardSqlState.SAFE, "SELECT a FROM t11 WHERE x = 11");
        execution(safeNowSlow, QueryGuardExecutionSource.NIGHTLY, 40_000L, false, t0);
        // 임계 60s 때 45s 로 끝나 safe 로 적힌, 유사도로 막힌 BLOCKED — 지금은 느린 증거로 실린다.
        QueryGuardSql blockedNowSlow = row(QueryGuardSqlState.BLOCKED, "SELECT b FROM t12 JOIN t13 ON t12.k = t13.k");
        execution(blockedNowSlow, QueryGuardExecutionSource.LIVE, 45_000L, false, t0);
        // 임계(=캡) 10s 때 끊긴 실행 — 10s 는 끝난 시간이 아니라 그때의 캡이라, 임계를 올려도 timeout 이다.
        QueryGuardSql blockedCutUnderOldCap = row(QueryGuardSqlState.BLOCKED, "SELECT c FROM t14 CROSS JOIN t15");
        execution(blockedCutUnderOldCap, QueryGuardExecutionSource.NIGHTLY, 10_000L, true, true, t0);
        // 끊겼는지 남기기 전의 timeout 관측 — 모르므로 저장된 timeout 을 지킨다.
        QueryGuardSql blockedLegacyTimeout = row(QueryGuardSqlState.BLOCKED, "SELECT e FROM t17 CROSS JOIN t18");
        execution(blockedLegacyTimeout, QueryGuardExecutionSource.LIVE, 10_000L, true, t0);
        // 임계 10s 때 25s 로 완주해 timeout 으로 적힌 SAFE 항목 — 소요가 실제 시간이라 지금 임계(30s)로는 safe 다.
        QueryGuardSql safeFinishedPastOldThreshold = row(QueryGuardSqlState.SAFE, "SELECT f FROM t19 WHERE z = 19");
        execution(safeFinishedPastOldThreshold, QueryGuardExecutionSource.NIGHTLY, 25_000L, true, false, t0);
        // 같은 모양의 BLOCKED — 지금은 느린 증거가 아니고 선언도 없으니 싣지 않는다.
        QueryGuardSql blockedFinishedPastOldThreshold = row(QueryGuardSqlState.BLOCKED, "SELECT g FROM t20 JOIN t21 ON t20.k = t21.k");
        execution(blockedFinishedPastOldThreshold, QueryGuardExecutionSource.LIVE, 20_000L, true, false, t0);
        QueryGuardSql safeFast = row(QueryGuardSqlState.SAFE, "SELECT d FROM t16 WHERE y = 16");
        execution(safeFast, QueryGuardExecutionSource.NIGHTLY, 200L, false, t0);

        Map<Long, SafePoolEntry> byId = lifecycle.loadSafeEntries(CONN_ID).stream()
                .collect(Collectors.toMap(SafePoolEntry::sqlId, Function.identity()));

        assertThat(byId.keySet()).containsExactlyInAnyOrder(safeNowSlow.getId(), blockedNowSlow.getId(),
                blockedCutUnderOldCap.getId(), blockedLegacyTimeout.getId(), safeFinishedPastOldThreshold.getId(),
                safeFast.getId());
        assertThat(byId.get(safeNowSlow.getId()).timedOut()).isTrue();
        assertThat(byId.get(safeNowSlow.getId()).executionTimeMs()).isEqualTo(40_000L);
        assertThat(byId.get(blockedNowSlow.getId()).timedOut()).isTrue();
        assertThat(byId.get(blockedNowSlow.getId()).executionTimeMs()).isEqualTo(45_000L);
        assertThat(byId.get(blockedCutUnderOldCap.getId()).timedOut()).isTrue();
        assertThat(byId.get(blockedLegacyTimeout.getId()).timedOut()).isTrue();
        assertThat(byId.get(safeFinishedPastOldThreshold.getId()).timedOut()).isFalse();
        assertThat(byId.get(safeFinishedPastOldThreshold.getId()).executionTimeMs()).isEqualTo(25_000L);
        assertThat(byId.get(safeFast.getId()).timedOut()).isFalse();
    }

    @Test
    @DisplayName("SAFE 도 BLOCKED 도 없으면 빈 이력 — 판정측 pool 을 비우는 payload")
    void loadSafeEntries_emptyWhenNoRows() {
        assertThat(lifecycle.loadSafeEntries(CONN_ID + 77)).isEmpty();
    }
}
