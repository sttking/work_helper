package com.daquv.quvi.service.dbbrowse;

import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;

import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.ExecutionClearance;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.WriteSettingService;
import com.daquv.quvi.service.sql.write.WriteAuditLine;
import com.daquv.quvi.service.sql.write.WriteFenceLocator;
import com.daquv.quvi.service.sql.write.WriteRowRules;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 사람에게 묻기 전에 보낸 쓰기 문장의 계획 요청을 DB(DB Proxy 가 실어 온 것 포함)가 거부하면, 그 거부
 * 원문은 텍스트 로그에 남지 않는다. DB 오류는 쓰기 문장의 조각과 값을 되풀이하므로 원문 길이·SQLState·원인 type 만 남는다.
 *
 * Rule: DM-I6
 */
@Isolated
class WritePlanRequestLogsNoDbRefusalTextTest {

    private static final DbSource SOURCE = DbSource.builder().id(1L).dbType(DbType.POSTGRESQL)
            .connectionType(ConnectionType.JDBC).host("db").port(5432).databaseName("shop").build();
    /** DB 가 오류 문구에 되풀이한 값 — 로그 어디에도 나오면 안 된다. */
    private static final String FRAGMENT = "ZxqLee";
    private static final String RAW = "invalid input syntax for type integer: \"" + FRAGMENT + "\"";

    private final PhysicalSqlGateway gateway = mock(PhysicalSqlGateway.class);
    private final SqlExecutor executor = mock(SqlExecutor.class);
    @SuppressWarnings("unchecked")
    private final AgentWriteService writes = new AgentWriteService(mock(DbBrowseService.class), gateway,
            mock(WriteSettingService.class), mock(WriteFenceLocator.class), mock(WriteRowRules.class), executor,
            (ObjectProvider<QueryGuardGateService>) mock(ObjectProvider.class), mock(WriteAuditLine.class),
            mock(DbSourceService.class));

    private final Logger logger = (Logger) LoggerFactory.getLogger(AgentWriteService.class);
    private Level levelBefore;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void capture() {
        appender = new ListAppender<>();
        appender.start();
        levelBefore = logger.getLevel();
        logger.setLevel(Level.DEBUG);
        logger.addAppender(appender);
    }

    @AfterEach
    void detach() {
        logger.detachAppender(appender);
        logger.setLevel(levelBefore);
    }

    @Test
    void aRefusedPlanRequestLogsLengthAndSqlStateButNotItsText() {
        String detail = "Query Execution Failed: " + RAW;

        assertThat(lineAfter(new StatementRefusedException(detail, new SQLException(RAW, "22P02"))))
                .contains("chars=" + detail.length(), "sqlState=22P02", "StatementRefusedException<SQLException")
                .doesNotContain(FRAGMENT);
    }

    @Test
    void aRefusalTheDbProxyCarriedIsNotLogged() {
        assertThat(lineAfter(new BusinessException(ExceptionMessage.PROXY_QUERY_FAILED, RAW)))
                .contains("chars=" + RAW.length()).doesNotContain(FRAGMENT);
    }

    @Test
    void aFailureThatIsNoDbRefusalKeepsItsMessage() {
        assertThat(lineAfter(new IllegalStateException("pool closed"))).contains("pool closed");
    }

    private String lineAfter(RuntimeException failure) {
        when(gateway.writePlan(any())).thenReturn(Optional.of(ExecutableSqlFixtures.of("EXPLAIN DELETE FROM orders")));
        when(executor.execute(any(), eq(SOURCE), anyString(), anyString(), any(ExecutionClearance.class)))
                .thenThrow(failure);

        assertThat(writes.estimate(new AgentWriteService.Write(SOURCE, "user1", null, "DELETE FROM orders", null, 2,
                null, null, null, false))).isEmpty();

        List<ILoggingEvent> logged = appender.list;
        assertThat(logged).hasSize(1);
        assertThat(logged.get(0).getThrowableProxy()).isNull();
        return logged.get(0).getFormattedMessage();
    }
}
