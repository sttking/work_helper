package com.daquv.quvi.service.auth;

import com.daquv.quvi.fixture.ApiKeyFixtures;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Optional;

import static com.daquv.quvi.fixture.TestConstants.API_KEY_VALUE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: property — DB expires_at 표시값만 과거인 키가 계속 통과해도 그 어긋남 WARN 은 키마다 한 줄이다.
 */
// 옆 클래스가 Spring 컨텍스트를 띄우면 LoggingSystem 이 logback 을 다시 초기화하며 모든 logger 의 appender 를
// 떼어 낸다 — setUp 에서 붙인 ListAppender 가 로그 직전에 사라지면 줄이 0개로 잡힌다.
@Isolated
class ApiKeyGuardExpiryDriftLogTest {

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    private final ApiKeyLookup apiKeyLookup = mock(ApiKeyLookup.class);
    private final SignedKeyVerifier signedKeyVerifier = mock(SignedKeyVerifier.class);
    private final ApiKeyGuard apiKeyGuard =
            new ApiKeyGuard(apiKeyLookup, signedKeyVerifier, mock(ApiKeyLastUsedUpdater.class));

    @BeforeEach
    void setUp() {
        logger = (Logger) LoggerFactory.getLogger(ApiKeyGuard.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        when(signedKeyVerifier.verify(API_KEY_VALUE)).thenReturn(true);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    @Test
    @DisplayName("표시값만 만료된 키로 여러 번 호출해도 WARN 은 한 줄")
    void repeatedCallsWarnOnce() {
        when(apiKeyLookup.findActive(API_KEY_VALUE))
                .thenReturn(Optional.of(ApiKeyFixtures.createExpiredApiKey()));

        for (int i = 0; i < 5; i++) {
            assertThat(apiKeyGuard.verify(API_KEY_VALUE)).isPresent();
        }

        assertThat(warns()).hasSize(1);
    }

    @Test
    @DisplayName("표시값이 바로잡혔다가 다시 어긋나면 WARN 이 한 줄 더 남는다")
    void driftAfterCorrectionWarnsAgain() {
        when(apiKeyLookup.findActive(API_KEY_VALUE))
                .thenReturn(Optional.of(ApiKeyFixtures.createExpiredApiKey()))
                .thenReturn(Optional.of(ApiKeyFixtures.createApiKey()))
                .thenReturn(Optional.of(ApiKeyFixtures.createExpiredApiKey()));

        for (int i = 0; i < 3; i++) {
            apiKeyGuard.verify(API_KEY_VALUE);
        }

        assertThat(warns()).hasSize(2);
    }

    private List<ILoggingEvent> warns() {
        return appender.list.stream().filter(e -> e.getLevel() == Level.WARN).toList();
    }
}
