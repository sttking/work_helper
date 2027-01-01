package com.daquv.quviagent.group;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.permission.TestPermissions;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * invariant — the first start tells the operator, in one log line, how many Universes had the Prospector on and how
 * many had their own Conversation Trigger limits, since neither is carried; the line has the counts and none of the
 * Universes' names, ids or values. Nothing is logged when no Universe had either, and a start that has already run
 * logs nothing again.
 *
 * Rule: PID-A1
 */
@Isolated
@SpringBootTest
class FirstStartLogsWhatItDoesNotCarryTest {

    @Autowired
    private GroupFirstStart firstStart;
    @Autowired
    private JdbcTemplate jdbc;

    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private Logger logger;

    @BeforeEach
    void quviDeployment() {
        TestPermissions.clear(jdbc);
        GroupRows.clear(jdbc);
        jdbc.update("DELETE FROM quvi_universe_config");
        jdbc.update("DELETE FROM quvi_universe");
        jdbc.update("DELETE FROM quring_deployment_setting WHERE setting_key = ?", GroupFirstStart.MARK);
        logger = (Logger) LoggerFactory.getLogger(GroupFirstStart.class);
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void detach() {
        logger.detachAppender(logs);
    }

    @Test
    void oneLineCountsTheUniversesAndNamesNoneOfThem() {
        universe(7, "Sales-Secret", null, 1, null, null, null);
        universe(8, "Finance-Secret", null, 0, 90, null, 4242);
        universe(9, "Ops-Secret", null, 1, null, null, null);
        universe(10, "Old-Secret", "DELETING", 1, 15, 5, 3);

        firstStart.makeOnce();

        List<String> lines = notCarried();
        assertThat(lines).hasSize(1);
        assertThat(lines.get(0)).contains("2 Universe(s) had the Prospector on", "1 Universe(s) had their own")
                .doesNotContain("Secret", "7", "8", "9", "10", "90", "4242");
    }

    @Test
    void nothingIsLoggedWhenNoUniverseHadEither() {
        universe(7, "Sales", null, null, null, null, null);
        universe(8, "Finance", null, 0, null, null, null);

        firstStart.makeOnce();

        assertThat(notCarried()).isEmpty();
    }

    @Test
    void aStartThatAlreadyRanLogsNothingAgain() {
        universe(7, "Sales", null, 1, null, null, null);
        firstStart.makeOnce();
        logs.list.clear();

        firstStart.makeOnce();

        assertThat(notCarried()).isEmpty();
    }

    private List<String> notCarried() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage)
                .filter(m -> m.contains("earlier settings not carried")).toList();
    }

    private void universe(long id, String name, String status, Integer prospector, Integer cronMinutes,
                          Integer apiSeconds, Integer apiPerHour) {
        jdbc.update("INSERT INTO quvi_universe (universe_id, name, status) VALUES (?, ?, ?)", id, name, status);
        jdbc.update("INSERT INTO quvi_universe_config (universe_id, prospector_enabled,"
                + " trigger_min_cron_interval_minutes, trigger_api_min_interval_seconds, trigger_api_max_per_hour)"
                + " VALUES (?, ?, ?, ?, ?)", id, prospector, cronMinutes, apiSeconds, apiPerHour);
    }
}
