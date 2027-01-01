package com.daquv.quviagent.coordination;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * boundary — 인스턴스 협조 표(등록·Lease·신호)가 한 DB 를 보는 여러 프로세스 사이에서 하는 일. 소유자는 (instance id, boot id)
 * 쌍이라 같은 이름으로 다시 뜬 프로세스는 이전 boot 의 것을 쥐지도 늘리지도 놓지도 못하고, 이전 boot 의 턴은 이름이 살아 있어도
 * 끝난 것으로 본다.
 */
@SpringBootTest
class CoordinationTest {

    @Autowired
    private QuringInstanceRepository instances;
    @Autowired
    private QuringLeaseRepository leases;
    @Autowired
    private QuringInstanceMessageRepository messages;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private AgentSweep sweep;
    @Autowired
    private JdbcTemplate jdbc;

    private static String id() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private LeaseService leaseOf(AgentInstance who) {
        return new LeaseService(leases, who, transactionManager);
    }

    private InstanceRegistry registryOf(AgentInstance who) {
        return new InstanceRegistry(instances, who, transactionManager, 90_000);
    }

    /** 세어지지 않는 동안 저장된 시각이 옮겨졌으면 옛 기준으로 더 쓰지 않는다 — 뜨는 중이면 기동을 멈추고, 돌던 중이면 끝난다. */
    @Test
    void anInstanceRefusedOnItsWayBackStops() {
        AgentInstance who = new AgentInstance("late-" + id(), id());
        AtomicReference<InstanceEntry.Answer> answer = new AtomicReference<>(InstanceEntry.Answer.REFUSED);
        AtomicInteger stopped = new AtomicInteger();
        InstanceRegistry registry = new InstanceRegistry(instances, who, transactionManager, 90_000, null, at -> answer.get(),
                stopped::incrementAndGet);

        assertThatThrownBy(registry::join).isInstanceOf(InstanceRegistry.Refused.class);
        assertThat(stopped).hasValue(0);

        answer.set(InstanceEntry.Answer.REFRESHED);
        registry.join();
        jdbc.update("INSERT INTO quring_instance (instance_id, boot_id, started_at, seen_at)"
                + " VALUES (?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)", who.instanceId(), who.bootId());
        answer.set(InstanceEntry.Answer.REFUSED);
        registry.heartbeat();
        assertThat(stopped).as("제때의 heartbeat 는 문을 거치지 않는다").hasValue(0);

        ageHeartbeat(who);
        registry.heartbeat();
        assertThat(stopped).hasValue(1);
    }

    private void ageHeartbeat(AgentInstance who) {
        jdbc.update("UPDATE quring_instance SET seen_at = ? WHERE instance_id = ? AND boot_id = ?",
                Timestamp.valueOf(LocalDateTime.now().minusMinutes(10)), who.instanceId(), who.bootId());
    }

    private List<String> bootsOf(String instanceId) {
        return jdbc.queryForList("SELECT boot_id FROM quring_instance WHERE instance_id = ?", String.class, instanceId);
    }

    private List<String> payloadsFor(AgentInstance one, AgentInstance other) {
        return jdbc.queryForList("SELECT payload FROM quring_instance_message WHERE instance_id IN (?, ?)", String.class,
                one.instanceId(), other.instanceId());
    }

    private void insertRunningWorkflow(String workflowId, AgentInstance owner) {
        jdbc.update("INSERT INTO quring_workflow (workflow_id, session_id, workflow_seq, workflow_type, "
                + "workflow_status, workflow_start, owner_instance, owner_boot_id) VALUES (?, ?, 1, 'AGENT', 'running', "
                + "CURRENT_TIMESTAMP, ?, ?)", workflowId,
                "conv-" + workflowId, owner.instanceId(), owner.bootId());
    }

    private String statusOf(String workflowId) {
        return jdbc.queryForObject("SELECT workflow_status FROM quring_workflow WHERE workflow_id = ?", String.class, workflowId);
    }

    @Test
    void aLeaseHasOneHolderAndOnlyTheHoldingPairRenewsOrReleasesIt() {
        String key = "lease-" + id();
        AgentInstance first = new AgentInstance("node", "boot-1");
        AgentInstance restarted = new AgentInstance("node", "boot-2");
        AgentInstance other = new AgentInstance("other", "boot-3");

        assertThat(leaseOf(first).tryAcquire(key, 60)).isTrue();
        assertThat(leaseOf(first).tryAcquire(key, 60)).as("쥔 쪽이 다시 가져가려 해도 하나뿐이다").isFalse();
        assertThat(leaseOf(other).tryAcquire(key, 60)).isFalse();
        assertThat(leaseOf(restarted).tryAcquire(key, 60)).as("같은 이름의 새 boot 도 이전 boot 의 것을 가져가지 못한다")
                .isFalse();

        assertThat(leaseOf(restarted).tryRenew(key, 60)).isFalse();
        leaseOf(restarted).release(key);
        assertThat(leaseOf(first).isHeldBySelf(key)).as("새 boot 가 놓아도 이전 boot 의 lease 는 그대로다").isTrue();
        assertThat(leaseOf(first).tryRenew(key, 60)).isTrue();

        leaseOf(first).release(key);
        assertThat(leaseOf(other).tryAcquire(key, 60)).isTrue();
    }

    @Test
    void anExpiredLeaseIsTakenByTheNextAcquirerAndTheOldHolderLosesIt() {
        String key = "lease-" + id();
        AgentInstance dead = new AgentInstance("node", "boot-1");
        AgentInstance alive = new AgentInstance("other", "boot-2");
        assertThat(leaseOf(dead).tryAcquire(key, 60)).isTrue();
        jdbc.update("UPDATE quring_lease SET leased_until = ? WHERE lease_key = ?",
                Timestamp.valueOf(LocalDateTime.now().minusMinutes(1)), key);

        assertThat(leaseOf(alive).tryAcquire(key, 60)).isTrue();

        assertThat(leaseOf(dead).tryRenew(key, 60)).as("늦게 돌아온 이전 보유자는 잃었다").isFalse();
        assertThat(leaseOf(alive).isHeldBySelf(key)).isTrue();
    }

    @Test
    void exclusiveWorkRunsInOneProcessAtATimeAndAlwaysReleases() {
        String key = "lease-" + id();
        LeaseService a = leaseOf(new AgentInstance("a", "boot-a"));
        LeaseService b = leaseOf(new AgentInstance("b", "boot-b"));
        AtomicInteger ran = new AtomicInteger();

        boolean outer = a.runExclusive(key, 60, () -> {
            assertThat(b.runExclusive(key, 60, ran::incrementAndGet)).isFalse();
            ran.addAndGet(10);
        });

        assertThat(outer).isTrue();
        assertThat(ran).hasValue(10);
        assertThat(b.runExclusive(key, 60, ran::incrementAndGet)).as("일이 끝나면 놓는다").isTrue();
        try {
            a.runExclusive(key, 60, () -> {
                throw new IllegalStateException("boom");
            });
        } catch (IllegalStateException expected) {
            // 일이 던져도 lease 는 놓인다
        }
        assertThat(b.tryAcquire(key, 60)).isTrue();
    }

    @Test
    void aRegisteredProcessIsAliveOnlyAsThePairAndOnlyWhileItsHeartbeatIsFresh() {
        AgentInstance first = new AgentInstance("node-" + id(), "boot-1");
        AgentInstance restarted = new AgentInstance(first.instanceId(), "boot-2");
        InstanceRegistry registry = registryOf(restarted);
        registryOf(first).join();

        assertThat(registry.isLive(first.instanceId(), "boot-1")).isTrue();
        assertThat(registry.isLive(first.instanceId(), "boot-2")).as("같은 이름의 새 boot 는 아직 적지 않았다").isFalse();

        registry.join();
        assertThat(registry.isLive(first.instanceId(), "boot-2")).isTrue();

        ageHeartbeat(first);
        assertThat(registry.isLive(first.instanceId(), "boot-1")).as("이름이 살아 있어도 이전 boot 는 죽었다").isFalse();
        assertThat(registry.isLive(first.instanceId(), "boot-2")).isTrue();
        // 지운 수는 표 전체의 것이라 다른 시험이 남긴 낡은 행도 센다 — 이 시험의 행만 본다.
        registry.deleteStale();
        assertThat(bootsOf(first.instanceId())).containsExactly("boot-2");

        registry.leave();
        assertThat(registry.isLive(first.instanceId(), "boot-2")).isFalse();
    }

    @Test
    void aSignalReachesOnlyItsProcessIsTakenOnceAndASignalForAGoneProcessIsSwept() {
        AgentInstance a = new AgentInstance("a-" + id(), "boot-a");
        AgentInstance b = new AgentInstance("b-" + id(), "boot-b");
        AgentInstance gone = new AgentInstance("gone-" + id(), "boot-g");
        registryOf(a).join();
        registryOf(b).join();
        InstanceMessages fromA = new InstanceMessages(messages, a, transactionManager, 90);
        InstanceMessages atB = new InstanceMessages(messages, b, transactionManager, 90);

        fromA.send(b.instanceId(), b.bootId(), "stop-turn", "turn-1");
        fromA.send(b.instanceId(), "boot-other", "stop-turn", "not for this boot");
        fromA.send(gone.instanceId(), gone.bootId(), "stop-turn", "turn-2");

        assertThat(fromA.take()).isEmpty();
        assertThat(atB.take()).extracting(InstanceMessages.Message::payload).containsExactly("turn-1");
        assertThat(atB.take()).as("꺼낸 신호는 지워졌다").isEmpty();

        fromA.send(b.instanceId(), b.bootId(), "stop-turn", "turn-3");
        assertThat(payloadsFor(b, gone)).containsExactlyInAnyOrder("not for this boot", "turn-2", "turn-3");
        atB.sweep();
        assertThat(payloadsFor(b, gone)).as("살아 있지 않은 프로세스 앞 신호 둘만 지워진다").containsExactly("turn-3");
    }

    @Test
    void theSweepEndsAWorkflowWhoseOwnerPairIsNotAliveEvenWhenTheSameNameIsAlive() {
        AgentInstance before = new AgentInstance("node-" + id(), "boot-1");
        AgentInstance after = new AgentInstance(before.instanceId(), "boot-2");
        registryOf(before).join();
        registryOf(after).join();
        ageHeartbeat(before);
        String lost = "turn-" + id();
        String kept = "turn-" + id();
        insertRunningWorkflow(lost, before);
        insertRunningWorkflow(kept, after);

        assertThat(sweep.runOnce()).isTrue();

        assertThat(statusOf(lost)).isEqualTo("interrupted");
        assertThat(jdbc.queryForObject("SELECT interrupted_reason FROM quring_workflow WHERE workflow_id = ?",
                String.class, lost)).isEqualTo("owner_lost");
        assertThat(statusOf(kept)).as("같은 이름이어도 살아 있는 boot 의 턴은 그대로다").isEqualTo("running");
    }

    @Test
    void aTurnTheSweepCutsOffLeavesItsEndInTheStreamRecordSoAnOpenScreenLearnsItAtOnce() {
        AgentInstance lost = new AgentInstance("node-" + id(), "boot-1");
        registryOf(lost).join();
        ageHeartbeat(lost);
        String workflow = "turn-" + id();
        insertRunningWorkflow(workflow, lost);
        String session = "conv-" + workflow;
        jdbc.update("INSERT INTO quring_event (event_id, session_id, event_no, workflow_id, event_type, target_id, "
                + "created_at) VALUES (?, ?, 4, ?, 'workflow.started', ?, CURRENT_TIMESTAMP)", UUID.randomUUID().toString(),
                session, workflow, workflow);

        sweep.runOnce();
        sweep.runOnce();

        assertThat(jdbc.queryForList("SELECT event_no FROM quring_event WHERE session_id = ? AND workflow_id = ? "
                + "AND event_type = 'workflow.completed'", Long.class, session, workflow))
                .as("한 번만, 앞 사건 뒤의 번호로").containsExactly(5L);
    }

    @Test
    void theSweepRunsInTheProcessHoldingItsLeaseAndSkipsTheOthers() {
        jdbc.update("DELETE FROM quring_lease");
        AgentInstance other = new AgentInstance("other-" + id(), "boot-o");
        assertThat(leaseOf(other).tryAcquire(AgentSweep.LEASE_KEY, 60)).isTrue();
        AgentInstance lost = new AgentInstance("lost-" + id(), "boot-l");
        String workflow = "turn-" + id();
        insertRunningWorkflow(workflow, lost);

        assertThat(sweep.runOnce()).as("lease 를 못 쥐면 돌지 않는다").isFalse();
        assertThat(statusOf(workflow)).isEqualTo("running");

        leaseOf(other).release(AgentSweep.LEASE_KEY);
        assertThat(sweep.runOnce()).isTrue();
        assertThat(statusOf(workflow)).isEqualTo("interrupted");
    }
}
