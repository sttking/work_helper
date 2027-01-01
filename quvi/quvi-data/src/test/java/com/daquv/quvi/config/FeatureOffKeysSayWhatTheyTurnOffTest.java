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
 * Purpose: invariant — 비면 기능이 꺼지는 quvi 키(작업 공간 디렉토리와 그 기준 디렉토리, 기동 때 등록할 API key)는 비었을 때 기동 로그의 설정 표면
 * 블록에 미설정임과 무엇이 꺼지는지를 남긴다. 철자가 틀린 키와 일부러 비운 키가 둘 다 흔적 없이 꺼지면 둘을 가를 수단이 없다.
 *
 * Rule: CB-I4
 */
// 옆 클래스가 Spring 컨텍스트를 띄우면 logback 이 다시 초기화되며 붙인 appender 가 떨어진다.
@Isolated
class FeatureOffKeysSayWhatTheyTurnOffTest {

    @Test
    void anEmptyFeatureOffKeyLogsThatItIsUnsetAndWhatItTurnsOff() {
        List<String> lines = capture(new MockEnvironment());

        assertThat(lines)
                .anyMatch(line -> line.contains("quvi.attachment-staging.dir = (미설정) — quvibot.workspace.dir 도 비면"))
                .anyMatch(line -> line.contains("quvi.quvibot.workspace.dir = (미설정) — attachment-staging.dir 의 형제"))
                .anyMatch(line -> line.contains("quvi.bootstrap-api-key.value = (미설정) — 기동 때 API key 를 등록하지 않는다"));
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
