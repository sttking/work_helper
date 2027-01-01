package com.daquv.quvi.service.queryguard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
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

/**
 * Purpose: invariant — 1회 실측(유사도 검색의 실측·Bench 의 pool 항목 실측)의 오류 칸에 원문이 그대로 실리는 것은 DB(DB Proxy 가
 * 실어 온 것 포함)가 그 문장을 거부한 사유와 사람에게 쓴 거절뿐이다. 연결을 얻지 못함·풀 생성 실패·DB Proxy 전송 실패는 서버
 * 사건이라 정해진 문구와 오류 ID 만 싣고, 원문(내부 주소·드라이버 문구)은 그 ID 를 단 오류 로그에 남는다.
 *
 * <p>격리 실행기는 실물이다 — 무엇이 DB 의 거부이고 무엇이 연결 실패인지를 가르는 자리가 그 안에 있다.
 *
 * Rule: SS-I9
 */
class ATrialRunShowsOnlyTheDbsRefusalTest {

    private static final long CONN_ID = 4_301L;
    private static final String SQL = "SELECT loan_amt FROM loan";
    private static final String REQUEST_ID = "req-trial-1";
    private static final String INTERNAL = "10.0.3.7";

    private final DbSource conn = ConnectionFixtures.createConnection(CONN_ID, DbType.POSTGRESQL);
    private final DbSourceRepository repository = mock(DbSourceRepository.class);
    private final QueryGuardExecuteDataSourceFactory factory = mock(QueryGuardExecuteDataSourceFactory.class);
    private final HikariDataSource pool = mock(HikariDataSource.class);
    private final SqlExecutor sqlExecutor = mock(SqlExecutor.class);

    @BeforeEach
    void setUp() {
        MDC.put("requestId", REQUEST_ID);
        conn.setId(CONN_ID);
        useConnection(conn);
        when(factory.getOrCreate(any())).thenReturn(pool);
    }

    @AfterEach
    void clear() {
        MDC.remove("requestId");
    }

    @Test
    void theDbsRefusalOfTheStatementIsShownAsIs() throws SQLException {
        Connection jdbc = mock(Connection.class);
        Statement stmt = mock(Statement.class);
        when(jdbc.getAutoCommit()).thenReturn(true);
        when(jdbc.createStatement()).thenReturn(stmt);
        when(stmt.execute(anyString())).thenThrow(new SQLException("column \"loan_amt\" does not exist", "42703"));
        when(pool.getConnection()).thenReturn(jdbc);

        Map<String, Object> out = trialRun();

        assertThat(out.get("status")).isEqualTo("ERROR");
        assertThat((String) out.get("error")).contains("loan_amt").doesNotContain(REQUEST_ID);
    }

    @Test
    void aConnectionThatCannotBeObtainedIsAServerIncident() throws SQLException {
        when(pool.getConnection()).thenThrow(new SQLException("Connection to " + INTERNAL + ":5432 refused", "08001"));

        assertServerIncident(trialRun());
    }

    @Test
    void aPoolThatCannotBeCreatedIsAServerIncident() {
        when(factory.getOrCreate(any())).thenThrow(new IllegalStateException(
                new SQLException("FATAL: no pg_hba.conf entry for host \"" + INTERNAL + "\"")));

        assertServerIncident(trialRun());
    }

    @Test
    void anInactiveDbSourceRefusalIsShownAsIs() {
        when(factory.getOrCreate(any())).thenThrow(new BusinessException(ExceptionMessage.DB_CONNECTION_INACTIVE));

        assertThat(trialRun().get("error")).isEqualTo(ExceptionMessage.DB_CONNECTION_INACTIVE.getMessage());
    }

    @Test
    void aRefusalTheDbProxyCarriedIsShownAsIs() {
        useConnection(ConnectionFixtures.createProxyConnection());
        when(sqlExecutor.execute(any(), any(), any(), any(), any(), any()))
                .thenThrow(new BusinessException(ExceptionMessage.PROXY_QUERY_FAILED,
                        "DB Proxy가 질의를 처리하지 못했습니다. (DB Proxy 응답: ERROR: column \"loan_amt\" does not exist)"));

        assertThat((String) trialRun().get("error")).contains("loan_amt");
    }

    @Test
    void aDbProxyTransportFailureIsAServerIncident() {
        useConnection(ConnectionFixtures.createProxyConnection());
        when(sqlExecutor.execute(any(), any(), any(), any(), any(), any()))
                .thenThrow(new BusinessException(ExceptionMessage.EXTERNAL_SERVICE_ERROR,
                        "프록시 질의 호출 실패 (http://" + INTERNAL + ":9100/query): Connection refused"));

        assertServerIncident(trialRun());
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
            return probe.trialRun(CONN_ID, null, SQL);
        } finally {
            executor.shutdown();
        }
    }

    private static void assertServerIncident(Map<String, Object> out) {
        assertThat(out.get("status")).isEqualTo("ERROR");
        assertThat(out.get("recorded")).isEqualTo(false);
        assertThat((String) out.get("error")).doesNotContain(INTERNAL, "Connection", "SQLException", "pg_hba")
                .contains(REQUEST_ID);
    }
}
