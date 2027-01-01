package com.daquv.quvi.service.queryguard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.dto.dbsource.ExecuteAsSettingDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.entity.QueryGuardSql;
import com.daquv.quvi.entity.QueryGuardSqlState;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.sql.BigQueryService;
import com.daquv.quvi.service.sql.ExecuteAsSettingService;
import com.daquv.quvi.service.sql.JdbcSubjectSession;
import com.daquv.quvi.service.sql.PhysicalSqlGateways;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteDataSourceFactory;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteService;
import com.zaxxer.hikari.HikariDataSource;

/**
 * Purpose: invariant — 야간 실측 단계 도중 DB Source 의 접속 정보 수정이 커밋되면, 단계 시작에 읽은 DB Source 가 옛 값을
 * 들고 있어도 다음 항목의 실행 경로는 수정된 접속 정보로 열린다. JDBC 와 BigQuery 가 같다.
 *
 * <p>실행 경로(격리 풀·BigQuery job)는 받은 DB Source 의 좌표만 기록하는 가짜다. 실행기와 야간 루프는 실물이다.
 *
 * Rule: DB-I8
 */
class QueryGuardNightlyEditMidStepTest {

    private static final long CONN_ID = 9_412L;
    private static final String SQL = "SELECT 1";
    private static final String OPERATOR = "curator";

    /** 첫 문장이 나가는 동안 운영자가 수정을 커밋한다 — 저장된 행만 바뀌고 루프가 쥔 snapshot 은 옛 값 그대로다. */
    private final AtomicBoolean edited = new AtomicBoolean(false);
    private final List<String> openedWith = new CopyOnWriteArrayList<>();

    @Test
    @DisplayName("JDBC — 단계 도중 수정된 주소는 다음 항목의 실행 경로부터 쓰인다")
    void jdbcOpensTheNextItemWithTheEditedAddress() throws SQLException {
        DbSource snapshot = ConnectionFixtures.createConnection(CONN_ID, DbType.POSTGRESQL);
        DbSource stored = ConnectionFixtures.createConnection(CONN_ID, DbType.POSTGRESQL);
        stored.setHost("edited-host");
        Connection connection = mock(Connection.class);
        when(connection.getAutoCommit()).thenReturn(true);
        when(connection.createStatement()).thenAnswer(inv -> {
            Statement stmt = mock(Statement.class);
            when(stmt.execute(anyString())).thenAnswer(call -> {
                edited.set(true);
                return false;
            });
            return stmt;
        });
        HikariDataSource dataSource = mock(HikariDataSource.class);
        when(dataSource.getConnection()).thenReturn(connection);
        QueryGuardExecuteDataSourceFactory factory = mock(QueryGuardExecuteDataSourceFactory.class);
        when(factory.getOrCreate(any())).thenAnswer(inv -> {
            openedWith.add(inv.<DbSource>getArgument(0).getHost());
            return dataSource;
        });

        QueryGuardPoolCycleService.StageOutcome out =
                cycle(executor(snapshot, stored, factory, mock(BigQueryService.class)))
                        .revalidateConnection(snapshot, null);

        assertThat(out.measured()).isEqualTo(2);
        assertThat(openedWith).containsExactly(snapshot.getHost(), "edited-host");
    }

    @Test
    @DisplayName("BigQuery — 단계 도중 수정된 project 는 다음 항목의 job 부터 쓰인다")
    void bigQueryRunsTheNextItemWithTheEditedProject() {
        DbSource snapshot = DbSource.builder()
                .id(CONN_ID).dbType(DbType.BIGQUERY).databaseName("proj").status("ACTIVE").build();
        DbSource stored = DbSource.builder()
                .id(CONN_ID).dbType(DbType.BIGQUERY).databaseName("edited-proj").status("ACTIVE").build();
        BigQueryService bigQuery = mock(BigQueryService.class);
        when(bigQuery.measure(any(), any(), anyLong(), anyLong(), any())).thenAnswer(inv -> {
            openedWith.add(inv.<DbSource>getArgument(0).getDatabaseName());
            edited.set(true);
            return new BigQueryService.Measured(false, 10L, null, false);
        });

        QueryGuardPoolCycleService.StageOutcome out =
                cycle(executor(snapshot, stored, mock(QueryGuardExecuteDataSourceFactory.class), bigQuery))
                        .promoteCandidatesForConnection(snapshot, null);

        assertThat(out.measured()).isEqualTo(2);
        assertThat(openedWith).containsExactly("proj", "edited-proj");
    }

    private QueryGuardExecuteService executor(DbSource snapshot, DbSource stored,
                                              QueryGuardExecuteDataSourceFactory factory, BigQueryService bigQuery) {
        DbSourceRepository repository = mock(DbSourceRepository.class);
        when(repository.findById(CONN_ID)).thenAnswer(inv -> Optional.of(edited.get() ? stored : snapshot));
        QueryGuardSettingsResolver resolver = mock(QueryGuardSettingsResolver.class);
        when(resolver.executeTimeoutMsFor(any())).thenReturn(1_000);
        ExecuteAsSettingService executeAs = mock(ExecuteAsSettingService.class);
        when(executeAs.current(any())).thenReturn(ExecuteAsSettingDto.OFF);

        QueryGuardExecuteService executor = new QueryGuardExecuteService(factory,
                repository, resolver, new JdbcSubjectSession(executeAs), bigQuery);
        // @Value 가 없는 단위 테스트라 0 — 그대로면 hard-cap 이 즉시 발화해 실행이 끊긴 것으로 끝난다.
        ReflectionTestUtils.setField(executor, "hardCapBufferMs", 5_000L);
        return executor;
    }

    private static QueryGuardPoolCycleService cycle(QueryGuardExecuteService executor) {
        QueryGuardSqlLifecycleService lifecycle = mock(QueryGuardSqlLifecycleService.class);
        List<QueryGuardSql> sample = List.of(row(61L, QueryGuardSqlState.SAFE), row(62L, QueryGuardSqlState.SAFE));
        List<QueryGuardSql> candidates =
                List.of(row(61L, QueryGuardSqlState.CANDIDATE), row(62L, QueryGuardSqlState.CANDIDATE));
        when(lifecycle.revalidationSample(anyLong(), anyInt())).thenReturn(sample);
        when(lifecycle.promotionSample(anyLong(), anyInt())).thenReturn(candidates);
        when(lifecycle.readSql(anyLong())).thenReturn(SQL);
        QueryGuardSettingsResolver resolver = mock(QueryGuardSettingsResolver.class);
        when(resolver.nightlyPoolBatchSize()).thenReturn(10);
        QueryGuardMeasurementOperator measurementOperator = mock(QueryGuardMeasurementOperator.class);
        when(measurementOperator.operatorOf(CONN_ID)).thenReturn(OPERATOR);
        return new QueryGuardPoolCycleService(executor, PhysicalSqlGateways.passthrough(), lifecycle, resolver,
                measurementOperator, mock(QueryGuardSafePoolResyncService.class));
    }

    private static QueryGuardSql row(long id, QueryGuardSqlState state) {
        return QueryGuardSql.builder()
                .id(id).dbConnectionId(CONN_ID).sqlHash("h" + id).state(state)
                .stateChangedAt(LocalDateTime.now()).createdAt(LocalDateTime.now())
                .build();
    }
}
