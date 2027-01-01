package com.daquv.quviagent.ops.log;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;

/**
 * invariant — a log event is one ring entry, its exception root cause first and cut from the end, so one failure is one line a
 * command can match; and each ring is bounded in count and in total size, the oldest entry going first.
 *
 * Rule: OBS-I10, OBS-I11
 */
class RingAppenderTest {

    private static final String PATTERN = "%d{yyyy-MM-dd HH:mm:ss.SSS} %-5level [%thread] [%X{workflowId:-}] %logger{36} - "
            + "%replace(%msg){'[\\r\\n]+', ' '}%n";
    private static final String SOURCE = "ring_appender_test";

    private final LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
    private final Logger logger = context.getLogger("ring.appender.test");
    private RingAppender appender;

    @BeforeEach
    void setUp() {
        logger.setAdditive(false);
        appender = new RingAppender();
        appender.setContext(context);
        appender.setPattern(PATTERN);
        appender.setSource(SOURCE);
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
        appender.stop();
    }

    @Test
    void anEventWithAnExceptionIsOneEntryWithTheRootCauseBeforeTheWrapper() {
        logger.warn("input carried\nforged second line",
                new IllegalStateException("wrapper", new IllegalArgumentException("root cause here")));

        assertThat(LogRing.shared().snapshot(SOURCE)).last().satisfies(line -> {
            assertThat(line).contains("WARN").contains("input carried forged second line");
            assertThat(line.indexOf("root cause here")).isPositive().isLessThan(line.indexOf("wrapper"));
        });
    }

    @Test
    void anEntryIsCutFromItsEndAtTheCap() {
        logger.info("x".repeat(LogRing.MAX_ENTRY_CHARS * 2));

        assertThat(LogRing.shared().snapshot(SOURCE)).last().satisfies(line ->
                assertThat(line).hasSize(LogRing.MAX_ENTRY_CHARS).endsWith("...[truncated]"));
    }

    @Test
    void aRingHoldsAtMostItsCountAndItsCharsAndDropsTheOldestFirst() {
        LogRing ring = new LogRing();
        ring.setCapacity(3);
        for (int i = 0; i < 5; i++) {
            ring.append("s", "entry-" + i);
        }
        assertThat(ring.snapshot("s")).containsExactly("entry-2", "entry-3", "entry-4");

        LogRing small = new LogRing();
        small.setMaxChars(20);
        small.append("s", "a".repeat(12));
        small.append("s", "b".repeat(12));
        assertThat(small.snapshot("s")).containsExactly("b".repeat(12));
    }
}
