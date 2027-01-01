package com.daquv.quvi.service.atrest;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-10-29 (#2551) 암호화가 켜진 배포에서 복호 안 되는 marker 없는 값을 SecretCipher.open 이
 * 평문으로 넘기며 아무 로그도 남기지 않아, 소비 쪽의 무관해 보이는 인증 실패만 보였다.
 */
// 옆 클래스가 Spring 컨텍스트를 띄우면 LoggingSystem 이 logback 을 다시 초기화하며 붙여 둔 appender 를 떼어 낸다.
@Isolated
class UnmarkedSecretReadAsPlaintextLogsTest {

    // fallback 키 생성자의 경고가 붙잡은 목록에 섞이지 않도록 appender 를 붙이기 전에 만든다.
    private final SecretCipher enabled = new SecretCipher("", true);
    private final SecretCipher disabled = SecretCipher.disabled();

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;
    private Level previousLevel;

    @BeforeEach
    void setUp() {
        logger = (Logger) LoggerFactory.getLogger(SecretCipher.class);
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
    void unmarkedValueReadAsPlaintextWarnsOnceWithoutTheValue() {
        String stored = "legacy-plain-pw-1234";

        assertThat(enabled.open(stored)).isEqualTo(stored);
        assertThat(enabled.open(stored)).isEqualTo(stored);

        assertThat(events(Level.WARN)).singleElement()
                .satisfies(e -> assertThat(e.getThrowableProxy()).isNull());
        assertThat(events(Level.DEBUG)).hasSize(1);
        assertThat(appender.list).allSatisfy(e -> assertThat(e.getFormattedMessage()).doesNotContain(stored));
    }

    @Test
    void encryptionOffReadsPlaintextSilently() {
        assertThat(disabled.open("plain-pw")).isEqualTo("plain-pw");

        assertThat(appender.list).isEmpty();
    }

    private List<ILoggingEvent> events(Level level) {
        return appender.list.stream().filter(e -> e.getLevel() == level).toList();
    }
}
