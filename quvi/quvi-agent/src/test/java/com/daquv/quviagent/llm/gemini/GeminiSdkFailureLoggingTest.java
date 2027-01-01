package com.daquv.quviagent.llm.gemini;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.google.genai.errors.ApiException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import com.daquv.quviagent.llm.common.LlmException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 재시도·압축이 맡는 Gemini SDK 실패(429·5xx 같은 분류된 실패)는 ERROR 줄과 스택을 남기지 않는다. 시도마다
 * ERROR 가 쌓이면 정상 복구 경로가 장애처럼 보이고 알림이 오탐한다. 분류되지 않은 실패만 ERROR 로 남는다.
 */
@Isolated
class GeminiSdkFailureLoggingTest {

    private Logger logger;
    private Level previousLevel;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        logger = (Logger) LoggerFactory.getLogger(GeminiSdkDelegate.class);
        previousLevel = logger.getLevel();
        logger.setLevel(Level.DEBUG);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
        logger.setLevel(previousLevel);
    }

    @Test
    void aRateLimitIsClassifiedForTheRetryAndLeavesNoErrorLine() {
        RuntimeException failure = GeminiSdkDelegate.failureOf("structured call", "Gemini 응답 처리 실패: ",
                new RuntimeException(new ApiException(429, "RESOURCE_EXHAUSTED", "quota")));

        assertThat(failure).isInstanceOf(LlmException.class);
        assertThat(appender.list).noneMatch(e -> e.getLevel().isGreaterOrEqual(Level.WARN));
    }

    @Test
    void anUnclassifiedFailureIsStillLoggedAtErrorWithItsStack() {
        RuntimeException failure = GeminiSdkDelegate.failureOf("structured call", "Gemini 응답 처리 실패: ",
                new IllegalStateException("parser bug"));

        assertThat(failure).isNotInstanceOf(LlmException.class);
        assertThat(appender.list).anyMatch(e -> e.getLevel() == Level.ERROR && e.getThrowableProxy() != null);
    }
}
