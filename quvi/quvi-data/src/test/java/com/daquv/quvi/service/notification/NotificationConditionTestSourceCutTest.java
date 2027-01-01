package com.daquv.quvi.service.notification;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.sql.SqlExecutor;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 조건 시험이 행을 끝까지 셀 때 소스(PROXY gateway)가 앞 행만 돌려주고 뒤에 더 있다고 밝혔으면, 받은 행 수를
 * 전체 행 수로 내지 않고 하한("더 있음")으로 낸다. 소스가 자르지 않은 결과의 행 수는 그대로 전체다.
 *
 * Rule: PX-C14
 */
class NotificationConditionTestSourceCutTest {

    private static final String SQL = "SELECT id FROM orders WHERE overdue = 1";
    private static final Long BINDING = 3L;

    @Test
    void aCountTheSourceCutIsReportedAsALowerBound() {
        NotificationConditionRunner.Check check = runner(4, true).check("alice", SQL, BINDING, true);

        assertThat(check.failure()).isNull();
        assertThat(check.met()).isTrue();
        assertThat(check.rows()).isEqualTo(4);
        assertThat(check.more()).isTrue();
    }

    @Test
    void aCountTheSourceDidNotCutIsTheWholeCount() {
        NotificationConditionRunner.Check check = runner(4, false).check("alice", SQL, BINDING, true);

        assertThat(check.failure()).isNull();
        assertThat(check.rows()).isEqualTo(4);
        assertThat(check.more()).isFalse();
    }

    private static NotificationConditionRunner runner(int rowsReceived, boolean sourceCut) {
        DbSource connection = mock(DbSource.class);
        DbSourceService dbSources = mock(DbSourceService.class);
        when(dbSources.dbSourceForTurn("alice", BINDING)).thenReturn(Optional.of(connection));
        FederationQueryExecutor executor = mock(FederationQueryExecutor.class);
        when(executor.executeShapedStreaming(eq(SQL), eq(connection), anyString(), eq("alice"), anyInt(), any()))
                .thenAnswer(inv -> {
                    SqlExecutor.RowBatchHandler sink = inv.getArgument(5);
                    sink.onHeader(List.of());
                    for (int i = 0; i < rowsReceived && sink.wantsMore(); i++) {
                        sink.onBatch(List.<Object[]>of(new Object[]{i}));
                    }
                    return new FederationQueryExecutor.ShapedStream(List.of(), false, Set.of(), null, null, null,
                            null, sourceCut);
                });
        return new NotificationConditionRunner(dbSources, executor);
    }
}
