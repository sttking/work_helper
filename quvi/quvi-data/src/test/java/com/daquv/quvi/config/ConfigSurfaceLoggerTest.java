package com.daquv.quvi.config;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;
import org.springframework.mock.env.MockEnvironment;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 비밀 키는 값이 무엇이든 기동 로그에 값이 남지 않고 설정 여부만 남는다.
 *
 * Rule: CB-I5
 */
// 옆 클래스가 Spring 컨텍스트를 띄우면 logback 이 다시 초기화되며 붙인 appender 가 떨어진다.
@Isolated
class ConfigSurfaceLoggerTest {

    private static final String SENTINEL = "s3cr3t-do-not-log-0123456789";

    @Test
    void secretKeysNeverPutTheirValueInTheStartupLog() {
        MockEnvironment env = new MockEnvironment();
        ConfigSurface.all().stream().filter(ConfigSurface.Key::secret)
                .forEach(k -> env.setProperty(k.name(), SENTINEL));

        List<String> lines = capture(env);

        assertThat(lines).noneMatch(line -> line.contains(SENTINEL));
        assertThat(lines).anyMatch(line -> line.contains("quvi.bootstrap-api-key.value = (설정됨)"));
    }

    // Purpose: refactor-safety — 기본값이 ${ENV:기본값} 원문인 키도 기본값 그대로면 "(기본값)" 표시가 붙는다.
    @Test
    void placeholderDefaultKeyIsMarkedDefaultOnlyWhileUntouched() {
        List<String> untouched = capture(new MockEnvironment().withProperty("quvi.ui-language", "ko"));
        List<String> changed = capture(new MockEnvironment().withProperty("quvi.ui-language", "en"));

        assertThat(untouched).anyMatch(line -> line.contains("quvi.ui-language = ko  (기본값)"));
        assertThat(changed).anyMatch(line -> line.contains("quvi.ui-language = en"))
                .noneMatch(line -> line.contains("quvi.ui-language = en  (기본값)"));
    }

    private static List<String> capture(MockEnvironment env) {
        Logger logger = (Logger) LoggerFactory.getLogger(ConfigSurfaceLogger.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            new ConfigSurfaceLogger(env).logResolvedSurface();
            return appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
        } finally {
            logger.detachAppender(appender);
        }
    }
}
