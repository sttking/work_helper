package com.daquv.quvi.service.suggestion;

import java.sql.SQLException;
import java.util.Optional;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.dbbrowse.AgentSqlService;
import com.daquv.quvi.service.federation.federationsql.StatementSourcePlanner;
import com.daquv.quvi.service.sl.SlVersionQueryService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Gold SQL 실행 확인이 DB 의 거절 문구(거부된 리터럴 값을 되풀이할 수 있다)를 INFO 이상의 로그에 싣지 않는다.
 * 사유는 화면에만 보인다.
 */
// 옆 클래스가 Spring 컨텍스트를 띄우면 logback 이 다시 초기화되며 붙인 appender 가 떨어진다.
@Isolated
class GoldSqlRunRefusalLogKeepsNoDbTextTest {

    private static final Long UNIVERSE = 1L;
    private static final String USER = "editor";
    private static final String LITERAL = "user1-secret-literal";

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        logger = (Logger) LoggerFactory.getLogger(GoldSqlRunCheck.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    @Test
    void refusalTextReachesTheScreenButNotTheInfoLog() {
        AgentSqlService agentSql = mock(AgentSqlService.class);
        DbSourceService dbSources = mock(DbSourceService.class);
        when(dbSources.defaultDbSourceForTurn(USER, UNIVERSE))
                .thenReturn(Optional.of(DbSource.builder().id(10L).build()));
        when(agentSql.read(any(), anyInt(), anyInt(), anyBoolean())).thenThrow(new StatementRefusedException(
                "invalid input syntax for type integer: \"" + LITERAL + "\"", new SQLException("invalid input")));
        GoldSqlRunCheck check = new GoldSqlRunCheck(agentSql, dbSources, mock(SlVersionQueryService.class),
                mock(StatementSourcePlanner.class));

        GoldSqlRunCheck.Outcome outcome = check.run(UNIVERSE, USER, null, "SELECT 1");

        assertThat(outcome.error()).contains(LITERAL);
        assertThat(appender.list).filteredOn(event -> event.getLevel().isGreaterOrEqual(Level.INFO)).isNotEmpty()
                .allSatisfy(event -> assertThat(event.getFormattedMessage()).doesNotContain(LITERAL));
    }
}
