package com.daquv.quvi.controller;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.entity.QueryGuardSql;
import com.daquv.quvi.entity.QueryGuardVerdict;
import com.daquv.quvi.entity.QueryGuardSqlState;
import com.daquv.quvi.service.queryguard.QueryGuardConnectionSettingService;
import com.daquv.quvi.service.queryguard.QueryGuardSettingsResolver;
import com.daquv.quvi.service.queryguard.QueryGuardSqlLifecycleService;
import com.daquv.quvi.service.queryguard.QueryGuardSqlQueryService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Query Guard Pool·Verdict Log 와 차단 기준은 호출자가 선 Universe 가 묶은 DB Source 의 것만
 * 읽고 바꾼다. 행 id 로 지목해도 그 행의 DB Source 로 되짚어 재고, DB Source 를 비운 목록은 배포 전체가 아니라
 * 자기 범위의 DB Source 들로 좁혀진다.
 *
 * Rule: AR-I17
 */
class QueryGuardPoolUniverseScopeTest {

    private static final long OWN_CONN = 3L;
    private static final long FOREIGN_CONN = 9L;
    private static final long FOREIGN_SQL = 100L;

    private final QueryGuardSqlLifecycleService lifecycle = mock(QueryGuardSqlLifecycleService.class);
    private final QueryGuardSqlQueryService queryService = mock(QueryGuardSqlQueryService.class);
    private final UniverseScopeGuard guard = mock(UniverseScopeGuard.class);
    private final QueryGuardPoolController pool = new QueryGuardPoolController(
            lifecycle, queryService, mock(QueryGuardSettingsResolver.class), guard);
    private final QueryGuardConnectionSettingController setting = new QueryGuardConnectionSettingController(
            mock(QueryGuardConnectionSettingService.class), guard);
    private final QueryGuardGateLogController verdictLog = new QueryGuardGateLogController(queryService, guard);

    @BeforeEach
    void foreignConnectionIsRefused() {
        doThrow(new BusinessException(ExceptionMessage.NOT_AUTHORIZED)).when(guard).requireConnection(FOREIGN_CONN);
        when(lifecycle.findById(FOREIGN_SQL)).thenReturn(
                QueryGuardSql.builder().id(FOREIGN_SQL).dbConnectionId(FOREIGN_CONN).build());
    }

    @Test
    void listWithoutDbSourceReadsOnlyTheCallersDbSources() {
        when(guard.requireCallerConnectionIds()).thenReturn(List.of(OWN_CONN));
        Page<Map<String, Object>> own = new PageImpl<>(List.of(Map.of("dbConnectionId", OWN_CONN)));
        when(queryService.listByState(eq(List.of(OWN_CONN)), eq(QueryGuardSqlState.SAFE), any())).thenReturn(own);

        assertThat(pool.list(null, QueryGuardSqlState.SAFE, null, 0, 20).getBody().getData()).isSameAs(own);
    }

    @Test
    void verdictLogWithoutDbSourceReadsOnlyTheCallersDbSources() {
        when(guard.requireCallerConnectionIds()).thenReturn(List.of(OWN_CONN));
        Page<QueryGuardVerdict> own = new PageImpl<>(List.of(QueryGuardVerdict.builder().sqlId(1L).build()));
        when(queryService.listVerdicts(eq(List.of(OWN_CONN)), eq(null), any())).thenReturn(own);

        assertThat(verdictLog.list(null, null, null, 0, 20).getBody().getData()).isSameAs(own);
    }

    @Test
    void anotherUniversesDbSourceIsRefusedOnEveryDbSourcePath() {
        assertRefused(() -> pool.summary(FOREIGN_CONN));
        assertRefused(() -> pool.list(FOREIGN_CONN, QueryGuardSqlState.BLOCKED, null, 0, 20));
        assertRefused(() -> verdictLog.list(FOREIGN_CONN, null, null, 0, 20));
        assertRefused(() -> pool.injectSafe(Map.of("dbConnectionId", FOREIGN_CONN, "sql", "SELECT 1")));
        assertRefused(() -> pool.injectSafeBulk(Map.of("dbConnectionId", FOREIGN_CONN, "sqls", List.of("SELECT 1"))));
        assertRefused(() -> setting.get(FOREIGN_CONN));
        assertRefused(() -> setting.save(FOREIGN_CONN, Map.of("similarityBlockThreshold", 0.5)));
    }

    @Test
    void aRowOfAnotherUniversesDbSourceIsRefusedById() {
        assertRefused(() -> pool.detail(FOREIGN_SQL));
        assertRefused(() -> pool.demote(FOREIGN_SQL, null));
        assertRefused(() -> pool.requeue(FOREIGN_SQL, null));
        assertRefused(() -> pool.delete(FOREIGN_SQL));
    }

    @Test
    void bulkDeleteIsRefusedWhenAnyRowIsAnotherUniverses() {
        when(lifecycle.dbConnectionIdsOf(List.of(1L, FOREIGN_SQL)))
                .thenReturn(new LinkedHashSet<>(List.of(OWN_CONN, FOREIGN_CONN)));

        assertRefused(() -> pool.deleteBulk(Map.of("ids", List.of(1L, FOREIGN_SQL))));
    }

    @Test
    void aMissingRowIsNotFoundRatherThanPassed() {
        assertThatThrownBy(() -> pool.delete(404L))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.NOT_FOUND));
    }

    private static void assertRefused(Runnable call) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.NOT_AUTHORIZED));
    }
}
