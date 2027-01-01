package com.daquv.quvi.service.queryguard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.dto.dbsource.ExecuteAsSettingDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteDataSourceFactory;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteService;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityService;
import com.daquv.quvi.service.sql.BigQueryService;
import com.daquv.quvi.service.sql.ExecuteAsSettingService;
import com.daquv.quvi.service.sql.JdbcSubjectSession;
import com.daquv.quvi.service.sql.PhysicalSqlGateways;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.zaxxer.hikari.HikariDataSource;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * Purpose: invariant — Query Guard 의 1회 실측이 DB(DB Proxy 가 실어 온 것 포함)에게 거부당하면, 그 거부 원문은 텍스트 로그에
 * 남지 않는다. DB 오류는 문장 조각과 조건 값을 되풀이하므로 실패 줄에는 원문 길이와 SQLState 만 남고, 원문은 화면의 오류 칸에만 간다.
 *
 * Rule: DM-I6
 */
@Isolated
class TrialRunLogsNoDbRefusalTextTest {

    private static final long CONN_ID = 4_302L;
    /** DB 가 오류 문구에 되풀이한 조건 값 — 로그 어디에도 나오면 안 된다. */
    private static final String FRAGMENT = "ZxqLee";
    private static final String RAW_ERROR = "syntax error at or near \"" + FRAGMENT + "\": WHERE name = '" + FRAGMENT + "'";

    private final DbSourceRepository repository = mock(DbSourceRepository.class);
    private final QueryGuardExecuteDataSourceFactory factory = mock(QueryGuardExecuteDataSourceFactory.class);
    private final HikariDataSource pool = mock(HikariDataSource.class);
    private final SqlExecutor sqlExecutor = mock(SqlExecutor.class);

    private final List<Logger> loggers = List.of(
            (Logger) LoggerFactory.getLogger(QueryGuardSimilarityProbeService.class),
            (Logger) LoggerFactory.getLogger(QueryGuardExecuteService.class));
    private final List<Level> levelsBefore = new ArrayList<>();
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        appender = new ListAppender<>();
        appender.start();
        for (Logger logger : loggers) {
            levelsBefore.add(logger.getLevel());
            logger.setLevel(Level.DEBUG);
            logger.addAppender(appender);
        }
        when(factory.getOrCreate(any())).thenReturn(pool);
    }

    @AfterEach
    void tearDown() {
        for (int i = 0; i < loggers.size(); i++) {
            loggers.get(i).detachAppender(appender);
            loggers.get(i).setLevel(levelsBefore.get(i));
        }
    }

    @Test
    void aStatementTheDbRefusedLogsLengthAndSqlStateButNotItsText() throws SQLException {
        useConnection(ConnectionFixtures.createConnection(CONN_ID, DbType.POSTGRESQL));
        Connection jdbc = mock(Connection.class);
        Statement stmt = mock(Statement.class);
        when(jdbc.getAutoCommit()).thenReturn(true);
        when(jdbc.createStatement()).thenReturn(stmt);
        when(stmt.execute(anyString())).thenThrow(new SQLException(RAW_ERROR, "42601"));
        when(pool.getConnection()).thenReturn(jdbc);

        Map<String, Object> out = trialRun();

        assertThat((String) out.get("error")).contains(FRAGMENT);
        assertThat(lines()).anyMatch(line -> line.contains("chars=" + RAW_ERROR.length()) && line.contains("sqlState=42601"))
                .noneMatch(line -> line.contains(FRAGMENT));
    }

    @Test
    void aRefusalTheDbProxyCarriedIsNotLogged() {
        useConnection(ConnectionFixtures.createProxyConnection());
        String detail = "SQL 문법 오류입니다. (DB Proxy 응답: " + RAW_ERROR + ")";
        when(sqlExecutor.execute(any(), any(), any(), any(), any(), any()))
                .thenThrow(new BusinessException(ExceptionMessage.PROXY_QUERY_FAILED, detail));

        Map<String, Object> out = trialRun();

        assertThat((String) out.get("error")).contains(FRAGMENT);
        assertThat(lines()).anyMatch(line -> line.contains("chars=" + detail.length()))
                .noneMatch(line -> line.contains(FRAGMENT));
    }

    private List<String> lines() {
        List<String> lines = new ArrayList<>();
        for (ILoggingEvent event : appender.list) {
            assertThat(event.getThrowableProxy()).isNull();
            lines.add(event.getFormattedMessage());
        }
        return lines;
    }

    private void useConnection(DbSource source) {
        source.setId(CONN_ID);
        when(repository.findById(CONN_ID)).thenReturn(Optional.of(source));
    }

    private Map<String, Object> trialRun() {
        QueryGuardSettingsResolver resolver = mock(QueryGuardSettingsResolver.class);
        when(resolver.executeTimeoutMsFor(any())).thenReturn(1_000);
        ExecuteAsSettingService executeAs = mock(ExecuteAsSettingService.class);
        when(executeAs.current(any())).thenReturn(ExecuteAsSettingDto.OFF);
        QueryGuardExecuteService executor = new QueryGuardExecuteService(factory, repository, resolver,
                new JdbcSubjectSession(executeAs), mock(BigQueryService.class));
        // @Value 가 없는 단위 테스트라 0 — 그대로면 hard-cap 이 즉시 발화해 모든 실행이 abort 로 끝난다.
        ReflectionTestUtils.setField(executor, "hardCapBufferMs", 5_000L);
        QueryGuardMeasurementOperator operator = mock(QueryGuardMeasurementOperator.class);
        when(operator.operatorOf(CONN_ID)).thenReturn("curator");

        QueryGuardSimilarityProbeService probe = new QueryGuardSimilarityProbeService(mock(SimilarityService.class),
                mock(QueryGuardSqlLifecycleService.class), resolver, repository, sqlExecutor,
                PhysicalSqlGateways.passthrough(), executor, mock(QueryGuardTrialRunRegistry.class), operator);
        try {
            return probe.trialRun(CONN_ID, null, "SELECT 1 FROM loan WHERE name = '" + FRAGMENT + "'");
        } finally {
            executor.shutdown();
        }
    }
}
