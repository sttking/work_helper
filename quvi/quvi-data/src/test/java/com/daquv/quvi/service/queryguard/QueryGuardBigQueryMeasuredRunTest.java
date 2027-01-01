package com.daquv.quvi.service.queryguard;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.sql.BigQueryService;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.JdbcSubjectSession;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteDataSourceFactory;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Query Guard's measured run is not JDBC-only: a BigQuery source with Query Guard on is
 * measured through its own job (cap as job limit), never through the JDBC isolated pool, and a capped run is a timeout.
 *
 * Rule: DB-A3, YJ-Q040
 */
class QueryGuardBigQueryMeasuredRunTest {

    private static final long CAP_MS = 3_000L;

    @Test
    @DisplayName("BigQuery 측정 실행은 격리 JDBC 풀이 아니라 job 으로 돌고, 캡에 걸리면 timeout 이다")
    void bigquery_is_measured_by_its_job() {
        QueryGuardExecuteDataSourceFactory pool = mock(QueryGuardExecuteDataSourceFactory.class);
        BigQueryService bigQuery = mock(BigQueryService.class);
        QueryGuardSettingsResolver resolver = mock(QueryGuardSettingsResolver.class);
        when(resolver.executeTimeoutMsFor(any())).thenReturn((int) CAP_MS);
        when(bigQuery.measure(any(), eq(ExecutableSqlFixtures.of("SELECT 1;")), eq(CAP_MS), anyLong(), any()))
                .thenReturn(new BigQueryService.Measured(true, CAP_MS, null, false));

        DbSource conn = DbSource.builder().id(7L).dbType(DbType.BIGQUERY).databaseName("proj").build();
        QueryGuardExecuteService executor = new QueryGuardExecuteService(pool,
                stored(conn), resolver, mock(JdbcSubjectSession.class), bigQuery);
        ReflectionTestUtils.setField(executor, "hardCapBufferMs", 5_000L);
        QueryGuardExecuteService.MeasuredRun run = executor.executeMeasured(conn, ExecutableSqlFixtures.of("SELECT 1;"), "curator");

        assertThat(run.isError()).isFalse();
        assertThat(run.timedOut()).isTrue();
        assertThat(run.executionTimeMs()).isEqualTo(CAP_MS);
        verify(pool, never()).getOrCreate(any());
    }

    /** 실행기는 문장을 보내기 전에 저장된 DB Source 를 다시 읽는다 — 그 자리가 이 conn 을 돌려준다. */
    private static DbSourceRepository stored(DbSource conn) {
        DbSourceRepository repository = mock(DbSourceRepository.class);
        when(repository.findById(conn.getId())).thenReturn(Optional.of(conn));
        return repository;
    }
}
