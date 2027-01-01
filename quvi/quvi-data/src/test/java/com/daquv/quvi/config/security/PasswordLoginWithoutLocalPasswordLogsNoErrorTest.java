package com.daquv.quvi.config.security;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-10-29 (#2551) federated 사용자(로컬 비밀번호를 빈 값으로 만든다)가 비밀번호로
 * 로그인을 시도할 때마다 인코더가 ERROR 를 남겨 오류 알림을 오염시켰다. 로컬 비밀번호가 없는 계정의 거절은
 * 조용한 false 이고, 길이가 틀린 저장값은 데이터 손상이라 WARN 이다.
 */
// 옆 클래스가 Spring 컨텍스트를 띄우면 logback 이 다시 초기화되며 붙인 appender 가 떨어진다.
@Isolated
class PasswordLoginWithoutLocalPasswordLogsNoErrorTest {

    private final PBKDF2PasswordEncoder encoder = new PBKDF2PasswordEncoder();
    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        logger = (Logger) LoggerFactory.getLogger(PBKDF2PasswordEncoder.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    @Test
    void accountWithoutLocalPasswordIsRejectedWithoutLogging() {
        assertThat(encoder.matches("anyPassword", "")).isFalse();
        assertThat(encoder.matches("anyPassword", null)).isFalse();

        assertThat(appender.list).isEmpty();
    }

    @Test
    void storedHashOfWrongLengthIsRejectedAtWarn() {
        String wrongLength = Base64.getEncoder().encodeToString(new byte[16]);

        assertThat(encoder.matches("anyPassword", wrongLength)).isFalse();

        assertThat(appender.list).extracting(ILoggingEvent::getLevel).containsExactly(Level.WARN);
    }
}
