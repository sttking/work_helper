package com.daquv.quviagent.account;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quviagent.relay.AuditLog;

/**
 * boundary — the idle time and the concurrent login limit an operator saved on the quvi-data beside quring (its
 * deployment row) are the terms of the sessions quring opens; a column left empty falls to quring's own default.
 * Extending a session answers the idle time it opened with, whatever was saved since.
 * A person's second-factor enrolment set to be reset at start is gone after it, and an unknown id is skipped.
 *
 * Rule: PID-I9, AR-I27, AR-I28
 */
// 설정을 ScreenIdleClockTest 와 같게 둔다 — 하나라도 다르면 context 가 하나 더 뜬다.
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "test.mcp-server.url=https://data.example/mcp/data", "quvi.agent.login.concurrent-limit=2",
        "quvi.agent.login.pause.max-failures=2", "quvi.agent.login.timeout-sweep-ms=3600000"})
@AutoConfigureMockMvc
class DeploymentLoginTermsTest {

    private static final String USER = "terms-user";

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private LoginSessions sessions;
    @Autowired
    private QuringUserRepository users;
    @Autowired
    private QuringUserSecondFactorRepository factors;
    @Autowired
    private QuringUserRecoveryCodeRepository recoveryCodes;
    @Autowired
    private PlatformTransactionManager txm;

    @BeforeEach
    @AfterEach
    void clean() {
        jdbc.update("DELETE FROM quvi_universe_config WHERE universe_id = 0");
        jdbc.update("DELETE FROM quvi_login_session WHERE user_id = ?", USER);
        jdbc.update("DELETE FROM quvi_user_second_factor WHERE user_id = ?", USER);
        jdbc.update("DELETE FROM quvi_user_recovery_code WHERE user_id = ?", USER);
        jdbc.update("DELETE FROM quvi_user WHERE user_id = ?", USER);
    }

    @Test
    void anOperatorsIdleTimeIsTheNewSessionsAndAnEmptyColumnTakesTheDefault() {
        open();
        assertThat(idleSecondsOfNewest()).as("no deployment row: the default two hours").isEqualTo(7200);

        setRow(7, null);
        open();
        assertThat(idleSecondsOfNewest()).isEqualTo(420);

        setRow(null, null);
        open();
        assertThat(idleSecondsOfNewest()).as("a saved empty is the default again").isEqualTo(7200);
    }

    @Test
    void aSavedIdleTimeDoesNotReachASessionAlreadyOpen() {
        String before = open();

        setRow(7, null);
        String lowered = open();
        assertThat(sessions.extend(before)).as("opened before the limit was lowered").contains(7200);
        assertThat(sessions.extend(lowered)).contains(420);

        setRow(1440, null);
        assertThat(sessions.extend(lowered)).as("opened before the limit was raised").contains(420);
    }

    @Test
    void anIdleTimeOutsideTheAllowedRangeIsNotTaken() {
        setRow(3, null);
        open();
        assertThat(idleSecondsOfNewest()).isEqualTo(7200);

        setRow(1441, null);
        open();
        assertThat(idleSecondsOfNewest()).isEqualTo(7200);
    }

    @Test
    void anOperatorsConcurrentLimitPushesOutTheOldestAndAnEmptyOneTakesTheDefault() {
        setRow(null, 1);
        open();
        open();
        assertThat(endings()).as("limit 1 from the deployment row, though the default allows 2")
                .containsExactly("pushed_out", null);

        setRow(null, null);
        jdbc.update("DELETE FROM quvi_login_session WHERE user_id = ?", USER);
        open();
        open();
        assertThat(endings()).as("the default limit 2 holds both").containsExactly(null, null);
        open();
        assertThat(endings()).containsExactly("pushed_out", null, null);
    }

    @Test
    void aPersonNamedToBeResetLosesTheirSecondFactorAndRecoveryCodesAtStart() {
        jdbc.update("INSERT INTO quvi_user (user_id, user_pwd, user_nm, must_change_password, link_entry_allowed,"
                + " ui_probe_allowed) VALUES (?, 'x', ?, 0, 0, 0)", USER, USER);
        jdbc.update("INSERT INTO quvi_user_second_factor (user_id, factor_type, secret_enc, status, last_step)"
                + " VALUES (?, 'TOTP', 'sealed', 'ACTIVE', 0)", USER);
        jdbc.update("INSERT INTO quvi_user_recovery_code (user_id, code_hash) VALUES (?, 'h')", USER);

        new SecondFactorStartupReset(users, factors, recoveryCodes, AuditLog.none(), txm, " no-such-user , " + USER)
                .run(null);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_user_second_factor WHERE user_id = ?",
                Integer.class, USER)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_user_recovery_code WHERE user_id = ?",
                Integer.class, USER)).isZero();
    }

    // 같은 순간에 열린 두 세션은 오래된 쪽이 정해지지 않는다 — 열린 시각이 겹치지 않게 한다.
    private String open() {
        String cookie = sessions.open(USER);
        try {
            Thread.sleep(5);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return cookie;
    }

    private void setRow(Integer idleMinutes, Integer limit) {
        jdbc.update("DELETE FROM quvi_universe_config WHERE universe_id = 0");
        jdbc.update("INSERT INTO quvi_universe_config (universe_id, login_idle_minutes, login_concurrent_limit)"
                + " VALUES (0, ?, ?)", idleMinutes, limit);
    }

    private int idleSecondsOfNewest() {
        return jdbc.queryForObject("SELECT idle_seconds FROM quvi_login_session WHERE user_id = ?"
                + " ORDER BY opened_at DESC, login_session_id DESC FETCH FIRST 1 ROWS ONLY", Integer.class, USER);
    }

    private List<String> endings() {
        return jdbc.queryForList("SELECT ending FROM quvi_login_session WHERE user_id = ?"
                + " ORDER BY opened_at, login_session_id", String.class, USER);
    }
}
