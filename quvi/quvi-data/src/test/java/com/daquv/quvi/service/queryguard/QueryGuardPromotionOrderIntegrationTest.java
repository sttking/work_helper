package com.daquv.quvi.service.queryguard;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.List;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.QueryGuardSql;
import com.daquv.quvi.entity.QueryGuardSqlState;
import com.daquv.quvi.repository.QueryGuardSqlRepository;

/**
 * Purpose: incident — 2026-12-04 야간 승격 표본이 CANDIDATE 진입 순으로만 골라, 실측이 안 나오는 후보가 예산만큼
 * 쌓이면 매일 밤 같은 후보만 재고 뒤의 후보가 영영 승격되지 않던 결함(#9105). 잠그는 주장: 실측 없이 넘긴 후보는
 * 그 시도로 순서 뒤로 가고, 진입 시각이 같은 후보끼리는 순서가 고정되며, 시도는 상태가 바뀌면 그 상태를 따라가지 않는다.
 */
@TestPropertySource(properties = {
        "quvi.query-guard.enabled=true",
        "quvi.query-guard.execute.timeout-ms=30000",
        TestDatabases.OWN + "yaja-sql-lifecycle" + TestDatabases.OPTIONS
})
class QueryGuardPromotionOrderIntegrationTest extends BaseIntegrationTest {

    private static final long CONN_ID = 9_122L;

    @Autowired private QueryGuardSqlLifecycleService lifecycle;
    @Autowired private QueryGuardSqlRepository sqlRepository;
    @Autowired private EntityManager entityManager;

    private QueryGuardSql row(String sql, QueryGuardSqlState state, LocalDateTime enteredAt) {
        return sqlRepository.save(QueryGuardSql.builder()
                .dbConnectionId(CONN_ID).sqlHash(QueryGuardSqlLifecycleService.sqlHash(sql, DbType.POSTGRESQL.toDialect()))
                .state(state).stateChangedAt(enteredAt).createdAt(enteredAt).build());
    }

    private void attempted(QueryGuardSql row, LocalDateTime at) {
        sqlRepository.markRevalidationAttempted(row.getId(), at);
    }

    private List<Long> promotionOrder(int budget) {
        sqlRepository.flush();
        return lifecycle.promotionSample(CONN_ID, budget).stream().map(QueryGuardSql::getId).toList();
    }

    @Test
    @DisplayName("실측 없이 넘긴 후보는 아직 시도 안 된 후보 뒤로 물러나, 예산이 그런 후보로 차도 뒤의 후보가 차례를 받는다")
    void unmeasuredCandidateMovesBehind() {
        LocalDateTime now = LocalDateTime.now();
        QueryGuardSql unmeasurable = row("SELECT 1 FROM a", QueryGuardSqlState.CANDIDATE, now.minusDays(3));
        QueryGuardSql newer = row("SELECT 1 FROM b", QueryGuardSqlState.CANDIDATE, now.minusDays(2));
        QueryGuardSql newest = row("SELECT 1 FROM c", QueryGuardSqlState.CANDIDATE, now.minusDays(1));
        assertThat(promotionOrder(1)).containsExactly(unmeasurable.getId());

        attempted(unmeasurable, now);

        assertThat(promotionOrder(3)).containsExactly(newer.getId(), newest.getId(), unmeasurable.getId());
    }

    @Test
    @DisplayName("상태 진입보다 이른 시도는 순서를 바꾸지 않고, 진입 시각이 같은 후보끼리는 id 순이다")
    void olderAttemptIgnoredAndTiesBrokenById() {
        LocalDateTime now = LocalDateTime.now();
        QueryGuardSql enteredAfterAttempt = row("SELECT 1 FROM d", QueryGuardSqlState.CANDIDATE, now.minusDays(5));
        attempted(enteredAfterAttempt, now.minusDays(9));
        QueryGuardSql tiedFirst = row("SELECT 1 FROM e", QueryGuardSqlState.CANDIDATE, now.minusDays(4));
        QueryGuardSql tiedSecond = row("SELECT 1 FROM f", QueryGuardSqlState.CANDIDATE, now.minusDays(4));

        assertThat(promotionOrder(3)).containsExactly(enteredAfterAttempt.getId(), tiedFirst.getId(),
                tiedSecond.getId());
    }

    @Test
    @DisplayName("후보 때 넘긴 시도는 SAFE 로 오르면 지워져, 재검증 순서에서 미검증 항목과 같이 선다")
    void attemptDoesNotFollowTheTransition() {
        LocalDateTime now = LocalDateTime.now();
        QueryGuardSql candidate = row("SELECT 1 FROM g", QueryGuardSqlState.CANDIDATE, now.minusDays(2));
        QueryGuardSql safe = row("SELECT 1 FROM h", QueryGuardSqlState.SAFE, now.minusDays(1));
        attempted(candidate, now.minusDays(1));
        sqlRepository.flush();
        entityManager.clear();

        lifecycle.promoteToSafe(sqlRepository.findById(candidate.getId()).orElseThrow(), null, false);
        sqlRepository.flush();
        entityManager.clear();

        assertThat(sqlRepository.findById(candidate.getId()).orElseThrow().getRevalidationAttemptedAt()).isNull();
        assertThat(lifecycle.revalidationSample(CONN_ID, 2).stream().map(QueryGuardSql::getId).toList())
                .containsExactly(candidate.getId(), safe.getId());
    }
}
