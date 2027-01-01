package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.report.ReportRefreshPolicy;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.scheduler.LeaseService;
import com.daquv.quvi.service.sql.DesignatedOperator;
import com.daquv.quvi.util.ProductZone;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 자동 갱신의 cron·허용 창은 호스트 시간대가 아니라 제품 존(KST)의 벽시계로 읽고, 적는 확인·갱신 시각은
 * 보고서의 갱신 시각처럼 서버 시계로 적는다. 시계가 KST 가 아닌 서버에서도 "매일 06:10" 과 밤 창이 화면이 보여 준 시각에 맞고,
 * 한 보고서 화면에 같은 갱신이 서로 다른 두 시각으로 뜨지 않아야 한다.
 */
class ReportAutoRefreshUsesProductZoneTest {

    private static final Long REPORT_ID = 7L;
    private static final String OWNER = "owner@daquv.com";
    // UTC 서버의 03:00 = KST 12:00.
    private static final Clock UTC_SERVER = Clock.fixed(Instant.parse("2026-09-01T03:00:00Z"), ZoneOffset.UTC);

    @Test
    void dispatcherBuiltBySpringWritesOnTheServerClock() throws Exception {
        ReportAutoRefreshDispatcher dispatcher = new ReportAutoRefreshDispatcher(
                mock(ReportRepository.class), mock(RefreshPolicyStore.class), mock(ReportWatermarkProbe.class),
                mock(ReportService.class), mock(ReportRefreshTargetResolver.class), mock(SettingService.class),
                mock(DesignatedOperator.class), mock(LeaseService.class), mock(RefreshSourceSlots.class), 1);
        try {
            assertThat(clockOf(dispatcher).getZone()).isEqualTo(ZoneId.systemDefault());
        } finally {
            dispatcher.shutdown();
        }
    }

    @Test
    void settingsServiceBuiltBySpringReadsTheProductZone() throws Exception {
        ReportAutoRefreshSettingsService service = new ReportAutoRefreshSettingsService(
                mock(ReportAccessPolicy.class), mock(RefreshPolicyStore.class),
                mock(ReportWatermarkSuggester.class), mock(UserRepository.class));
        assertThat(clockOf(service).getZone()).isEqualTo(ProductZone.ZONE);
    }

    @Test
    void onAUtcServerTheCheckIsStoredOnTheServerClockInsideAProductZoneWindow() {
        RefreshPolicyStore store = enabledPolicyWithWindow("11:00-13:00");

        tickOn(store);

        assertThat(store.readReportPolicy(REPORT_ID).getLastCheckedAt())
                .as("확인 시각을 KST 로 적으면 서버 시계로 적힌 보고서의 갱신 시각과 한 화면에서 9시간 어긋난다")
                .isEqualTo(LocalDateTime.of(2026, 9, 1, 3, 0));
    }

    @Test
    void onAUtcServerTheWindowIsNotReadOnTheServerClock() {
        RefreshPolicyStore store = enabledPolicyWithWindow("02:00-04:00");

        tickOn(store);

        assertThat(store.readReportPolicy(REPORT_ID).getLastCheckedAt())
                .as("서버 시계로는 창 안이지만 KST 12:00 은 창 밖이다")
                .isNull();
    }

    @Test
    void onAUtcServerADailyCronFiresAtItsProductWallClockTime() {
        ReportRefreshPolicy policy = new ReportRefreshPolicy();
        policy.setCron("0 10 6 * * *");                      // 매일 06:10 KST = 전날 21:10 UTC
        policy.setLastCheckedAt(LocalDateTime.of(2026, 3, 1, 21, 10));

        assertThat(ReportRefreshSchedule.isDue(policy, 60, 60, LocalDateTime.of(2026, 3, 2, 6, 10), ZoneOffset.UTC))
                .as("서버 시계의 06:10 은 KST 15:10 — 다음 발화 전이다")
                .isFalse();
        assertThat(ReportRefreshSchedule.isDue(policy, 60, 60, LocalDateTime.of(2026, 3, 2, 21, 10), ZoneOffset.UTC))
                .isTrue();
    }

    @Test
    void aCheckStoredOnTheProductClockBeforeTheChangeDoesNotStallTheSchedule() {
        LocalDateTime now = LocalDateTime.of(2026, 9, 1, 3, 0);
        ReportRefreshPolicy policy = new ReportRefreshPolicy();
        policy.setLastCheckedAt(now.plusHours(9));           // 같은 시각을 KST 로 적었던 행

        assertThat(ReportRefreshSchedule.isDue(policy, 60, 3600, now, ZoneOffset.UTC))
                .as("서버 시계로 읽으면 9시간 뒤의 확인이라, 그대로 두면 그만큼 자동 갱신이 멈춘다")
                .isTrue();

        policy.setLastCheckedAt(now.plusSeconds(30));        // 시계가 30초 앞선 instance 가 방금 적은 행
        assertThat(ReportRefreshSchedule.isDue(policy, 60, 3600, now, ZoneOffset.UTC))
                .as("하한 안쪽의 미래는 instance 사이 시계 차이다 — 다시 돌리면 한 회차가 두 번 돈다")
                .isFalse();
    }

    private static RefreshPolicyStore enabledPolicyWithWindow(String window) {
        RefreshPolicyStore store = new RefreshPolicyStore(new InMemoryAutoRefreshRows(), 60, 1, 3000, window);
        ReportRefreshPolicy seed = new ReportRefreshPolicy();
        seed.setEnabled(true);
        store.writeReportPolicy(REPORT_ID, seed);
        return store;
    }

    // 좌표를 못 찾는 회차라 갱신 없이 확인 시각만 적힌다 — 이 테스트가 보는 것은 그 시각과 창이다.
    private static void tickOn(RefreshPolicyStore store) {
        Report report = Report.builder().userId(OWNER).universeId(1L).title("월간 매출").build();
        ReflectionTestUtils.setField(report, "reportId", REPORT_ID);
        ReportRepository reports = mock(ReportRepository.class);
        when(reports.findAllById(any())).thenReturn(List.of(report));
        SettingService settingService = mock(SettingService.class);
        when(settingService.universeIdOf(OWNER)).thenReturn(1L);
        UserRepository users = mock(UserRepository.class);
        when(users.findLive(OWNER)).thenReturn(Optional.of(User.builder().userId(OWNER).build()));
        ReportRefreshTargetResolver targetResolver = mock(ReportRefreshTargetResolver.class);
        when(targetResolver.resolveAll(any())).thenReturn(List.of());

        new ReportAutoRefreshDispatcher(reports, store, new ReportWatermarkProbe(null), mock(ReportService.class),
                targetResolver, settingService, new DesignatedOperator(users),
                ReportAutoRefreshAcrossInstancesTest.freeLeases(), Runnable::run, UTC_SERVER).tick();
    }

    private static Clock clockOf(Object holder) throws Exception {
        Field f = holder.getClass().getDeclaredField("clock");
        f.setAccessible(true);
        return (Clock) f.get(holder);
    }
}
