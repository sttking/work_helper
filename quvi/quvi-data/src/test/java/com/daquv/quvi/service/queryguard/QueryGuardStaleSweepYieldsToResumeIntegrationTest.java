package com.daquv.quvi.service.queryguard;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.QueryGuardRun;
import com.daquv.quvi.entity.QueryGuardRunStatus;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.repository.QueryGuardRunRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — stale sweep 이 RUNNING row 를 닫는 것은 읽은 목록이 아니라 한 문장의 조건이 정한다. 읽은 뒤 다른
 * process 가 그 cycle 을 재개해 소유 쌍이 바뀌었으면 sweep 은 아무것도 닫지 않고, cycle 은 새 소유로 RUNNING 그대로
 * 남는다 — 덮어쓰면 다음 tick 이 같은 run 을 한 번 더 재개해 두 cycle 이 같은 고객 DB 를 동시에 친다.
 *
 * <p>H2 실 DB 위에서 {@code QueryGuardRunRepository#closeIfUnchanged} 의 세 소유 모양을 돌린다.</p>
 *
 * Rule: DEP-D17
 */
@TestPropertySource(properties = {
        "quvi.query-guard.enabled=true",
        "quvi.query-guard.execute.timeout-ms=30000",
        TestDatabases.OWN + "yaja-sql-lifecycle" + TestDatabases.OPTIONS
})
class QueryGuardStaleSweepYieldsToResumeIntegrationTest extends BaseIntegrationTest {

    @Autowired private QueryGuardRunRepository repository;

    private final LocalDateTime now = LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS);
    private final LocalDateTime cutoff = now.minusHours(6);

    private QueryGuardRun runningCycle(String runId, String owner, String boot) {
        return repository.saveAndFlush(QueryGuardRun.builder()
                .runId(runId).stepName("cycle").startedAt(now.minusHours(25))
                .status(QueryGuardRunStatus.RUNNING).ownerInstance(owner).ownerBootId(boot).build());
    }

    // sweep 이 읽어 둔 모습 — 관리 엔티티가 아니라 그 순간의 값이다.
    private static QueryGuardRun readOf(QueryGuardRun row) {
        return QueryGuardRun.builder()
                .id(row.getId()).runId(row.getRunId()).stepName(row.getStepName()).startedAt(row.getStartedAt())
                .status(row.getStatus()).ownerInstance(row.getOwnerInstance()).ownerBootId(row.getOwnerBootId()).build();
    }

    private int close(QueryGuardRun read) {
        return repository.closeIfUnchanged(read, QueryGuardRunStatus.RUNNING,
                QueryGuardRunStatus.PAUSED, now, cutoff);
    }

    @Test
    @DisplayName("읽은 뒤 다른 process 가 재개해 소유 쌍이 바뀐 cycle 은 닫지 않는다 — 새 소유로 RUNNING 그대로")
    void resumeCommittedAfterTheReadWins() {
        QueryGuardRun row = runningCycle("run-resumed", "instance-dead", "boot-dead");
        QueryGuardRun read = readOf(row);

        row.setOwnerInstance("instance-b");
        row.setOwnerBootId("boot-b");
        repository.saveAndFlush(row);

        assertThat(close(read)).isZero();
        QueryGuardRun after = repository.findById(row.getId()).orElseThrow();
        assertThat(after.getStatus()).isEqualTo(QueryGuardRunStatus.RUNNING);
        assertThat(after.getOwnerInstance()).isEqualTo("instance-b");
        assertThat(after.getOwnerBootId()).isEqualTo("boot-b");
        assertThat(after.getEndedAt()).isNull();
    }

    @Test
    @DisplayName("읽은 뒤 다른 마감이 먼저 닫은 row 는 다시 닫지 않는다")
    void rowClosedAfterTheReadIsLeft() {
        QueryGuardRun row = runningCycle("run-ended", "instance-dead", "boot-dead");
        QueryGuardRun read = readOf(row);

        row.setStatus(QueryGuardRunStatus.SUCCESS);
        repository.saveAndFlush(row);

        assertThat(close(read)).isZero();
        assertThat(repository.findById(row.getId()).orElseThrow().getStatus())
                .isEqualTo(QueryGuardRunStatus.SUCCESS);
    }

    @Test
    @DisplayName("임계보다 젊은 row 는 닫지 않는다")
    void rowYoungerThanTheCutoffIsLeft() {
        QueryGuardRun row = runningCycle("run-young", "instance-dead", "boot-dead");

        assertThat(repository.closeIfUnchanged(readOf(row), QueryGuardRunStatus.RUNNING,
                QueryGuardRunStatus.PAUSED, now, now.minusDays(2))).isZero();
        assertThat(repository.findById(row.getId()).orElseThrow().getStatus())
                .isEqualTo(QueryGuardRunStatus.RUNNING);
    }

    @Test
    @DisplayName("읽은 그대로인 row 는 소유 쌍·boot 미기록·소유 미기록 모두 닫힌다")
    void unchangedRowsOfEveryOwnerShapeAreClosed() {
        QueryGuardRun owned = runningCycle("run-owned", "instance-dead", "boot-dead");
        QueryGuardRun bootless = runningCycle("run-bootless", "instance-dead", null);
        QueryGuardRun unowned = runningCycle("run-unowned", null, null);

        assertThat(close(readOf(owned))).isEqualTo(1);
        assertThat(close(readOf(bootless))).isEqualTo(1);
        assertThat(close(readOf(unowned))).isEqualTo(1);

        for (QueryGuardRun row : new QueryGuardRun[] {owned, bootless, unowned}) {
            QueryGuardRun after = repository.findById(row.getId()).orElseThrow();
            assertThat(after.getStatus()).isEqualTo(QueryGuardRunStatus.PAUSED);
            assertThat(after.getEndedAt()).isEqualTo(now);
        }
    }

    @Test
    @DisplayName("boot 미기록으로 읽은 row 에 그 사이 boot 가 적혔으면 닫지 않는다")
    void bootlessReadDoesNotCloseARowNowOwnedByABoot() {
        QueryGuardRun row = runningCycle("run-bootless-resumed", "instance-a", null);
        QueryGuardRun read = readOf(row);

        row.setOwnerBootId("boot-a2");
        repository.saveAndFlush(row);

        assertThat(close(read)).isZero();
        assertThat(repository.findById(row.getId()).orElseThrow().getStatus())
                .isEqualTo(QueryGuardRunStatus.RUNNING);
    }
}
