package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.report.ReportRefreshPolicy;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.scheduler.LeaseService;
import com.daquv.quvi.service.sql.DesignatedOperator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 인스턴스가 둘이어도 같은 보고서는 한 번만 갱신된다. 먼저 쥔 인스턴스가 갱신 중이면 다른 인스턴스는
 * 건너뛰고, 먼저 쥔 쪽이 끝나 놓은 뒤에 늦게 온 인스턴스는 이미 갱신된 보고서를 다시 돌리지 않는다.
 *
 * Rule: CR-C27
 */
class ReportAutoRefreshAcrossInstancesTest {

    private static final Long REPORT_ID = 7L;
    private static final String OWNER = "owner@daquv.com";
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-09-01T03:00:00Z"), ZoneOffset.UTC);

    private RefreshPolicyStore policyStore;
    private ReportRepository reports;
    private ReportRefreshTargetResolver targetResolver;
    private ReportService reportService;
    private SettingService settingService;
    private final AtomicInteger refreshes = new AtomicInteger();
    private final Map<String, String> heldBy = new ConcurrentHashMap<>();
    private Runnable whileRefreshing = () -> { };

    @BeforeEach
    void setUp() {
        policyStore = new RefreshPolicyStore(new InMemoryAutoRefreshRows(), 60, 1, 3000, "");

        Report report = Report.builder().userId(OWNER).universeId(1L).title("r").build();
        ReflectionTestUtils.setField(report, "reportId", REPORT_ID);
        ReportRefreshPolicy policy = new ReportRefreshPolicy();
        policy.setEnabled(true);
        policyStore.writeReportPolicy(REPORT_ID, policy);

        reports = mock(ReportRepository.class);
        when(reports.findAllById(any())).thenReturn(List.of(report));
        targetResolver = mock(ReportRefreshTargetResolver.class);
        when(targetResolver.resolveAll(report)).thenReturn(List.of(DbSource.builder().id(1L).build()));
        settingService = mock(SettingService.class);
        when(settingService.universeIdOf(OWNER)).thenReturn(1L);
        reportService = mock(ReportService.class);
        doAnswer(inv -> {
            refreshes.incrementAndGet();
            whileRefreshing.run();
            return null;
        }).when(reportService).refresh(anyLong(), anyString());
    }

    /** 다른 인스턴스가 없는 배포 — lease 는 언제나 비어 있다. */
    static LeaseService freeLeases() {
        LeaseService leases = mock(LeaseService.class);
        when(leases.self()).thenReturn(new LeaseService.Owner("only", "boot-only"));
        when(leases.tryAcquire(anyString(), any(), anyLong())).thenReturn(true);
        return leases;
    }

    /** 한 인스턴스의 lease 창구 — 쥔 키를 인스턴스 사이에서 나눠 보는 것만 실제와 같다. */
    private LeaseService leasesOf(String instanceId) {
        LeaseService.Owner owner = new LeaseService.Owner(instanceId, "boot-" + instanceId);
        LeaseService leases = mock(LeaseService.class);
        when(leases.self()).thenReturn(owner);
        when(leases.tryAcquire(anyString(), any(), anyLong()))
                .thenAnswer(inv -> heldBy.putIfAbsent(inv.getArgument(0), instanceId) == null);
        doAnswer(inv -> heldBy.remove(inv.<String>getArgument(0), instanceId))
                .when(leases).release(anyString(), any());
        return leases;
    }

    private ReportAutoRefreshDispatcher instance(String instanceId, List<Runnable> queue) {
        return new ReportAutoRefreshDispatcher(reports, policyStore, new ReportWatermarkProbe(null), reportService,
                targetResolver, settingService, mock(DesignatedOperator.class), leasesOf(instanceId), queue::add,
                CLOCK);
    }

    @Test
    void aReportBeingRefreshedByOneInstanceIsSkippedByTheOther() {
        List<Runnable> queueA = new ArrayList<>();
        List<Runnable> queueB = new ArrayList<>();
        ReportAutoRefreshDispatcher a = instance("a", queueA);
        ReportAutoRefreshDispatcher b = instance("b", queueB);

        // 두 인스턴스가 같은 tick 에 같은 보고서를 due 로 보고 각자 제출한 상태다.
        a.tick();
        b.tick();
        assertThat(queueA).hasSize(1);
        assertThat(queueB).hasSize(1);

        // a 가 갱신하는 동안 b 의 제출분이 돈다.
        whileRefreshing = () -> queueB.forEach(Runnable::run);
        queueA.forEach(Runnable::run);

        assertThat(refreshes).as("인스턴스마다 갱신하면 같은 보고서가 고객 DB 에 두 번 나간다").hasValue(1);
        assertThat(heldBy).as("끝난 갱신은 lease 를 놓는다").isEmpty();
    }

    @Test
    void aReportAlreadyRefreshedByTheOtherInstanceIsNotRefreshedAgainAfterItsLeaseIsReleased() {
        List<Runnable> queueA = new ArrayList<>();
        List<Runnable> queueB = new ArrayList<>();
        ReportAutoRefreshDispatcher a = instance("a", queueA);
        ReportAutoRefreshDispatcher b = instance("b", queueB);

        a.tick();
        b.tick();
        // a 가 끝나고 lease 를 놓은 뒤에야 b 의 제출분이 돈다 — lease 는 비어 있어 b 가 쥘 수 있다.
        queueA.forEach(Runnable::run);
        queueB.forEach(Runnable::run);

        assertThat(refreshes).as("늦게 온 인스턴스는 tick 시작에 읽은 낡은 정책이 아니라 최신 확인 시각을 본다")
                .hasValue(1);
    }
}
