package com.daquv.quviagent.store;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.coordination.AgentInstance;

/**
 * invariant — the people whose app a process must keep are those of the turns it runs itself: who started the turn and whose
 * conversation it is, not those of another process's turns or of turns that ended.
 *
 * Rule: SHL-C20
 */
@SpringBootTest
class PeopleRunningHereTest {

    @Autowired
    private SessionStore store;
    @Autowired
    private AgentInstance self;
    @Autowired
    private JdbcTemplate jdbc;

    @AfterEach
    void forget() {
        jdbc.update("DELETE FROM quring_workflow WHERE workflow_id LIKE 'prh-%'");
        jdbc.update("DELETE FROM quring_session WHERE session_id LIKE 'prh-%'");
    }

    private void turn(String id, String maker, String by, String status, String boot) {
        jdbc.update("INSERT INTO quring_session (session_id, user_id, session_status, orchestrator_adapter, "
                + "orchestrator_session_id, session_start, updated_at) "
                + "VALUES (?, ?, 'active', 'nativeloop', ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)", id, maker, id);
        jdbc.update("INSERT INTO quring_workflow (workflow_id, session_id, user_id, workflow_seq, workflow_type, workflow_status, "
                + "workflow_start, owner_instance, owner_boot_id) VALUES (?, ?, ?, 1, 'AGENT', ?, CURRENT_TIMESTAMP, ?, ?)",
                id, id, by, status, self.instanceId(), boot);
    }

    @Test
    void onlyThePeopleOfTurnsThisProcessRuns() {
        turn("prh-room", "prh-maker", "prh-guest", "running", self.bootId());
        turn("prh-ended", "prh-done", "prh-done", "completed", self.bootId());
        turn("prh-other", "prh-elsewhere", "prh-elsewhere", "running", "another-boot");

        assertThat(store.peopleRunningHere()).filteredOn(p -> p.startsWith("prh-"))
                .containsExactlyInAnyOrder("prh-maker", "prh-guest");
    }
}
