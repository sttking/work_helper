package com.daquv.quvi.client.egress;

import static org.assertj.core.api.Assertions.assertThat;


import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.config.EgressTlsConfig;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * Purpose: property — 검증 skip 경고는 기동 한 번에 한 줄이다. 플래그를 싣는 자리만 쓰고, 뒤이어 만드는 egress
 * client 는 쓰지 않는다 — 같은 경고가 여러 번 찍히면 skip 이 한 곳에서 켜졌는지 여러 곳에서 켜졌는지
 * 로그로 가릴 수 없다.
 *
 * <p>{@code @Isolated}: 로그를 붙잡고, 플래그({@link EgressTls})와 hostname property 가 JVM 전역이다.
 */
@Isolated
class EgressTlsWarnOnceTest {

    private static final String HOSTNAME_PROPERTY = "jdk.internal.httpclient.disableHostnameVerification";

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;
    private String hostnameBefore;

    @BeforeEach
    void setUp() {
        hostnameBefore = System.getProperty(HOSTNAME_PROPERTY);
        logger = (Logger) LoggerFactory.getLogger(EgressTls.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
        EgressTls.configure(false);
        if (hostnameBefore == null) System.clearProperty(HOSTNAME_PROPERTY);
        else System.setProperty(HOSTNAME_PROPERTY, hostnameBefore);
    }

    @Test
    void bindingWritesTheWarningOnceAndBuildingClientsAfterwardDoesNot() {
        EgressTlsConfig config = new EgressTlsConfig();
        ReflectionTestUtils.setField(config, "insecureTls", "true");
        ReflectionTestUtils.invokeMethod(config, "bind");

        new EgressHttpClient(5_000L);

        assertThat(appender.list).filteredOn(e -> e.getLevel() == Level.WARN).hasSize(1);
        assertThat(System.getProperty(HOSTNAME_PROPERTY)).isEqualTo("true");
    }
}
