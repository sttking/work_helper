package com.daquv.quviagent.relay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.limit.UnkeptLimits;

/**
 * boundary — 릴레이의 턴 토큰과 감사는 운영 기본 설정에서 DB 를 쓰고, 두 인스턴스가 한 DB 를 보면 한쪽이 낸 토큰을 다른 쪽이 안다.
 *
 * Rule: AGH-C10f
 */
@SpringBootTest
class RelayDbStoreTest {

    private static final Instant NOW = Instant.parse("2026-12-14T00:00:00Z");

    @Autowired
    private WorkflowTokenStore tokenStore;
    @Autowired
    private AuditLog auditLog;
    @Autowired
    private Relay relay;
    @Autowired
    private ConfirmationBroker confirmationBroker;
    @Autowired
    private QuringWorkflowTokenRepository tokenRepository;
    @Autowired
    private QuringAuditLogRepository auditRepository;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private AuditLogRetention retention;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM quring_workflow_token");
        jdbc.update("DELETE FROM quring_audit_log");
    }

    private static final class Workflow implements GateWorkflow {
        private final String id;

        Workflow(String id) {
            this.id = id;
        }

        @Override
        public String workflowId() {
            return id;
        }

        @Override
        public boolean isCancelled() {
            return false;
        }

        @Override
        public void emit(OrchestratorEvent event) {
        }

        @Override
        public String modelNote(String toolCallId) {
            return null;
        }
    }

    private static AuditEntry entry(Instant at, AuditEntry.Action action) {
        return new AuditEntry(at, "conv-1", "turn-1", "owner-1", action, "lookup", null, "OK", 12, 345);
    }

    @Test
    void productionDefaultIsTheDatabase() {
        assertThat(tokenStore).isInstanceOf(DbWorkflowTokenStore.class);
        assertThat(auditLog).isInstanceOf(DbAuditLog.class);
        assertThat(confirmationBroker).isInstanceOf(DbConfirmationBroker.class);
    }

    @Test
    void aTokenOneInstanceIssuesIsKnownToTheOther() {
        TestClock clock = new TestClock(NOW);
        Relay instanceA = new Relay(RelaySettings.DEFAULT, clock, AuditLog.none(),
                new DbWorkflowTokenStore(tokenRepository, transactionManager, null));
        Relay instanceB = new Relay(RelaySettings.DEFAULT, clock, AuditLog.none(),
                new DbWorkflowTokenStore(tokenRepository, transactionManager, null));

        WorkflowGrant grant = instanceA.openWorkflow("owner-1", "conv-1", new Workflow("turn-1"),
                instanceA.gate("owner-1", "conv-1", null));

        assertThat(instanceA.resolve(grant.token())).isInstanceOf(WorkflowTokens.Resolution.Local.class);
        assertThat(instanceB.resolve(grant.token())).isInstanceOf(WorkflowTokens.Resolution.Elsewhere.class);

        instanceB.closeWorkflow("turn-1");

        assertThat(instanceA.resolve(grant.token())).isInstanceOf(WorkflowTokens.Resolution.Unknown.class);
    }

    private static final AgentInstance BEFORE = new AgentInstance("old", "boot-old");

    private Relay process(TestClock clock, AgentInstance self) {
        return new Relay(RelaySettings.DEFAULT, clock, AuditLog.none(),
                new DbWorkflowTokenStore(tokenRepository, transactionManager, self));
    }

    private static List<String> takenBy(Relay relay, String session, AgentInstance from) {
        return relay.takeOverWorkflows(session, from, name -> new WorkflowBinding("owner-1", session, name,
                relay.gate("owner-1", session, null), new Workflow("turn-1")));
    }

    @Test
    void theProcessThatLeftATokenNeitherRenewsItNorTakesItBack() {
        TestClock clock = new TestClock(NOW);
        Relay before = process(clock, BEFORE);
        AgentInstance self = new AgentInstance("new", "boot-new");
        Relay next = process(clock, self);
        WorkflowGrant grant = before.openWorkflow("owner-1", "conv-1", new Workflow("grant-1"), before.gate("owner-1", "conv-1", null));

        before.leaveWorkflow("grant-1");
        assertThat(takenBy(next, "conv-1", BEFORE)).containsExactly("grant-1");
        for (int tenMinutes = 0; tenMinutes < 12; tenMinutes++) {
            clock.advance(Duration.ofMinutes(10));
            before.renewHeld();
            next.renewHeld();
        }

        assertThat(before.holder(grant.token())).contains(self);
        assertThat(next.resolve(grant.token())).as("two hours on, renewed by the one that took it")
                .isInstanceOf(WorkflowTokens.Resolution.Local.class);
        next.closeWorkflow("grant-1");
        assertThat(before.resolve(grant.token())).isInstanceOf(WorkflowTokens.Resolution.Unknown.class);
        assertThat(next.resolve(grant.token())).isInstanceOf(WorkflowTokens.Resolution.Unknown.class);
    }

    @Test
    void onlyLiveTokensOfThatConversationAndThatProcessAreTaken_andOnlyOnce() {
        TestClock clock = new TestClock(NOW);
        Relay before = process(clock, BEFORE);
        before.openWorkflow("owner-1", "conv-1", new Workflow("lapsed"), before.gate("owner-1", "conv-1", null));
        clock.advance(RelaySettings.DEFAULT.tokenLifetime());
        before.openWorkflow("owner-1", "conv-1", new Workflow("grant-1"), before.gate("owner-1", "conv-1", null));
        before.openWorkflow("owner-1", "conv-2", new Workflow("other-conversation"), before.gate("owner-1", "conv-2", null));
        process(clock, new AgentInstance("old", "boot-later"))
                .openWorkflow("owner-1", "conv-1", new Workflow("other-process"), before.gate("owner-1", "conv-1", null));

        assertThat(takenBy(process(clock, new AgentInstance("new", "boot-new")), "conv-1", BEFORE)).containsExactly("grant-1");
        assertThat(takenBy(process(clock, new AgentInstance("third", "boot-third")), "conv-1", BEFORE)).isEmpty();
    }

    @Test
    void aTokenHeldForHoursStaysKnownToTheOtherInstanceWhoseSweepDeletesTheExpired() {
        TestClock clock = new TestClock(NOW);
        AgentInstance draining = new AgentInstance("old", "boot-old");
        Relay holder = new Relay(RelaySettings.DEFAULT, clock, AuditLog.none(),
                new DbWorkflowTokenStore(tokenRepository, transactionManager, draining));
        WorkflowTokenStore active = new DbWorkflowTokenStore(tokenRepository, transactionManager,
                new AgentInstance("new", "boot-new"));
        Relay other = new Relay(RelaySettings.DEFAULT, clock, AuditLog.none(), active);
        WorkflowGrant grant = holder.openWorkflow("owner-1", "conv-1", new Workflow("grant-1"),
                holder.gate("owner-1", "conv-1", null));
        WorkflowGrant taken = holder.openWorkflow("owner-1", "conv-1", new Workflow("grant-2"),
                holder.gate("owner-1", "conv-1", null));
        jdbc.update("DELETE FROM quring_workflow_token WHERE workflow_id = 'grant-2'");

        for (int tenMinutes = 0; tenMinutes < 6 * 8; tenMinutes++) {
            clock.advance(Duration.ofMinutes(10));
            holder.renewHeld();
            active.deleteExpired(clock.instant());
        }

        assertThat(other.holder(grant.token())).as("eight hours without one call").contains(draining);
        assertThat(holder.holder(grant.token())).as("its own").isEmpty();
        assertThat(other.holder(taken.token())).as("a token somebody took back is not brought to life").isEmpty();
    }

    @Test
    void onlyTheHashIsStored() {
        WorkflowGrant grant = relay.openWorkflow("owner-1", "conv-1", new Workflow("turn-1"), relay.gate("owner-1", "conv-1", null));

        List<String> stored = jdbc.queryForList("SELECT token_hash FROM quring_workflow_token", String.class);

        assertThat(stored).hasSize(1);
        assertThat(stored.get(0)).matches("[0-9a-f]{64}").isNotEqualTo(grant.token());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_workflow_token WHERE token_hash LIKE ?",
                Integer.class, "%" + grant.token() + "%")).isZero();
    }

    @Test
    void expiredTokensAreDeletedAndDeletingTwiceIsHarmless() {
        tokenStore.put(new WorkflowTokenStore.WorkflowRecord("a".repeat(64), "owner-1", "conv-1", "turn-1", NOW));
        tokenStore.put(new WorkflowTokenStore.WorkflowRecord("b".repeat(64), "owner-1", "conv-1", "turn-2",
                NOW.plus(Duration.ofMinutes(1))));

        tokenStore.deleteExpired(NOW);
        tokenStore.deleteExpired(NOW);

        assertThat(tokenStore.find("a".repeat(64))).isEmpty();
        assertThat(tokenStore.find("b".repeat(64))).hasValueSatisfying(r -> {
            assertThat(r.owner()).isEqualTo("owner-1");
            assertThat(r.workflowId()).isEqualTo("turn-2");
            assertThat(r.expiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(1)));
        });
    }

    @Test
    void auditLineLandsWithItsCellsAndNoText() {
        auditLog.record(entry(NOW, AuditEntry.Action.TOOL_CALL));

        Map<String, Object> row = jdbc.queryForMap("SELECT verb, session_id, actor, target, reason, arg_bytes, "
                + "result_bytes FROM quring_audit_log");
        assertThat(row).containsEntry("VERB", "TOOL_CALL")
                .containsEntry("SESSION_ID", "conv-1").containsEntry("ACTOR", "owner-1")
                .containsEntry("TARGET", "lookup").containsEntry("REASON", "OK");
        // 정수 칸의 자바 타입은 드라이버마다 다르다(Oracle 은 BigDecimal) — 값만 본다.
        assertThat(((Number) row.get("ARG_BYTES")).intValue()).isEqualTo(12);
        assertThat(((Number) row.get("RESULT_BYTES")).intValue()).isEqualTo(345);
    }

    @Test
    void aFailedAuditWriteNeverReachesTheCaller() {
        PlatformTransactionManager broken = mock(PlatformTransactionManager.class);
        when(broken.getTransaction(any())).thenThrow(new CannotCreateTransactionException("db down"));
        AuditLog failing = new DbAuditLog(null, broken, new UnkeptLimits());

        assertThatCode(() -> failing.record(entry(NOW, AuditEntry.Action.TOOL_CALL))).doesNotThrowAnyException();
        assertThatCode(() -> auditLog.record(new AuditEntry(NOW, null, null, null, null, null, null, null, null, null)))
                .doesNotThrowAnyException();
    }

    @Test
    void retentionDeletesByAgeOnlyAndLeavesItsOwnLine() {
        auditLog.record(entry(NOW.minus(Duration.ofDays(10)), AuditEntry.Action.TOOL_CALL));
        auditLog.record(entry(NOW.minus(Duration.ofDays(9)), AuditEntry.Action.TOOL_RESULT));
        auditLog.record(entry(NOW, AuditEntry.Action.TOOL_CALL));

        int deleted = retention.purgeBefore(NOW.minus(Duration.ofDays(5)));

        assertThat(deleted).isEqualTo(2);
        assertThat(jdbc.queryForList("SELECT verb FROM quring_audit_log ORDER BY verb", String.class))
                .containsExactly("AUDIT_LOG_PURGE", "TOOL_CALL");
        assertThat(jdbc.queryForObject("SELECT actor FROM quring_audit_log WHERE verb = 'AUDIT_LOG_PURGE'",
                String.class)).isEqualTo("audit-log-retention");
    }

    @Test
    void retentionKeepsEverythingWhenNoPeriodIsSet() {
        auditLog.record(entry(NOW.minus(Duration.ofDays(4000)), AuditEntry.Action.TOOL_CALL));

        retention.purgeExpired();

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_audit_log", Integer.class)).isEqualTo(1);
        assertThat(auditRepository).isNotNull();
    }
}
