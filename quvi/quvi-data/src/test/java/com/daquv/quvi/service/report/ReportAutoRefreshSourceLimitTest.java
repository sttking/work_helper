package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.report.ReportRefreshPolicy;
import com.daquv.quvi.dto.report.WatermarkTarget;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.sql.DesignatedOperator;
import com.daquv.quvi.service.sql.SqlExecutor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 자동 갱신의 소스별 상한과 워터마크 확인은 보고서의 대표 좌표 하나가 아니라 dataset 마다
 * 실제로 도는 좌표에 걸린다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>refresh 하나는 그 dataset 들이 도는 좌표 전부의 상한에 함께 센다 — 한 소스라도 꽉 찼으면 돌지 않는다.</li>
 *   <li>그 슬롯은 전부 잡거나 하나도 안 잡는다 — 못 돈 refresh 가 다른 소스의 슬롯을 물고 있지 않는다.</li>
 *   <li>감시 테이블마다 그것을 읽는 dataset 의 좌표에서 잰다. 그 좌표가 보고서에서 사라졌으면 다른 소스로
 *       대신 재지 않고 거부한다.</li>
 * </ul>
 *
 * Rule: CR-C27
 */
class ReportAutoRefreshSourceLimitTest {

    private static final String OWNER = "owner@daquv.com";

    private RefreshPolicyStore policyStore;
    private ReportRefreshTargetResolver targetResolver;
    private ReportService reportService;

    @BeforeEach
    void setUp() {

        policyStore = new RefreshPolicyStore(new InMemoryAutoRefreshRows(), 60, 1, 3000, "");

        targetResolver = mock(ReportRefreshTargetResolver.class);
        reportService = mock(ReportService.class);
    }

    private static DbSource source(long id) {
        return DbSource.builder().id(id).build();
    }

    private Report enabledReport(long reportId, DbSource... sources) {
        Report report = Report.builder().userId(OWNER).universeId(1L).title("r" + reportId).build();
        ReflectionTestUtils.setField(report, "reportId", reportId);
        ReportRefreshPolicy policy = new ReportRefreshPolicy();
        policy.setEnabled(true);
        policyStore.writeReportPolicy(reportId, policy);
        when(targetResolver.resolveAll(report)).thenReturn(List.of(sources));
        return report;
    }

    @Test
    void refreshIsCountedAgainstEverySourceItsDatasetsRunAtAllOrNone() {
        DbSource first = source(1L);
        DbSource second = source(2L);
        Report onFirst = enabledReport(10L, first);
        Report onBoth = enabledReport(20L, second, first);
        Report onSecond = enabledReport(30L, second);

        ReportRepository reports = mock(ReportRepository.class);
        when(reports.findAllById(any())).thenReturn(List.of(onFirst, onBoth, onSecond));
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(OWNER)).thenReturn(1L);

        Set<Long> refreshed = ConcurrentHashMap.newKeySet();
        doAnswer(inv -> {
            refreshed.add(inv.getArgument(0));
            return null;
        }).when(reportService).refresh(anyLong(), anyString());

        // 제출된 refresh 를 tick 안에서 돌리지 않고 쌓아 둔다 — tick 이 끝난 시점에 모두 "도는 중"이다.
        List<Runnable> submitted = new ArrayList<>();
        ReportAutoRefreshDispatcher dispatcher = new ReportAutoRefreshDispatcher(reports, policyStore,
                new ReportWatermarkProbe(null), reportService, targetResolver, settings,
                mock(DesignatedOperator.class), ReportAutoRefreshAcrossInstancesTest.freeLeases(), submitted::add, Clock.systemDefaultZone());
        dispatcher.tick();

        assertThat(dispatcher.inFlightReportIds())
                .as("두 소스에 걸친 보고서를 대표 소스 하나로만 세면, 꽉 찬 다른 소스에 refresh 가 하나 더 얹힌다")
                .doesNotContain(20L)
                .as("못 돈 보고서가 비어 있던 소스의 슬롯을 물고 있으면 그 소스만 쓰는 보고서가 굶는다")
                .containsExactlyInAnyOrder(10L, 30L);

        submitted.forEach(Runnable::run);
        assertThat(dispatcher.inFlightReportIds()).isEmpty();
        assertThat(refreshed).containsExactlyInAnyOrder(10L, 30L);
    }

    @Test
    void eachWatchTableIsMeasuredAtTheSourceOfTheDatasetThatReadsIt() {
        FederationQueryExecutor executor = mock(FederationQueryExecutor.class);
        Map<String, Long> ranAt = new LinkedHashMap<>();
        doAnswer(inv -> {
            String sql = inv.getArgument(0);
            ranAt.put(sql.substring(sql.lastIndexOf(' ') + 1), inv.<DbSource>getArgument(1).getId());
            List<Object[]> rows = new ArrayList<>();
            rows.add(new Object[]{1});
            inv.<SqlExecutor.RowBatchHandler>getArgument(5).onBatch(rows);
            return null;
        }).when(executor).executeShapedStreaming(anyString(), any(), anyString(), anyString(), anyInt(), any());

        ReportRefreshPolicy policy = new ReportRefreshPolicy();
        policy.setProbes(List.of(
                new WatermarkTarget("sales.orders", null, 2L),
                new WatermarkTarget("hr.people", null, 1L),
                new WatermarkTarget("legacy.saved", null)));

        new ReportWatermarkProbe(executor).measure(policy, List.of(source(1L), source(2L)), "wf", OWNER);

        assertThat(ranAt)
                .as("다른 dataset 의 소스에서 재면 실패하거나, 같은 이름의 다른 테이블을 재고 '변경 없음' 이라 답한다")
                .containsEntry("sales.orders", 2L)
                .containsEntry("hr.people", 1L)
                .as("좌표가 기록되기 전에 고른 대상은 보고서의 첫 좌표에서 잰다 — 지금까지와 같다")
                .containsEntry("legacy.saved", 1L);
    }

    @Test
    void watchTableWhoseSourceLeftTheReportIsRejectedNotMeasuredElsewhere() {
        FederationQueryExecutor executor = mock(FederationQueryExecutor.class);
        ReportRefreshPolicy policy = new ReportRefreshPolicy();
        policy.setProbes(List.of(new WatermarkTarget("sales.orders", null, 9L)));

        assertThatThrownBy(() -> new ReportWatermarkProbe(executor)
                .measure(policy, List.of(source(1L)), "wf", OWNER))
                .as("남은 소스로 대신 재면 그 테이블의 변경을 조용히 놓친다 — 감시 대상을 다시 고르라고 말해야 한다")
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("choose the watch tables again");
    }
}
