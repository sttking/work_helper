package com.daquv.quvi.service.queryguard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.dto.dbsource.ExecuteAsSettingDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.sql.BigQueryService;
import com.daquv.quvi.service.sql.ExecuteAsSettingService;
import com.daquv.quvi.service.sql.JdbcSubjectSession;
import com.daquv.quvi.service.sql.PhysicalSqlGateways;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteDataSourceFactory;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteService;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteService.ExecuteScope;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteService.MeasuredRun;
import com.zaxxer.hikari.HikariDataSource;

/**
 * Purpose: invariant — <b>운영자가 취소해 끊긴 야간 실측은 timeout 관측으로 남지 않는다.</b> 드라이버는
 * 운영자 취소와 캡 초과를 같은 query-cancel 코드로 돌려주므로, 취소 구간이 서 있는 동안 끝난 실행은
 * 측정 결과가 아니라 error 로 접혀 호출자(pool cycle)가 기록 없이 건너뛴다. 취소가 없으면 같은 코드는
 * 종전대로 timeout 이다.
 *
 * Rule: YJ-Q041
 */
class QueryGuardNightlyCancelObservationTest {

    private static final long CONN_ID = 7L;
    private static final String SQL = "SELECT 1";
    private static final String OPERATOR = "curator";

    private final DbSource conn = ConnectionFixtures.createConnection(CONN_ID, DbType.POSTGRESQL);
    private QueryGuardExecuteService service;

    /** 문장이 실행되는 도중 {@code onExecute} 가 돌고, 그 뒤 드라이버가 query-cancel 코드로 끊는다. */
    private void serviceCutBy(Runnable onExecute) throws SQLException {
        Connection connection = mock(Connection.class);
        when(connection.getAutoCommit()).thenReturn(true);
        when(connection.createStatement()).thenAnswer(inv -> {
            Statement stmt = mock(Statement.class);
            when(stmt.execute(anyString())).thenAnswer(call -> {
                onExecute.run();
                throw new SQLException("canceling statement due to user request", "57014");
            });
            return stmt;
        });
        HikariDataSource dataSource = mock(HikariDataSource.class);
        when(dataSource.getConnection()).thenReturn(connection);
        QueryGuardExecuteDataSourceFactory factory = mock(QueryGuardExecuteDataSourceFactory.class);
        when(factory.getOrCreate(any())).thenReturn(dataSource);
        QueryGuardSettingsResolver resolver = mock(QueryGuardSettingsResolver.class);
        when(resolver.executeTimeoutMsFor(any())).thenReturn(1_000);

        ExecuteAsSettingService settings = mock(ExecuteAsSettingService.class);
        when(settings.current(any())).thenReturn(ExecuteAsSettingDto.OFF);
        service = new QueryGuardExecuteService(factory,
                stored(conn), resolver, new JdbcSubjectSession(settings), mock(BigQueryService.class));
        ReflectionTestUtils.setField(service, "hardCapBufferMs", 5_000L);
    }

    private MeasuredRun measure() {
        return service.executeMeasured(conn,
                PhysicalSqlGateways.passthrough().unshaped(SQL, conn, "실측 — 재는 것은 실행 시간이다", OPERATOR),
                OPERATOR);
    }

    @Test
    @DisplayName("취소 구간이 선 채 query-cancel 로 끊긴 실행은 timeout 이 아니라 error 다")
    void operatorCancelIsNotATimeout() throws Exception {
        serviceCutBy(() -> service.cancelForConnection(CONN_ID));

        try (ExecuteScope scope = service.openScope(CONN_ID)) {
            MeasuredRun run = measure();

            assertThat(scope.isCancelled()).isTrue();
            assertThat(run.isError()).isTrue();
            assertThat(run.timedOut()).isFalse();
        }
    }

    @Test
    @DisplayName("취소가 없으면 같은 query-cancel 코드는 종전대로 timeout 관측이다")
    void queryCancelWithoutOperatorCancelStaysATimeout() throws Exception {
        serviceCutBy(() -> { });

        try (ExecuteScope scope = service.openScope(CONN_ID)) {
            MeasuredRun run = measure();

            assertThat(run.isError()).isFalse();
            assertThat(run.timedOut()).isTrue();
        }
    }

    /** 실행기는 문장을 보내기 전에 저장된 DB Source 를 다시 읽는다 — 그 자리가 이 conn 을 돌려준다. */
    private static DbSourceRepository stored(DbSource conn) {
        DbSourceRepository repository = mock(DbSourceRepository.class);
        when(repository.findById(conn.getId())).thenReturn(Optional.of(conn));
        return repository;
    }
}
