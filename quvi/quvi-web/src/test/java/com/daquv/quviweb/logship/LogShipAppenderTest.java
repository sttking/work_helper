package com.daquv.quviweb.logship;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;

/**
 * invariant — a log event is one queued entry, its exception root cause first and cut from the end, so one failure is one
 * line a lookup can match; and with push off (url or key empty) no line is built or queued — nobody drains it.
 *
 * Rule: OBS-I10
 */
class LogShipAppenderTest {

    private static final String PATTERN = "%d{yyyy-MM-dd HH:mm:ss.SSS} %-5level [%thread] [] %logger{36} - "
            + "%replace(%msg){'[\\r\\n]+', ' '}%n";

    private final LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
    private final Logger logger = context.getLogger("logship.appender.test");
    private LogShipAppender appender;

    @BeforeEach
    void setUp() {
        logger.setAdditive(false);
        drain();
    }

    @AfterEach
    void tearDown() {
        if (appender != null) {
            logger.detachAppender(appender);
            appender.stop();
        }
        drain();
    }

    private void attach(String url, String key) {
        appender = new LogShipAppender();
        appender.setContext(context);
        appender.setPattern(PATTERN);
        appender.setUrl(url);
        appender.setKey(key);
        appender.start();
        logger.addAppender(appender);
    }

    private static List<String> drain() {
        List<String> lines = new ArrayList<>();
        LogShipQueue.drainTo(lines, Integer.MAX_VALUE);
        LogShipQueue.drainDropped();
        return lines;
    }

    @Test
    void anEventWithAnExceptionIsOneEntryWithTheRootCauseBeforeTheWrapper() {
        attach("http://quring-agent", "k");

        logger.warn("input carried\nforged second line",
                new IllegalStateException("wrapper", new IllegalArgumentException("root cause here")));

        List<String> lines = drain();
        assertThat(lines).singleElement().satisfies(line -> {
            assertThat(line).contains("WARN").contains("input carried forged second line");
            assertThat(line.indexOf("root cause here")).isPositive().isLessThan(line.indexOf("wrapper"));
        });
    }

    @Test
    void anEntryIsCutFromItsEndAtTheCap() {
        attach("http://quring-agent", "k");

        logger.info("x".repeat(LogShipAppender.MAX_ENTRY_CHARS * 2));

        assertThat(drain()).singleElement().satisfies(line -> {
            assertThat(line).hasSize(LogShipAppender.MAX_ENTRY_CHARS).endsWith("...[truncated]");
        });
    }

    @Test
    void withEitherOfUrlOrKeyEmptyNothingIsQueued() {
        for (String[] off : new String[][] {{"", "k"}, {"http://quring-agent", ""}, {"http://quring-agent", " "}}) {
            attach(off[0], off[1]);

            logger.error("this must not be queued", new RuntimeException("boom"));

            assertThat(drain()).as("url=%s key=%s", off[0], off[1].isBlank() ? "" : "set").isEmpty();
            logger.detachAppender(appender);
            appender.stop();
        }
    }
}
