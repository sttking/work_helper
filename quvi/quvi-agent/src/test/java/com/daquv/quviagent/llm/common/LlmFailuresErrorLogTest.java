package com.daquv.quviagent.llm.common;

import java.io.IOException;
import java.util.concurrent.CompletionException;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-10-29 분류되지 않은 provider 실패의 ERROR 줄이 문구만 남겨 stack trace 와 원인이 사라졌다(NPE 는
 * {@code null} 만 남았다, #2537). 호출 본문에서 남긴 실패가 {@code exceptionally} 에서 또 남아 한 번의 실패가 ERROR 두 줄로 셈해졌다(#2551).
 */
// 옆 클래스가 Spring 컨텍스트를 띄우면 logback 이 다시 초기화되며 붙인 ListAppender 가 떨어진다.
@Isolated
class LlmFailuresErrorLogTest {

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        logger = (Logger) LoggerFactory.getLogger(LlmFailures.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    @Test
    void anUnclassifiedFailureInsideTheCallIsLoggedWithItsStack() {
        NullPointerException npe = new NullPointerException();

        LlmFailures.translateCall("vLLM call failed", npe);

        assertThat(appender.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.ERROR);
            assertThat(event.getThrowableProxy()).isNotNull();
            assertThat(event.getThrowableProxy().getClassName()).isEqualTo(NullPointerException.class.getName());
        });
    }

    @Test
    void aFailureLoggedInsideTheCallIsNotLoggedAgainWhenItLeavesTheFuture() {
        RuntimeException fromCall = LlmFailures.translateCall("OpenRouter call failed", new IOException("socket closed"));

        RuntimeException out = LlmFailures.translate("OpenRouter API call failed", "OpenRouter API call failed: ",
                new CompletionException(fromCall));

        assertThat(appender.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.ERROR);
            assertThat(event.getThrowableProxy().getClassName()).isEqualTo(IOException.class.getName());
        });
        assertThat(out).hasMessage("OpenRouter API call failed: socket closed");
    }

    @Test
    void anUnclassifiedAsyncFailureIsLoggedWithItsStack() {
        IllegalStateException failure = new IllegalStateException("outer", new IOException("socket closed"));

        LlmFailures.translate("GPT API call failed", "GPT API 호출 실패: ", new CompletionException(failure));

        assertThat(appender.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.ERROR);
            assertThat(event.getThrowableProxy().getClassName()).isEqualTo(IllegalStateException.class.getName());
            assertThat(event.getThrowableProxy().getCause().getMessage()).isEqualTo("socket closed");
        });
    }
}
