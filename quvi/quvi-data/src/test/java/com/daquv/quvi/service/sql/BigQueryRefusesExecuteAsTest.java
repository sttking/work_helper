package com.daquv.quvi.service.sql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import com.daquv.quvi.dto.dbsource.ExecuteAsSettingDto;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.RefusedBeforeExecutionException;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.queryguard.QueryGuardSettingsResolver;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteDataSourceFactory;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteService;

/**
 * Purpose: invariant — <b>Execute as subject 가 켜진 BigQuery 연결은 서비스 계정으로 나가지 않는다.</b> BigQuery 에는
 * session 신원을 바꾸는 수단이 없으므로, 실행기의 BigQuery 입구 전부와 Query Guard 의 측정 실행은 job 을 보내기 전에
 * 거부한다. 켜지 않은 연결은 종전처럼 나간다.
 *
 * Rule: SX-I10
 */
class BigQueryRefusesExecuteAsTest {

    private static final DbSource BIGQUERY =
            DbSource.builder().id(7L).dbType(DbType.BIGQUERY).databaseName("proj").build();

    private static JdbcSubjectSession session(boolean enabled) {
        ExecuteAsSettingService settings = mock(ExecuteAsSettingService.class);
        when(settings.current(any())).thenReturn(enabled
                ? new ExecuteAsSettingDto(true, "{{userId}}", false) : ExecuteAsSettingDto.OFF);
        return new JdbcSubjectSession(settings);
    }

    private static final SqlExecutor.RowBatchHandler IGNORE = new SqlExecutor.RowBatchHandler() {
        @Override
        public void onHeader(List<ColumnHeader> columns) {
        }

        @Override
        public void onBatch(List<Object[]> batch) {
        }
    };

    @Test
    @DisplayName("켜진 BigQuery 연결은 실행기의 어느 입구로 와도 job 을 보내기 전에 거부한다")
    void everyExecutorEntryRefusesBeforeTheJob() {
        BigQueryService bigQuery = mock(BigQueryService.class);
        SqlExecutor executor = new SqlExecutor(mock(JdbcTemplateResolver.class), bigQuery, mock(SalesforceService.class),
                mock(ProxyService.class), session(true), 0);
        ExecutableSql sql = ExecutableSqlFixtures.of("SELECT 1");

        List<Executable> entries = List.of(
                () -> executor.execute(sql, BIGQUERY, "wf", "user1", Exemption.because("test")),
                () -> executor.executeStreaming(sql, BIGQUERY, "wf", "user1", 100, IGNORE, Exemption.because("test")),
                () -> executor.streamBounded(sql, BIGQUERY, new SqlExecutor.BoundedRead(10), "wf", "user1", IGNORE, Exemption.because("test")),
                () -> executor.openBigQueryFederationRead(sql, BIGQUERY, Exemption.because("test")));
        for (Executable entry : entries) {
            assertThatThrownBy(entry::execute)
                    .isInstanceOf(RefusedBeforeExecutionException.class)
                    .hasMessageContaining("실행하지 않았습니다");
        }
        verifyNoInteractions(bigQuery);
    }

    @Test
    @DisplayName("켜지 않은 BigQuery 연결은 종전처럼 job 으로 나간다")
    void offConnectionStillRuns() {
        BigQueryService bigQuery = mock(BigQueryService.class);
        SqlExecutor executor = new SqlExecutor(mock(JdbcTemplateResolver.class), bigQuery, mock(SalesforceService.class),
                mock(ProxyService.class), session(false), 0);

        executor.openBigQueryFederationRead(ExecutableSqlFixtures.of("SELECT 1"), BIGQUERY, Exemption.because("test"));

        verify(bigQuery).openFederationRead(BIGQUERY, "SELECT 1");
    }

    @Test
    @DisplayName("켜진 BigQuery 연결의 Query Guard 측정 실행은 job 을 보내지 않고 refused 다")
    void measuredRunIsRefused() {
        BigQueryService bigQuery = mock(BigQueryService.class);
        QueryGuardExecuteService guard = new QueryGuardExecuteService(mock(QueryGuardExecuteDataSourceFactory.class),
                mock(DbSourceRepository.class), mock(QueryGuardSettingsResolver.class), session(true), bigQuery);

        QueryGuardExecuteService.MeasuredRun run =
                guard.executeMeasuredOnce(BIGQUERY, ExecutableSqlFixtures.of("SELECT 1"), "user1", null);

        assertThat(run.refused()).isTrue();
        verifyNoInteractions(bigQuery);
    }
}
