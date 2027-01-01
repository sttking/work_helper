package com.daquv.quvi.service.queryguard;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.QueryGuardConnectionSettingRepository;
import com.daquv.quvi.repository.QueryGuardExecutionRepository;
import com.daquv.quvi.repository.QueryGuardPoolGenerationRepository;
import com.daquv.quvi.repository.QueryGuardSqlRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityQuery;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityService;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.QueryGuardConnectionSetting;
import com.daquv.quvi.entity.QueryGuardExecution;
import com.daquv.quvi.entity.QueryGuardExecutionSource;
import com.daquv.quvi.entity.QueryGuardSql;
import com.daquv.quvi.entity.QueryGuardSqlState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 한 인스턴스가 safe pool 을 바꿔도 다른 인스턴스는 재기동 전까지 옛 pool 을 기준점으로
 * 쓰던 결함(이슈 #2449). 잠그는 주장: pool 을 바꾸는 쪽이 올린 세대를 폴링한 인스턴스는 자기 pool 을 권위에서
 * 다시 적재하고, 세대를 올린 쪽은 자기 변경을 되받아 다시 적재하지 않는다. 야간 전이도 단계 끝이 아니라 전이마다
 * 세대를 올린다.
 *
 * <p>다른 인스턴스의 커밋은 "DB 의 SAFE 행을 직접 내리고 세대를 올린다"로 흉내 낸다 — 이 JVM 의 pool 은 그
 * 커밋을 직접 보지 못한다.
 *
 * <p>DB Source 의 임계는 저장된 설정만 바뀌고 세대를 올리지 않는다 — 그래도 바뀐 뒤 첫 판정부터 새 임계의
 * safe/timeout 으로 판정하고, pool 의 소속(SAFE)은 그대로 둔다.
 *
 * Rule: YJ-Q017, YJ-Q043
 */
@TestPropertySource(properties = {
        "quvi.query-guard.enabled=true",
        TestDatabases.OWN + "yaja-pool-generation" + TestDatabases.OPTIONS
})
class QueryGuardSafePoolCrossInstanceRefreshIntegrationTest extends BaseIntegrationTest {

    private static final String SAFE_SQL = "SELECT o.id FROM orders o WHERE o.status = 'P'";

    @Autowired private QueryGuardSqlLifecycleService lifecycle;
    @Autowired private QueryGuardSafePoolResyncService resync;
    @Autowired private QueryGuardPoolGenerationService generation;
    @Autowired private QueryGuardPoolGenerationRepository generationRepository;
    @Autowired private SimilarityService similarity;
    @Autowired private QueryGuardSqlRepository sqlRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private QueryGuardExecutionRepository executionRepository;
    @Autowired private DbSourceRepository dbConnectionRepository;
    @Autowired private QueryGuardConnectionSettingRepository settingRepository;

    /** pool 은 그 DB Source 의 방언으로 읽히므로, 재동기가 방언을 찾을 DB Source 가 있어야 한다. */
    private long connId;

    @BeforeEach
    void connection() {
        connId = dbConnectionRepository.save(DbSource.builder()
                .dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC).status(DbSource.STATUS_ACTIVE)
                .build()).getId();
    }

    private QueryGuardSql safeRow() {
        return row(QueryGuardSqlState.SAFE, SAFE_SQL);
    }

    private QueryGuardSql row(QueryGuardSqlState state, String sql) {
        LocalDateTime now = LocalDateTime.now();
        QueryGuardSql saved = sqlRepository.save(QueryGuardSql.builder()
                .dbConnectionId(connId).sqlHash(QueryGuardSqlLifecycleService.sqlHash(sql, DbType.POSTGRESQL.toDialect()))
                .state(state).stateChangedAt(now).createdAt(now).build());
        textStoreService.write(TextStoreEntityType.YAJA_SQL, String.valueOf(saved.getId()),
                QueryGuardSqlLifecycleService.FIELD_SQL, sql);
        return saved;
    }

    private boolean poolKnowsTheSafeSql() {
        return !similarity.searchTopK(new SimilarityQuery(connId, DbType.POSTGRESQL.toDialect(), SAFE_SQL), 1).isEmpty();
    }

    @Test
    @DisplayName("다른 인스턴스가 SAFE 를 내려 세대를 올리면, 이 인스턴스는 폴링으로 그 SQL 을 기준점에서 뺀다")
    void demotionByAnotherInstanceReachesThisInstancePool() {
        QueryGuardSql row = safeRow();
        resync.resyncSafePool(connId);
        assertThat(poolKnowsTheSafeSql()).isTrue();

        row.setState(QueryGuardSqlState.BLOCKED);
        sqlRepository.saveAndFlush(row);
        generation.bump(connId); // 다른 인스턴스의 커밋이 남기는 신호

        assertThat(poolKnowsTheSafeSql()).as("폴링 전에는 옛 pool").isTrue();
        resync.refreshStaleSafePools();
        assertThat(poolKnowsTheSafeSql()).as("폴링 후").isFalse();
    }

    @Test
    @DisplayName("임계 설정만 바뀌어도 다음 판정이 새 임계의 라벨을 쓴다 — SAFE 는 내리지 않는다")
    void changedThresholdReachesTheNextJudgement() {
        QueryGuardSql row = safeRow();
        nightlyRun(row, 20_000L, false);
        threshold(30_000);
        resync.resyncSafePool(connId);
        assertThat(slowEvidence()).as("30초 임계에서 20초는 safe").isNull();

        threshold(10_000);
        assertThat(slowEvidence()).as("10초 임계에서 20초는 timeout").isEqualTo(row.getId());
        assertThat(sqlRepository.findById(row.getId()).orElseThrow().getState()).isEqualTo(QueryGuardSqlState.SAFE);

        threshold(30_000);
        assertThat(slowEvidence()).as("임계를 되돌리면 라벨도 되돌아온다").isNull();
    }

    private void threshold(int ms) {
        settingRepository.saveAndFlush(QueryGuardConnectionSetting.builder()
                .dbConnectionId(connId).executeTimeoutMs(ms).build());
    }

    private Long slowEvidence() {
        return similarity.searchTopK(new SimilarityQuery(connId, DbType.POSTGRESQL.toDialect(), SAFE_SQL), 1)
                .evidence().bestSlowId();
    }

    @Test
    @DisplayName("자기 변경으로 올린 세대는 이미 반영한 값이라 폴링이 다시 적재하지 않는다")
    void ownBumpIsNotReloadedAgain() {
        safeRow();
        resync.publishAndResyncSafePool(connId);

        assertThat(generation.staleConnections()).doesNotContainKey(connId);
    }

    @Test
    @DisplayName("세대는 행이 없어도 올라가고, 올릴 때마다 정확히 1 씩 늘어난다")
    void bumpCreatesTheRowThenIncrementsByOne() {
        long conn = 9_602L;
        assertThat(generationRepository.findById(conn)).isEmpty();

        generation.bump(conn);
        generation.bump(conn);

        assertThat(generation.current(conn)).isEqualTo(2L);
    }

    @Test
    @DisplayName("pool 을 들고 있지 않은 연결은 적재하지 않고 세대만 기록한다")
    void connectionWithoutLocalPoolIsOnlyMarkedObserved() {
        long conn = 9_603L;
        generation.bump(conn);
        assertThat(generation.staleConnections()).containsKey(conn);

        resync.refreshStaleSafePools();

        assertThat(generation.staleConnections()).doesNotContainKey(conn);
        assertThat(similarity.hasLivePool(conn)).isFalse();
    }

    @Test
    @DisplayName("야간 승격은 단계 끝의 재동기를 기다리지 않고 그 전이에서 세대를 올린다")
    void nightlyPromotionRaisesGenerationWithTheTransition() {
        QueryGuardSql candidate = row(QueryGuardSqlState.CANDIDATE, SAFE_SQL);
        QueryGuardExecution run = nightlyRun(candidate, 10L, false);
        long before = generation.current(connId);

        lifecycle.promoteToSafe(candidate, run, false);

        assertThat(generation.current(connId)).isEqualTo(before + 1);
    }

    @Test
    @DisplayName("야간 강등과 차단도 전이마다 세대를 올린다 — 표본 도중 멈춰도 커밋된 전이는 신호를 남긴다")
    void nightlyDemotionsAndBlocksRaiseGenerationPerTransition() {
        QueryGuardSql safe = safeRow();
        QueryGuardSql rejected = row(QueryGuardSqlState.SAFE, "SELECT o.id FROM orders o WHERE o.status = 'R'");
        QueryGuardSql candidate = row(QueryGuardSqlState.CANDIDATE, "SELECT o.id FROM orders o WHERE o.status = 'C'");
        long before = generation.current(connId);

        lifecycle.demoteOnTimeout(safe, nightlyRun(safe, 60_000L, true), false);
        lifecycle.demoteOnGateRejection(rejected, "test", false);
        lifecycle.blockOnNightlyTimeout(candidate, nightlyRun(candidate, 60_000L, true), false);

        assertThat(generation.current(connId)).isEqualTo(before + 3);
    }

    private QueryGuardExecution nightlyRun(QueryGuardSql row, long ms, boolean timedOut) {
        return executionRepository.saveAndFlush(QueryGuardExecution.builder()
                .sqlId(row.getId()).observedAt(LocalDateTime.now()).source(QueryGuardExecutionSource.NIGHTLY)
                .executionTimeMs(ms).timedOut(timedOut).capped(timedOut).build());
    }

    @Test
    @DisplayName("timeout 실측이 있는 BLOCKED 를 지우면 그 연결의 세대가 올라 다른 인스턴스가 다시 적재한다")
    void deletingTimedOutBlockedRowRaisesGeneration() {
        QueryGuardSql slow = row(QueryGuardSqlState.BLOCKED, "SELECT * FROM orders o CROSS JOIN items i");
        executionRepository.saveAndFlush(QueryGuardExecution.builder()
                .sqlId(slow.getId()).observedAt(LocalDateTime.now()).source(QueryGuardExecutionSource.NIGHTLY)
                .executionTimeMs(60_000L).timedOut(true).capped(true).build());
        long before = generation.current(connId);

        lifecycle.deleteSqlsAndResync(List.of(slow.getId()));

        assertThat(generation.current(connId)).isEqualTo(before + 1);
    }

    @Test
    @DisplayName("운영자가 느리다고 내린 BLOCKED 를 지우면 실측이 없어도 그 연결의 세대가 오른다")
    void deletingOperatorDemotedRowRaisesGeneration() {
        QueryGuardSql demoted = safeRow();
        lifecycle.demoteSafe(demoted.getId(), null);
        long before = generation.current(connId);

        lifecycle.deleteSqlsAndResync(List.of(demoted.getId()));

        assertThat(generation.current(connId)).isEqualTo(before + 1);
    }

    @Test
    @DisplayName("실측도 선언도 없는 BLOCKED 는 판정측에 실리지 않으므로 지워도 세대가 그대로다")
    void deletingBlockedRowWithoutEvidenceLeavesGeneration() {
        QueryGuardSql plain = row(QueryGuardSqlState.BLOCKED, "SELECT o.id FROM orders o WHERE o.status = 'X'");
        long before = generation.current(connId);

        lifecycle.deleteSqlsAndResync(List.of(plain.getId()));

        assertThat(generation.current(connId)).isEqualTo(before);
    }
}
