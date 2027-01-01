package com.daquv.quvi.service.report;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.federation.federationsql.StatementSourcePlanner;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import com.daquv.quvi.service.universe.UniverseService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 자동 갱신이 소스별 상한에 세는 좌표는 refresh 가 그 보고서의 SQL 을 실제로 보내는 좌표와 같다.
 * datasetsJson 이 없는 옛 보고서도 refresh 처럼 flat 필드로 합성한 데이터셋 하나로 풀린다 — Saved SQL 이 없으면
 * 기본 좌표가 아니라 그 SQL 이 저장하면 박힐 좌표다.
 */
class ReportRefreshTargetResolverTest {

    private static final String OWNER = "user1";
    private static final long UNIVERSE = 10L;
    private static final long DEFAULT_SOURCE = 1L;
    private static final long OTHER_SOURCE = 2L;
    private static final long REPORT_ID = 42L;
    private static final String SQL = "SELECT * FROM SALES";

    private final DbSource defaultConnection = DbSource.builder().id(DEFAULT_SOURCE).build();
    private final DbSource otherConnection = DbSource.builder().id(OTHER_SOURCE).build();

    private TextStoreService textStore;
    private SavedSqlBindingService savedSql;
    private ReportRefreshTargetResolver resolver;

    @BeforeEach
    void setUp() {
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(OWNER)).thenReturn(UNIVERSE);
        StatementSourcePlanner planner = mock(StatementSourcePlanner.class);
        when(planner.deriveBinding(SQL, OWNER, UNIVERSE)).thenReturn(OTHER_SOURCE);
        DbSourceService connections = mock(DbSourceService.class);
        when(connections.defaultDbSourceForTurn(OWNER, UNIVERSE)).thenReturn(Optional.of(defaultConnection));
        when(connections.dbSourceForTurn(OWNER, UNIVERSE, OTHER_SOURCE)).thenReturn(Optional.of(otherConnection));
        savedSql = mock(SavedSqlBindingService.class);
        ReportDatasetSource source = new ReportDatasetSource(mock(Nl2sqlResultStorageService.class), settings,
                mock(UniverseService.class), planner, connections, savedSql, mock(ObjectProvider.class));
        textStore = mock(TextStoreService.class);
        resolver = new ReportRefreshTargetResolver(source, textStore);
    }

    @Test
    void legacyInlineReportCountsTheSourceItsSqlRunsOn() {
        when(textStore.read(eq(TextStoreEntityType.CUSTOM_REPORT), eq(String.valueOf(REPORT_ID)), anyString()))
                .thenAnswer(inv -> "sqlQuery".equals(inv.getArgument(2)) ? SQL : null);

        assertThat(resolver.resolveAll(report(null))).containsExactly(otherConnection);
    }

    @Test
    void legacySavedSqlReportCountsTheSavedCoordinate() {
        when(textStore.read(any(), anyString(), anyString())).thenReturn(null);
        when(savedSql.resolveExecutionTarget(700L, OWNER)).thenReturn(otherConnection);

        assertThat(resolver.resolveAll(report(700L))).containsExactly(otherConnection);
    }

    @Test
    void legacyReportWithoutSqlCountsNoSource() {
        when(textStore.read(any(), anyString(), anyString())).thenReturn(null);

        assertThat(resolver.resolveAll(report(null))).isEmpty();
    }

    private static Report report(Long bookmarkId) {
        Report report = Report.builder().userId(OWNER).universeId(UNIVERSE).title("r").bookmarkId(bookmarkId).build();
        ReflectionTestUtils.setField(report, "reportId", REPORT_ID);
        return report;
    }
}
