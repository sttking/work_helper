package com.daquv.quvi.service.queryguard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.sql.BigQueryService;
import com.daquv.quvi.service.sql.JdbcSubjectSession;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteDataSourceFactory;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteService;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteService.ExecuteScope;

/**
 * Purpose: incident — 2026-11-14, Schedule 탭의 실측 중지가 화면의 기본 DB Source 만 취소해, 야간 cycle 이 다른
 * DB Source 를 재는 중이면 "취소할 실측이 없다"고 답하고 고객 DB 부하는 계속됐다. DB Source 를 지정하지 않은
 * 취소는 열린 실측 구간을 DB Source 를 가리지 않고 모두 끊는다.
 */
class QueryGuardExecuteCancelAllTest {

    private final QueryGuardExecuteService service = new QueryGuardExecuteService(
            mock(QueryGuardExecuteDataSourceFactory.class), mock(DbSourceRepository.class),
            mock(QueryGuardSettingsResolver.class), mock(JdbcSubjectSession.class), mock(BigQueryService.class));

    @AfterEach
    void tearDown() {
        service.shutdown();
    }

    @Test
    @DisplayName("DB Source 를 지정하지 않은 취소는 열린 실측 구간을 모두 끊는다")
    void cancelAllReachesEveryOpenScope() {
        try (ExecuteScope measuring = service.openScope(7L);
             ExecuteScope other = service.openScope(9L)) {

            assertThat(service.cancelAll()).containsExactlyInAnyOrder(7L, 9L);
            assertThat(measuring.isCancelled()).isTrue();
            assertThat(other.isCancelled()).isTrue();
        }
    }

    @Test
    @DisplayName("열린 실측 구간이 없으면 아무것도 끊지 않았다고 답한다")
    void cancelAllWithNothingOpenReportsNothing() {
        try (ExecuteScope closed = service.openScope(7L)) {
            assertThat(closed.isCancelled()).isFalse();
        }

        assertThat(service.cancelAll()).isEmpty();
    }
}
