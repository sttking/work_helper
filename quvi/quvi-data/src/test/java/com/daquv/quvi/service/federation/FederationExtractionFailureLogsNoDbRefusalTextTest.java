package com.daquv.quvi.service.federation;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.daquv.quvi.fixture.BeanProviders;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.SqlExecutor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — federation 추출이 DB 에게 거부당하면, 그 거부 원문은 텍스트 로그에 남지 않는다. DB 오류는 문장
 * 조각과 조건 값을 되풀이하므로 실패 줄에는 원문 길이와 SQLState 만 남고, 원문은 부른 쪽에 올리는 예외에만 간다.
 *
 * Rule: DM-I6
 */
@Isolated
class FederationExtractionFailureLogsNoDbRefusalTextTest {

    private static final String FRAGMENT = "ZxqLee";
    private static final String RAW_ERROR = "invalid input syntax for type date: \"" + FRAGMENT + "\"";
    private static final String SQL = "SELECT id FROM orders WHERE order_date = '" + FRAGMENT + "'";

    private final Logger logger = (Logger) LoggerFactory.getLogger(FederationQueryExecutor.class);
    private Level levelBefore;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        appender = new ListAppender<>();
        appender.start();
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
    void anExtractionTheDbRefusedLogsLengthAndSqlStateButNotItsText() {
        FederationQueryExecutor executor = executorFailingWith(
                new IllegalStateException(RAW_ERROR, new SQLException(RAW_ERROR, "22007")));

        assertThatThrownBy(() -> executor.extractAndLoad("wf-refused", "user-1",
                ConnectionFixtures.createOracleConnection(),
                new FederationQueryExecutor.Extraction(ExecutableSqlFixtures.of(SQL), "orders", null), null, null))
                .isInstanceOf(FederationQueryExecutor.FederationException.class)
                .hasMessageContaining(FRAGMENT);

        List<String> lines = new ArrayList<>();
        for (ILoggingEvent event : appender.list) {
            assertThat(event.getThrowableProxy()).isNull();
            lines.add(event.getFormattedMessage());
        }
        assertThat(lines).anyMatch(line -> line.contains("chars=" + RAW_ERROR.length()) && line.contains("sqlState=22007"))
                .noneMatch(line -> line.contains(FRAGMENT));
    }

    private static FederationQueryExecutor executorFailingWith(RuntimeException failure) {
        SqlExecutor sqlExecutor = mock(SqlExecutor.class);
        when(sqlExecutor.executeForFederationStreaming(any(), any(), anyString(), anyString(), anyInt(), any(), any()))
                .thenThrow(failure);
        FederationSubstrate substrate = mock(FederationSubstrate.class);
        when(substrate.getSliceMaxRows()).thenReturn(100_000);
        when(substrate.openSliceSink(anyString(), anyString())).thenReturn(mock(FederationSliceSink.class));
        return new FederationQueryExecutor(sqlExecutor, substrate, null, null, null, null,
                new LoadLineageRegistry(), BeanProviders.absent(), BeanProviders.absent());
    }
}
