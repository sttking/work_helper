package com.daquv.quvi.service.sql;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.util.JsonMappers;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — DB Proxy 가 돌려준 질의 실패 원문은 텍스트 로그에 남지 않는다. DB 오류는 문장 조각과 조건 값을
 * 되풀이하므로 실패 줄에는 분류 코드와 원문 길이만 남고, 원문은 예외 메시지(SQL 시도로 가는 쪽)에만 실린다.
 *
 * Rule: DM-I6
 */
@Isolated
class ProxyQueryFailureLogsNoErrorTextTest {

    /** DB 가 오류 문구에 되풀이한 조건 값 — 로그 어디에도 나오면 안 된다. */
    private static final String FRAGMENT = "ZxqLee";
    private static final String RAW_ERROR = "syntax error at or near \"" + FRAGMENT + "\": WHERE name = '" + FRAGMENT + "'";

    private Logger logger;
    private Level levelBefore;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        appender = new ListAppender<>();
        appender.start();
        logger = (Logger) LoggerFactory.getLogger(ProxyService.class);
        levelBefore = logger.getLevel();
        logger.setLevel(Level.DEBUG);
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
        logger.setLevel(levelBefore);
    }

    @Test
    void queryFailureLogsCodeAndLengthButNotErrorText() throws Exception {
        EgressHttpClient egress = mock(EgressHttpClient.class);
        when(egress.postJson(any(), anyString(), anyString(), any(), anyLong())).thenReturn(
                JsonMappers.DEFAULT.writeValueAsString(new ProxyService.ProxySqlResponse(false, null, null, null, RAW_ERROR)));
        ProxyService proxyService = new ProxyService(egress, new LegacySchemaResponseAdapter(), 30000L);
        DbSource connection = ConnectionFixtures.createProxyConnection();

        assertThatThrownBy(() -> proxyService.executeQuery(connection, "SELECT 1", "wf-1", "user1"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining(FRAGMENT);

        List<String> lines = new ArrayList<>();
        for (ILoggingEvent event : appender.list) {
            lines.add(event.getFormattedMessage());
        }
        assertThat(lines).as("질의 실패 줄").anyMatch(line -> line.contains("SYNTAX_ERROR")
                && line.contains("errorChars=" + RAW_ERROR.length()));
        assertThat(lines).noneMatch(line -> line.contains(FRAGMENT));
    }
}
