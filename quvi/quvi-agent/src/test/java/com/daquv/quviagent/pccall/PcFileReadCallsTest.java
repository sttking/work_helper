package com.daquv.quviagent.pccall;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.LocalDateTime;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.relay.PcFileReads;

/**
 * invariant — a conversation counts as having read a PC file from the moment such a read may have run, for as long as its calls
 * are kept, and so does a conversation that was handed work from it. A command on the PC is such a read, for its output may hold a file.
 * A read that was refused, and any other PC call, does not count.
 *
 * Rule: PCF-I14
 */
@SpringBootTest
class PcFileReadCallsTest {

    private static final LocalDateTime AT = LocalDateTime.of(2026, 12, 27, 0, 0);

    @Autowired
    private PcFileReads reads;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    @AfterEach
    void clear() {
        jdbc.update("DELETE FROM quring_pc_call WHERE session_id LIKE 'pcf-%'");
        jdbc.update("DELETE FROM quring_session WHERE session_id LIKE 'pcf-%'");
    }

    private void session(String id, String parent) {
        jdbc.update("INSERT INTO quring_session (session_id, user_id, session_status, orchestrator_adapter, "
                + "orchestrator_session_id, session_start, updated_at, parent_session_id) "
                + "VALUES (?, 'ada', 'active', 'nativeloop', ?, ?, ?, ?)", id, id, Timestamp.valueOf(AT),
                Timestamp.valueOf(AT), parent);
    }

    private void call(String session, String kind, String status) {
        jdbc.update("INSERT INTO quring_pc_call (call_id, session_id, user_id, server_name, call_kind, target, status, unasked, "
                + "created_at, expires_at) VALUES (?, ?, 'ada', 'pc', ?, 'pc', ?, 0, ?, ?)", session + "-" + kind + "-" + status,
                session, kind, status, Timestamp.valueOf(AT), Timestamp.valueOf(AT.plusMinutes(10)));
    }

    @Test
    void aReadThatRanCountsAndOneThatWasRefusedDoesNot() {
        session("pcf-a", null);
        call("pcf-a", PcCalls.PC_FILE_READ, "rejected");
        call("pcf-a", PcCalls.PC_FILE_READ, "pending");
        call("pcf-a", PcCalls.REMOTE_EXEC, "done");
        assertThat(reads.hasRead("pcf-a")).isFalse();

        call("pcf-a", PcCalls.PC_FILE_READ, "done");
        assertThat(reads.hasRead("pcf-a")).isTrue();
    }

    @Test
    void aReadWhoseResultIsNotKnownCounts() {
        session("pcf-b", null);
        call("pcf-b", PcCalls.PC_FILE_READ, "failed");

        assertThat(reads.hasRead("pcf-b")).isTrue();
    }

    @Test
    void aCommandThatRanOnThePcCountsAndOneThatWasRefusedDoesNot() {
        session("pcf-c", null);
        call("pcf-c", PcCalls.PC_SHELL_RUN, "rejected");
        call("pcf-c", PcCalls.PC_SHELL_STOP, "done");
        assertThat(reads.hasRead("pcf-c")).isFalse();

        call("pcf-c", PcCalls.PC_SHELL_RUN, "done");
        assertThat(reads.hasRead("pcf-c")).isTrue();
    }

    @Test
    void aConversationHandedWorkFromOneThatHasReadCountsToo() {
        session("pcf-top", null);
        session("pcf-mid", "pcf-top");
        session("pcf-low", "pcf-mid");
        call("pcf-top", PcCalls.PC_FILE_READ, "done");

        assertThat(reads.hasRead("pcf-low")).isTrue();
        assertThat(reads.hasRead(null)).isFalse();
        assertThat(reads.hasRead("pcf-other")).isFalse();
    }
}
