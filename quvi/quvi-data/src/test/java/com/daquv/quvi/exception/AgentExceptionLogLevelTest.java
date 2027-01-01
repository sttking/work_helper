package com.daquv.quvi.exception;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.daquv.quvi.exception.agent.FatalAgentException;
import com.daquv.quvi.exception.agent.UserActionRequiredException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-10-29 (#2551) 사용자에게 쓴 문구로 끝나는 agent 실패(사용자 행동 요구·4xx 거절)까지
 * 모두 ERROR 와 스택으로 남아 ERROR 로그가 진짜 결함을 덮었다. 그런 실패는 스택 없는 WARN 이고, 원문을 감춘
 * 실패만 ERROR 와 스택을 남긴다.
 */
// 옆 클래스가 Spring 컨텍스트를 띄우면 logback 이 다시 초기화되며 붙인 appender 가 떨어진다.
@Isolated
class AgentExceptionLogLevelTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();
    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        logger = (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    @Test
    void userActionRequiredIsWarnWithoutStack() {
        handler.handleAgentException(new UserActionRequiredException("연결된 DB 가 없습니다.", null));

        assertThat(appender.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getThrowableProxy()).isNull();
        });
    }

    @Test
    void wrappedClientRefusalIsWarnWithoutStack() {
        handler.handleAgentException(new FatalAgentException("tool 실패",
                new BusinessException(ExceptionMessage.INVALID_INPUT, "name 이 비었습니다.")));

        assertThat(appender.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getThrowableProxy()).isNull();
        });
    }

    @Test
    void failureWhoseRawTextIsHiddenStaysErrorWithStack() {
        handler.handleAgentException(new FatalAgentException("ORA-00942: table or view does not exist"));

        assertThat(appender.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.ERROR);
            assertThat(event.getThrowableProxy()).isNotNull();
        });
    }
}
