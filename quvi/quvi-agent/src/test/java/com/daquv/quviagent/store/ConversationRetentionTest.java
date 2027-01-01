package com.daquv.quviagent.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quviagent.relay.AuditLog;

/**
 * invariant — the conversation retention period is off by default and, once set, deletes only a conversation in which
 * nothing falls inside the period (start, end, turns, events, participants), whole: its turns with their steps, model
 * calls and long texts, its events and participants. A conversation still in use or with a running turn is kept entire,
 * and a run that deleted something leaves one Audit Log line.
 *
 * Rule: TR-C5
 */
@SpringBootTest
class ConversationRetentionTest {

    private static final Instant NOW = Instant.parse("2026-12-19T00:00:00Z");

    @PersistenceContext
    private EntityManager em;
    @Autowired
    private QuringSessionRepository sessions;
    @Autowired
    private QuringWorkflowRepository workflows;
    @Autowired
    private QuringNodeRepository nodes;
    @Autowired
    private QuringSessionMemberRepository members;
    @Autowired
    private QuringEventRepository events;
    @Autowired
    private QuringTextStoreRepository texts;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private AuditLog audit;
    @Autowired
    private JdbcTemplate jdbc;

    private final AtomicInteger days = new AtomicInteger();
    private final AtomicReference<Instant> clock = new AtomicReference<>(NOW);
    private ConversationRetention retention;

    @BeforeEach
    void clean() {
        for (String t : List.of("quring_message_reaction", "quring_event", "quring_node", "quring_workflow", "quring_session_member",
                "quring_session_pc_net", "quring_pc_call", "quring_session_remote_dir", "quring_session", "quring_audit_log", "quring_generation", "quring_text_store", "quring_tool_result")) {
            jdbc.update("DELETE FROM " + t);
        }
        days.set(0);
        clock.set(NOW);
        retention = new ConversationRetention(em, audit, transactionManager, retentionClock(), days::get,
                Duration.ZERO, Duration.ZERO);
    }

    @Test
    void nothingIsDeletedUntilAPeriodIsSet() {
        conversation("old", 400, 400, "completed");

        assertThat(retention.sweep()).isZero();

        assertThat(count("quring_session")).isEqualTo(1);
        assertThat(count("quring_workflow")).isEqualTo(1);
        assertThat(count("quring_audit_log")).isZero();
    }

    @Test
    void anIdleConversationGoesWholeWithItsTurnsStepsTextsEventsAndParticipants() {
        conversation("old", 400, 400, "completed");
        conversation("fresh", 1, 1, "completed");
        jdbc.update("INSERT INTO quring_session_pc_net (session_id, turned_on_at) VALUES ('old', ?)", at(400));
        jdbc.update("INSERT INTO quring_session_pc_net (session_id, turned_on_at) VALUES ('fresh', ?)", at(1));
        for (String id : List.of("old", "fresh")) {
            jdbc.update("INSERT INTO quring_session_remote_dir (session_id, alias, host, dir, attached_at) VALUES (?, 'app', 'box-1', '/srv', ?)",
                    id, at("old".equals(id) ? 400 : 1));
        }
        for (String[] call : new String[][] {{"old", "call-old", "400"}, {"fresh", "call-fresh", "1"}}) {
            jdbc.update("INSERT INTO quring_pc_call (call_id, session_id, user_id, server_name, call_kind, target, status, unasked,"
                    + " created_at, expires_at) VALUES (?, ?, 'u', 'srv', 'k', 't', 'done', 0, ?, ?)", call[1], call[0],
                    at(Integer.parseInt(call[2])), at(Integer.parseInt(call[2])));
            jdbc.update("INSERT INTO quring_text_store (entity_type, entity_id, field_name, seq, content) VALUES ('pc_call', ?, 'arguments', 0, '{}')",
                    call[1]);
        }
        for (String id : List.of("old", "fresh")) {
            jdbc.update("INSERT INTO quring_tool_result (result_id, session_id, workflow_id, call_id, user_id, server_nm, tool_nm,"
                    + " created_at) VALUES (?, ?, ?, 'c', 'u', 'erp', 'ListOrders', ?)", id + "-r", id, id + "-w1", at(1));
            jdbc.update("INSERT INTO quring_text_store (entity_type, entity_id, field_name, seq, content) VALUES ('tool_result', ?, 'result', 0, '{}')",
                    id + "-r");
        }
        for (String id : List.of("old", "fresh")) {
            jdbc.update("INSERT INTO quring_message_reaction (reaction_id, session_id, workflow_id, entry_id, user_id, emoji,"
                    + " created_at) VALUES (?, ?, ?, 'e', 'u', 'heart', ?)", id + "-x", id, id + "-w1", at(1));
        }
        days.set(30);

        assertThat(retention.sweep()).isEqualTo(1);

        assertThat(jdbc.queryForList("SELECT reaction_id FROM quring_message_reaction", String.class))
                .as("a reaction goes with its message").containsExactly("fresh-x");
        assertThat(jdbc.queryForList("SELECT result_id FROM quring_tool_result", String.class))
                .as("a result kept for a Tool Screen goes with its turn").containsExactly("fresh-r");
        assertThat(jdbc.queryForList("SELECT session_id FROM quring_session_pc_net", String.class)).containsExactly("fresh");
        assertThat(jdbc.queryForList("SELECT session_id FROM quring_session_remote_dir", String.class))
                .as("its remote servers go with it").containsExactly("fresh");
        assertThat(jdbc.queryForList("SELECT call_id FROM quring_pc_call", String.class)).containsExactly("call-fresh");
        assertThat(jdbc.queryForList("SELECT entity_id FROM quring_text_store WHERE entity_type = 'pc_call'", String.class))
                .as("the call's long text goes with it").containsExactly("call-fresh");

        assertThat(jdbc.queryForList("SELECT session_id FROM quring_session", String.class)).containsExactly("fresh");
        assertThat(jdbc.queryForList("SELECT workflow_id FROM quring_workflow", String.class))
                .containsExactly("fresh-w1");
        assertThat(jdbc.queryForList("SELECT node_id FROM quring_node", String.class)).containsExactly("fresh-n1");
        assertThat(jdbc.queryForList("SELECT entity_id FROM quring_text_store", String.class))
                .containsExactlyInAnyOrder("fresh-w1", "fresh-n1", "call-fresh", "fresh-r");
        assertThat(jdbc.queryForList("SELECT session_id FROM quring_event", String.class)).containsExactly("fresh");
        assertThat(jdbc.queryForList("SELECT session_id FROM quring_session_member", String.class))
                .containsExactly("fresh");
    }

    @Test
    void aConversationStillInUseIsKeptEntireOldTurnsIncluded() {
        conversation("going", 400, 400, "completed");
        // 오래된 대화에 최근 턴이 이어졌다 — 대화는 갱신되고 새 턴이 선다.
        jdbc.update("UPDATE quring_session SET updated_at = ? WHERE session_id = 'going'", at(2));
        workflow("going", "going-w2", 2, "completed", 2);
        days.set(30);

        assertThat(retention.sweep()).isZero();

        assertThat(count("quring_workflow")).isEqualTo(2);
        assertThat(count("quring_session")).isEqualTo(1);
        assertThat(count("quring_event")).isEqualTo(1);
    }

    @Test
    void aRecentEventOrParticipantKeepsTheConversation() {
        conversation("talked", 400, 400, "completed");
        conversation("joined", 400, 400, "completed");
        jdbc.update("UPDATE quring_event SET created_at = ? WHERE session_id = 'talked'", at(2));
        jdbc.update("UPDATE quring_session_member SET joined_at = ? WHERE session_id = 'joined'", at(2));
        days.set(30);

        assertThat(retention.sweep()).isZero();

        assertThat(count("quring_session")).isEqualTo(2);
    }

    @Test
    void aRunningTurnIsNeverDeletedEvenInAnOldConversation() {
        conversation("stuck", 400, 400, "running");
        days.set(30);

        assertThat(retention.sweep()).isZero();

        assertThat(count("quring_session")).isEqualTo(1);
        assertThat(count("quring_workflow")).isEqualTo(1);
    }

    @Test
    void aRunThatDeletedSomethingLeavesOneLineAndAnEmptyRunLeavesNone() {
        days.set(30);
        assertThat(retention.sweep()).isZero();
        assertThat(count("quring_audit_log")).as("nothing to delete, nothing recorded").isZero();

        conversation("a", 400, 400, "completed");
        conversation("b", 400, 400, "completed");
        retention.sweep();

        assertThat(jdbc.query("SELECT actor, verb, target FROM quring_audit_log",
                (rs, i) -> rs.getString(1) + " " + rs.getString(2) + " " + rs.getString(3)))
                .containsExactly("conversation-retention CONVERSATION_PURGE sessions:2.turns:2");
        assertThat(jdbc.queryForObject("SELECT reason FROM quring_audit_log", String.class))
                .startsWith("before:2026-11-19");
    }

    @Test
    void theRunIsSpacedByItsIntervalAndAPeriodChangeFromTheScreenStandsAtTheNextRun() {
        ConversationRetention spaced = new ConversationRetention(em, audit, transactionManager, retentionClock(),
                days::get, Duration.ofHours(1), Duration.ofMinutes(10));
        conversation("old", 400, 400, "completed");
        days.set(30);

        assertThat(spaced.sweep()).as("before the first delay").isZero();
        clock.set(NOW.plus(Duration.ofMinutes(11)));
        assertThat(spaced.sweep()).isEqualTo(1);

        conversation("later", 400 + 1, 400 + 1, "completed");
        clock.set(NOW.plus(Duration.ofMinutes(30)));
        assertThat(spaced.sweep()).as("inside the interval").isZero();
        clock.set(NOW.plus(Duration.ofMinutes(80)));
        assertThat(spaced.sweep()).isEqualTo(1);
    }

    @Test
    void aLongConversationAndMoreConversationsThanOnePageAreAllTaken() {
        conversation("big", 400, 400, "completed");
        for (int i = 2; i <= 120; i++) {
            workflow("big", "big-w" + i, i, "completed", 400);
        }
        for (int i = 0; i < 105; i++) {
            LocalDateTime then = LocalDateTime.ofInstant(NOW, ZoneOffset.UTC).minusDays(400);
            sessions.save(QuringSession.builder().sessionId("s" + i).userId("u").sessionStatus("active")
                    .orchestratorAdapter("a").orchestratorSessionId("o" + i).now(then).build());
        }
        days.set(30);

        assertThat(retention.sweep()).isEqualTo(106);

        assertThat(count("quring_session")).isZero();
        assertThat(count("quring_workflow")).isZero();
        assertThat(count("quring_node")).isZero();
        assertThat(count("quring_text_store")).isZero();
    }

    private Clock retentionClock() {
        return new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return clock.get();
            }
        };
    }

    // ===== 돕는 것 =====

    private LocalDateTime at(int daysAgo) {
        return LocalDateTime.ofInstant(NOW, ZoneOffset.UTC).minusDays(daysAgo);
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }

    /** 한 대화 — 턴 하나와 그 Node, 긴 글, 사건, 참가자가 모두 {@code daysAgo} 일 전이다. */
    private void conversation(String id, int sessionDaysAgo, int turnDaysAgo, String status) {
        sessions.save(QuringSession.builder().sessionId(id).userId("u").sessionStatus("active")
                .orchestratorAdapter("a").orchestratorSessionId("o-" + id).now(at(sessionDaysAgo)).build());
        workflow(id, id + "-w1", 1, status, turnDaysAgo);
        events.save(QuringEvent.builder().eventId("e-" + id).sessionId(id).eventNo(1).workflowId(id + "-w1")
                .eventType("message.started").targetId("m-" + id).createdAt(at(turnDaysAgo)).build());
        members.save(QuringSessionMember.builder().sessionId(id).memberId("u").kind("person")
                .joinedAt(at(sessionDaysAgo)).build());
    }

    private void workflow(String session, String id, int seq, String status, int daysAgo) {
        workflows.save(QuringWorkflow.builder().workflowId(id).sessionId(session).workflowSeq(seq)
                .workflowType("AGENT").workflowStatus(status).workflowStart(at(daysAgo)).userId("u").build());
        if (!status.equals("running")) {
            jdbc.update("UPDATE quring_workflow SET workflow_end = ? WHERE workflow_id = ?", at(daysAgo), id);
        }
        String node = id.replace("-w", "-n");
        nodes.save(QuringNode.builder().nodeId(node).workflowId(id).nodeSeq(1).sourceId("src-" + node)
                .nodeName("llmCall").nodeStatus("completed").nodeStart(at(daysAgo)).build());
        texts.save(new QuringTextStore("workflow", id, "m1", 0, "question"));
        texts.save(new QuringTextStore("node", node, "body", 0, "{}"));
    }
}
