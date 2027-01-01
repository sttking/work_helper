package com.daquv.quvi.service.columnprofile;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import com.daquv.quvi.entity.ColumnProfile;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.DecodingRule;
import com.daquv.quvi.entity.DecodingRuleKind;
import com.daquv.quvi.entity.DecodingSite;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.service.columnprofile.ColumnProfileTargets.Location;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService;
import com.daquv.quvi.service.sql.DesignatedOperator;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.universe.UniverseService;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import java.sql.SQLException;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Column Profile 수집 문장을 DB(DB Proxy 가 실어 온 것 포함)가 거부하면, 그 거부 원문은 텍스트 로그에
 * 남지 않는다. DB 오류는 문장 조각과 값을 되풀이하므로 실패 줄에는 화면의 오류 ID 와 원문 길이·SQLState 만 남는다.
 *
 * Rule: DM-I6
 */
@Isolated
class ColumnProfileCollectionLogsNoDbRefusalTextTest {

    private static final Long RULE_ID = 41L;
    private static final Long PROFILE_ID = 9L;
    private static final String OPERATOR = "operator1";
    private static final Location LOCATION = new Location(7L, null, "sales", "orders", "status");
    private static final DbSource CONNECTION = DbSource.builder().id(3L).dbType(DbType.POSTGRESQL).build();
    /** DB 가 오류 문구에 되풀이한 값 — 로그 어디에도 나오면 안 된다. */
    private static final String FRAGMENT = "ZxqLee";
    private static final String RAW = "invalid input syntax for type integer: \"" + FRAGMENT + "\"";

    private final ColumnProfileTargets targets = mock(ColumnProfileTargets.class);
    private final ColumnProfileStore store = mock(ColumnProfileStore.class);
    private final DesignatedOperator designatedOperator = mock(DesignatedOperator.class);
    private final PhysicalSqlGateway gateway = mock(PhysicalSqlGateway.class);
    private final SqlExecutor executor = mock(SqlExecutor.class);
    private final UniverseService universeService = mock(UniverseService.class);
    private final InformationSchemaService schemas = mock(InformationSchemaService.class);

    private final Logger logger = (Logger) LoggerFactory.getLogger(ColumnProfileCollectionService.class);
    private Level levelBefore;
    private ListAppender<ILoggingEvent> appender;
    private ColumnProfileCollectionService service;

    @BeforeEach
    void wire() {
        appender = new ListAppender<>();
        appender.start();
        levelBefore = logger.getLevel();
        logger.setLevel(Level.DEBUG);
        logger.addAppender(appender);
        service = new ColumnProfileCollectionService(targets, store, designatedOperator, gateway, executor,
                universeService, null, null, schemas);
        service.setQueryGuardGate(mock(QueryGuardGateService.class));
        DecodingRule rule = DecodingRule.builder()
                .id(RULE_ID).universeId(1L).versionId(2L)
                .kind(DecodingRuleKind.VALUE_PENALTY).site(DecodingSite.VALUE)
                .targetSourceId(LOCATION.universeSourceId()).targetSchemaName(LOCATION.schemaName())
                .targetTableName(LOCATION.tableName()).targetColumnName(LOCATION.columnName())
                .targetKey(LOCATION.digest()).enabled(true)
                .build();
        when(targets.forRule(RULE_ID)).thenReturn(new ColumnProfileTargets.Target(rule, LOCATION, OPERATOR));
        ColumnProfile profile = ColumnProfile.builder().id(PROFILE_ID).build();
        when(store.ensure(1L, LOCATION, OPERATOR)).thenReturn(profile);
        when(store.recordFailure(eq(PROFILE_ID), anyString())).thenReturn(profile);
        when(gateway.unshaped(anyString(), eq(CONNECTION), anyString(), eq(OPERATOR), any()))
                .thenAnswer(inv -> ExecutableSqlFixtures.of(inv.getArgument(0)));
    }

    @AfterEach
    void detach() {
        logger.detachAppender(appender);
        logger.setLevel(levelBefore);
    }

    @Test
    void aRefusedCountingStatementLogsLengthAndSqlStateButNotItsText() {
        String detail = "Query Execution Failed: " + RAW;
        failWith(new StatementRefusedException(detail, new SQLException(RAW, "22P02")));

        assertThat(loggedLine()).contains("오류 ID", "chars=" + detail.length(), "sqlState=22P02")
                .doesNotContain(FRAGMENT);
    }

    @Test
    void aRefusalTheDbProxyCarriedIsNotLogged() {
        failWith(new BusinessException(ExceptionMessage.PROXY_QUERY_FAILED, RAW));

        assertThat(loggedLine()).contains("오류 ID", "chars=" + RAW.length()).doesNotContain(FRAGMENT);
    }

    private void failWith(RuntimeException failure) {
        when(universeService.dbConnectionForBinding(LOCATION.universeSourceId())).thenReturn(Optional.of(CONNECTION));
        when(executor.execute(any(), eq(CONNECTION), anyString(), eq(OPERATOR), any())).thenThrow(failure);
        service.collect(RULE_ID);
    }

    private String loggedLine() {
        assertThat(appender.list).hasSize(1);
        assertThat(appender.list.get(0).getThrowableProxy()).isNull();
        return appender.list.get(0).getFormattedMessage();
    }
}
