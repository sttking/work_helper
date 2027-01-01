package com.daquv.quviagent.settings;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.coordination.LeaseService;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * invariant — the first start moves the earlier quvi's settings step by step in order: a step that finishes is marked and
 * never runs again; one that cannot finish (or fails) is left unmarked and continues alone at the next start, without
 * stopping the steps after it or the start itself; once every step is marked the deployment is marked and nothing runs;
 * only the instance holding the lease runs, the others do not wait; and a failure's message — which may carry a value —
 * is never logged.
 *
 * Rule: LLM-I27
 */
// 로그를 붙잡는다 — 옆 클래스가 Spring 컨텍스트를 띄우면 logback 이 다시 초기화되며 붙인 appender 가 떨어진다.
@Isolated
@SpringBootTest
class EarlierSettingsFirstStartTest {

    private static final String LEASE = "earlier-settings-first-import";

    @Autowired
    private DeploymentMarks marks;
    @Autowired
    private ObjectProvider<LeaseService> leases;
    @Autowired
    private JdbcTemplate jdbc;

    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private Logger logger;
    private final List<String> ran = new ArrayList<>();

    private class Step implements EarlierSettingStep {
        private final String key;
        private final BooleanSupplier work;

        Step(String key, BooleanSupplier work) {
            this.key = key;
            this.work = work;
        }

        @Override
        public String key() {
            return key;
        }

        @Override
        public boolean run() {
            ran.add(key);
            return work.getAsBoolean();
        }
    }

    @BeforeEach
    void noMarks() {
        clear();
        logs.start();
        logger = (Logger) LoggerFactory.getLogger(EarlierSettingsFirstStart.class);
        logger.addAppender(logs);
    }

    @AfterEach
    void detach() {
        logger.detachAppender(logs);
        clear();
    }

    @Test
    void everyStepIsMarkedAsItFinishesAndThenTheDeploymentIsAndNothingRunsAgain() {
        EarlierSettingsFirstStart start = start(new Step("a", () -> true), new Step("b", () -> true));

        assertThat(start.startOnce()).isZero();

        assertThat(ran).containsExactly("a", "b");
        assertThat(marks.has(EarlierSettingStep.markOf("a"))).isTrue();
        assertThat(marks.has(EarlierSettingStep.markOf("b"))).isTrue();
        assertThat(marks.has(EarlierSettingsFirstStart.MARK)).isTrue();

        ran.clear();
        start.startUnderLease();
        assertThat(ran).isEmpty();
    }

    @Test
    void aStepThatCannotFinishContinuesAloneAtTheNextStartAndTheOthersAreNotRunAgain() {
        boolean[] ready = {false};
        EarlierSettingsFirstStart start = start(new Step("a", () -> true), new Step("b", () -> ready[0]),
                new Step("c", () -> true));

        assertThat(start.startOnce()).isEqualTo(1);
        assertThat(ran).containsExactly("a", "b", "c");
        assertThat(marks.has(EarlierSettingStep.markOf("b"))).isFalse();
        assertThat(marks.has(EarlierSettingStep.markOf("c"))).as("a later step does not wait for it").isTrue();
        assertThat(marks.has(EarlierSettingsFirstStart.MARK)).isFalse();

        ran.clear();
        ready[0] = true;
        assertThat(start.startOnce()).isZero();
        assertThat(ran).containsExactly("b");
        assertThat(marks.has(EarlierSettingsFirstStart.MARK)).isTrue();
    }

    @Test
    void aStepThatFailsDoesNotStopTheStartOrTheStepsAfterItAndItsMessageIsNotLogged() {
        EarlierSettingsFirstStart start = start(
                new Step("a", () -> {
                    throw new DataAccessResourceFailureException("secret-value-in-the-message");
                }),
                new Step("b", () -> {
                    throw new IllegalStateException("another-secret-value");
                }),
                new Step("c", () -> true));

        assertThat(start.startOnce()).isEqualTo(2);

        assertThat(ran).containsExactly("a", "b", "c");
        assertThat(marks.has(EarlierSettingStep.markOf("c"))).isTrue();
        assertThat(marks.has(EarlierSettingsFirstStart.MARK)).isFalse();
        assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage)
                .anyMatch(m -> m.contains("step a") && m.contains("DataAccessResourceFailureException"))
                .anyMatch(m -> m.contains("step b") && m.contains("IllegalStateException"))
                .noneMatch(m -> m.contains("secret-value") || m.contains("another-secret"));
    }

    @Test
    void onlyTheInstanceHoldingTheLeaseRunsAndAnotherDoesNotWait() {
        LeaseService lease = leases.getIfAvailable();
        assertThat(lease).isNotNull();
        EarlierSettingsFirstStart start = start(new Step("a", () -> true));

        assertThat(lease.tryAcquire(LEASE, 60)).isTrue();
        try {
            start.startUnderLease();
        } finally {
            lease.release(LEASE);
        }
        assertThat(ran).as("the holder is another instance").isEmpty();
        assertThat(marks.has(EarlierSettingStep.markOf("a"))).isFalse();

        start.startUnderLease();
        assertThat(ran).containsExactly("a");
        assertThat(lease.isHeldBySelf(LEASE)).as("the lease is let go after the run").isFalse();
    }

    private EarlierSettingsFirstStart start(EarlierSettingStep... steps) {
        return new EarlierSettingsFirstStart(List.of(steps), marks, leases, false);
    }

    private void clear() {
        jdbc.update("DELETE FROM quring_deployment_setting WHERE setting_key LIKE 'settings.firstImport%'");
        jdbc.update("DELETE FROM quring_lease WHERE lease_key = ?", LEASE);
    }
}
