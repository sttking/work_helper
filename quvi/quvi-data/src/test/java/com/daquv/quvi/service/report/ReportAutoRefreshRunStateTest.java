package com.daquv.quvi.service.report;

import com.daquv.quvi.fixture.AccountRows;
import com.daquv.quvi.dto.report.ReportRefreshPolicy;
import com.daquv.quvi.dto.report.ReportRefreshResponse;
import com.daquv.quvi.dto.report.WatermarkTarget;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.sql.DesignatedOperator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.sql.SQLNonTransientConnectionException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 자동 갱신의 두 쓰기(사용자 설정 / 확인 결과)는 서로를 되돌리지 않고, 돌지
 * 못한 회차도 사용자에게 보이는 흔적을 남긴다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>갱신이 도는 동안 저장한 설정은 그 갱신이 끝나며 옛 값으로 돌아가지 않는다 — 확인 결과는
 *       시작 시점 스냅샷이 아니라 최신 정책 위에 얹힌다.</li>
 *   <li>실행 좌표를 못 찾은 회차는 조용히 건너뛰지 않는다 — 사유와 확인 시각이 남아야 "켜져
 *       있는데 아무 일도 안 일어난다" 의 답이 화면에 있다.</li>
 *   <li>연속 실패는 다섯 번째에 멈추고, 도는 사이에 사용자가 푼 카운터를 그 전 누계로 되돌리지 않는다.</li>
 *   <li>지문은 그것을 잰 감시 목록에 대해서만 유효하다 — 도는 사이에 목록이 바뀌면 버린다.</li>
 *   <li>워터마크 변경은 갱신이 성공해야 소비된다 — 갱신이 실패했거나 측정이 상한을 넘어 멈춘 회차는
 *       기준 지문을 옮기지 않아, 다음 회차가 같은 변경을 다시 "바뀜"으로 본다.</li>
 *   <li>던지지 않고 끝난 dataset 실행 실패(응답에 실린 실패)도 던진 갱신과 같이 실패로 세고 기준 지문을 옮기지 않는다.</li>
 *   <li>소유자가 보고서의 Universe 를 떠났으면 갱신을 시도하지 않고 사유를 남겨 바로 멈춘다 —
 *       소유자 신원으로는 게이트를 못 지나 매 회차 같은 실패가 되기 때문이다.</li>
 *   <li>소유자 계정이 회수·만료됐으면 고객 DB 로 아무것도 보내지 않고 사유를 남겨 바로 멈춘다 — 자동 갱신의
 *       실행 주체는 소유자이고, 무효인 주체는 다른 신원으로 대신하지 않는다.</li>
 *   <li>도는 사이에 보고서가 지워졌으면 그 회차의 확인 결과는 자동 갱신 행을 되살리지 않는다 — 자식 행은
 *       부모가 있을 때만 생긴다.</li>
 *   <li>정책을 못 읽은 쓰기는 기본값 위에 쓰지 않고 실패한다 — 조회 장애 한 번이 사용자 설정을 지우고
 *       자동 갱신을 조용히 끄면 안 된다.</li>
 *   <li>실패 사유는 예외 원문이 아니라 분류된 문장으로 남는다 — 사유는 설정 화면으로 나가고, 드라이버
 *       메시지에는 DB 호스트·포트 같은 내부가 실려 온다.</li>
 * </ul>
 *
 * Rule: CR-C27, SX-I9, DL-I5
 */
class ReportAutoRefreshRunStateTest {

    private static final Long REPORT_ID = 7L;
    private static final String OWNER = "owner@daquv.com";
    private static final String DRIVER_MESSAGE =
            "Connection to db-internal.corp:5432 refused. Check that the hostname and port are correct";
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-09-01T03:00:00Z"), ZoneOffset.UTC);

    private RefreshPolicyStore policyStore;
    private Report report;
    private ReportRepository reports;
    private ReportRefreshTargetResolver targetResolver;
    private ReportService reportService;
    private SettingService settingService;
    private UserRepository users;
    private DesignatedOperator designatedOperator;
    private InMemoryAutoRefreshRows rows;

    @BeforeEach
    void setUp() {
        rows = new InMemoryAutoRefreshRows();

        policyStore = new RefreshPolicyStore(rows, 60, 1, 3000, "");

        report = Report.builder().userId(OWNER).universeId(1L).title("월간 매출").build();
        ReflectionTestUtils.setField(report, "reportId", REPORT_ID);

        reports = mock(ReportRepository.class);
        when(reports.findAllById(any())).thenReturn(List.of(report));

        targetResolver = mock(ReportRefreshTargetResolver.class);
        reportService = mock(ReportService.class);
        settingService = mock(SettingService.class);
        when(settingService.universeIdOf(OWNER)).thenReturn(1L);
        users = mock(UserRepository.class);
        when(users.findLive(OWNER)).thenReturn(Optional.of(User.builder().userId(OWNER).build()));
        designatedOperator = new DesignatedOperator(users);
    }

    /** refresh 를 tick 스레드에서 돌려, tick 이 돌아오면 그 회차의 기록까지 끝나 있다. */
    private ReportAutoRefreshDispatcher dispatcher() {
        return new ReportAutoRefreshDispatcher(reports, policyStore, new ReportWatermarkProbe(null),
                reportService, targetResolver, settingService, designatedOperator, ReportAutoRefreshAcrossInstancesTest.freeLeases(), Runnable::run, CLOCK);
    }

    private ReportRefreshPolicy stored() {
        return policyStore.readReportPolicy(REPORT_ID);
    }

    @Test
    void tickOfADeploymentWithNoPolicyReadsNoReport() {
        dispatcher().tick();

        verifyNoInteractions(reports);
    }

    @Test
    void tickDoesNotTreatAPolicyLeftBehindByADeletedReportAsACandidate() {
        ReportRefreshPolicy seed = new ReportRefreshPolicy();
        seed.setEnabled(true);
        policyStore.writeReportPolicy(REPORT_ID, seed);
        when(reports.findAllById(any())).thenReturn(List.of());

        dispatcher().tick();

        assertThat(dispatcher().inFlightReportIds()).isEmpty();
        verifyNoInteractions(reportService);
    }

    @Test
    void aRefreshThatEndsAfterItsReportWasDeletedDoesNotRecreateTheRow() {
        ReportRefreshPolicy seed = new ReportRefreshPolicy();
        seed.setEnabled(true);
        policyStore.writeReportPolicy(REPORT_ID, seed);
        DbSource target = mock(DbSource.class);
        when(target.getId()).thenReturn(1L);
        when(targetResolver.resolveAll(any())).thenReturn(List.of(target));

        // 갱신이 도는 사이에 보고서가 지워진다 — 보고서를 지우는 쪽이 정책 행도 지운다.
        doAnswer(inv -> {
            rows.deleteByReportId(REPORT_ID);
            return null;
        }).when(reportService).refresh(anyLong(), anyString());

        dispatcher().tick();

        assertThat(rows.isEmpty())
                .as("지워진 보고서의 확인 결과가 행을 새로 만들면 그 행은 주인도 지울 경로도 없다")
                .isTrue();
    }

    @Test
    void settingsSavedWhileARefreshIsRunningAreNotRolledBackByThatRefresh() {
        ReportRefreshPolicy seed = new ReportRefreshPolicy();
        seed.setEnabled(true);
        seed.setIntervalSec(600);
        policyStore.writeReportPolicy(REPORT_ID, seed);

        DbSource target = mock(DbSource.class);
        when(target.getId()).thenReturn(1L);
        when(targetResolver.resolveAll(any())).thenReturn(List.of(target));

        // 사용자가 갱신이 도는 사이에 자동 갱신을 끄고 주기를 늘린다.
        doAnswer(inv -> {
            ReportRefreshPolicy edited = new ReportRefreshPolicy();
            edited.setEnabled(false);
            edited.setIntervalSec(7200);
            policyStore.writeUserSettings(REPORT_ID, edited, false);
            return null;
        }).when(reportService).refresh(anyLong(), anyString());

        ReportAutoRefreshDispatcher running = dispatcher();
        running.tick();
        assertThat(running.inFlightReportIds()).isEmpty();

        assertThat(stored().isEnabled())
                .as("도는 사이에 끈 것을 그 회차가 되살리면 사용자에게는 '껐는데 계속 돈다' 로 보인다")
                .isFalse();
        assertThat(stored().getIntervalSec()).isEqualTo(7200);
        assertThat(stored().getLastRefreshedAt())
                .as("설정을 지키느라 실행 결과를 버리면 다음 tick 이 같은 회차를 또 돈다")
                .isNotNull();
    }

    @Test
    void unresolvableTargetIsRecordedInsteadOfSkippedSilently() {
        ReportRefreshPolicy seed = new ReportRefreshPolicy();
        seed.setEnabled(true);
        policyStore.writeReportPolicy(REPORT_ID, seed);
        when(targetResolver.resolveAll(any())).thenReturn(List.of());

        dispatcher().tick();

        assertThat(stored().getLastCheckedAt())
                .as("확인 시각을 안 밀면 화면에는 '켜져 있고 막힌 이유도 없는데 한 번도 확인 안 된' "
                        + "상태로만 보인다")
                .isNotNull();
        assertThat(stored().getConsecutiveFailures()).isEqualTo(1);
        assertThat(stored().getLastErrorReason())
                .as("무엇을 고쳐야 하는지가 사유에 있어야 한다")
                .contains("connection");
        assertThat(stored().isSuspended())
                .as("커넥션을 붙이는 사이의 몇 분을 영구 정지로 만들면 사용자가 다시 켜야 한다")
                .isFalse();
    }

    @Test
    void ownerWhoLeftTheReportsUniverseStopsAtOnceWithoutARefreshAttempt() {
        ReportRefreshPolicy seed = new ReportRefreshPolicy();
        seed.setEnabled(true);
        policyStore.writeReportPolicy(REPORT_ID, seed);
        when(settingService.universeIdOf(OWNER)).thenReturn(2L);
        doAnswer(inv -> {
            throw new AssertionError("소속이 바뀐 소유자의 보고서를 갱신하려 들면 게이트에서 매번 떨어진다");
        }).when(reportService).refresh(anyLong(), anyString());

        dispatcher().tick();

        assertThat(stored().isSuspended())
                .as("연속 실패 다섯 번을 기다리면 그동안 알아볼 수 없는 NOT_FOUND 만 쌓인다")
                .isTrue();
        assertThat(stored().getSuspendedReason()).contains("universe");
        assertThat(stored().getConsecutiveFailures()).isZero();
    }

    @Test
    void revokedOwnerStopsAtOnceWithoutTouchingTheCustomerDb() {
        ReportRefreshPolicy seed = new ReportRefreshPolicy();
        seed.setEnabled(true);
        seed.setProbes(List.of(new WatermarkTarget("sales.orders", null)));
        policyStore.writeReportPolicy(REPORT_ID, seed);
        User revoked = User.builder().userId(OWNER).build();
        AccountRows.revokeAt(revoked, LocalDateTime.now(CLOCK));
        when(users.findLive(OWNER)).thenReturn(Optional.of(revoked));
        DbSource target = mock(DbSource.class);
        when(target.getId()).thenReturn(1L);
        when(targetResolver.resolveAll(any())).thenReturn(List.of(target));
        FederationQueryExecutor executor = mock(FederationQueryExecutor.class);

        new ReportAutoRefreshDispatcher(reports, policyStore, new ReportWatermarkProbe(executor),
                reportService, targetResolver, settingService, designatedOperator, ReportAutoRefreshAcrossInstancesTest.freeLeases(), Runnable::run, CLOCK).tick();

        verifyNoInteractions(executor, reportService);
        assertThat(stored().isSuspended())
                .as("회수된 소유자는 다시 돌려도 무효다 — 연속 실패로 세면 다섯 번을 그 신원으로 내보낸다")
                .isTrue();
        assertThat(stored().getSuspendedReason()).isEqualTo(ReportAutoRefreshDispatcher.OWNER_NOT_VALID);
        assertThat(stored().getConsecutiveFailures()).isZero();
    }

    @Test
    void expiredOwnerStopsAtOnceWithoutARefreshAttempt() {
        ReportRefreshPolicy seed = new ReportRefreshPolicy();
        seed.setEnabled(true);
        policyStore.writeReportPolicy(REPORT_ID, seed);
        User expired = User.builder().userId(OWNER).build();
        // 계정 판정은 벽시계로 잰다 — 고정 CLOCK 이 아니라 지금보다 앞선 만료여야 한다.
        AccountRows.expireAt(expired, LocalDateTime.now().minusDays(1));
        when(users.findLive(OWNER)).thenReturn(Optional.of(expired));

        dispatcher().tick();

        verifyNoInteractions(reportService);
        assertThat(stored().isSuspended()).isTrue();
        assertThat(stored().getSuspendedReason()).isEqualTo(ReportAutoRefreshDispatcher.OWNER_NOT_VALID);
    }

    @Test
    void driverMessageOfAFailedRefreshIsNotStoredAsTheReason() {
        ReportRefreshPolicy seed = new ReportRefreshPolicy();
        seed.setEnabled(true);
        policyStore.writeReportPolicy(REPORT_ID, seed);
        DbSource target = mock(DbSource.class);
        when(target.getId()).thenReturn(1L);
        when(targetResolver.resolveAll(any())).thenReturn(List.of(target));
        doAnswer(inv -> {
            throw new IllegalStateException("Query Execution Failed: " + DRIVER_MESSAGE,
                    new SQLNonTransientConnectionException(DRIVER_MESSAGE, "08001"));
        }).when(reportService).refresh(anyLong(), anyString());

        dispatcher().tick();

        assertThat(stored().getLastErrorReason())
                .as("사유는 소유자와 운영자의 설정 화면으로 나간다 — 드라이버 원문은 서버 log 에만 남는다")
                .doesNotContain("db-internal")
                .startsWith(RefreshFailureReason.CONNECTION);
    }

    @Test
    void driverMessageOfAFailedWatermarkQueryIsNotStoredAsTheReason() {
        ReportRefreshPolicy seed = new ReportRefreshPolicy();
        seed.setEnabled(true);
        seed.setProbes(List.of(new WatermarkTarget("sales.orders", null)));
        policyStore.writeReportPolicy(REPORT_ID, seed);
        DbSource target = mock(DbSource.class);
        when(target.getId()).thenReturn(1L);
        when(targetResolver.resolveAll(any())).thenReturn(List.of(target));
        FederationQueryExecutor executor = mock(FederationQueryExecutor.class);
        doAnswer(inv -> {
            throw new IllegalStateException("Query Execution Failed: " + DRIVER_MESSAGE,
                    new SQLNonTransientConnectionException(DRIVER_MESSAGE, "08001"));
        }).when(executor).executeShapedStreaming(anyString(), any(), anyString(), anyString(), anyInt(), any());

        new ReportAutoRefreshDispatcher(reports, policyStore, new ReportWatermarkProbe(executor),
                reportService, targetResolver, settingService, designatedOperator, ReportAutoRefreshAcrossInstancesTest.freeLeases(), Runnable::run, CLOCK).tick();

        assertThat(stored().getLastErrorReason())
                .as("어느 감시 대상이 왜 실패했는지는 남기되 드라이버 원문은 싣지 않는다")
                .doesNotContain("db-internal")
                .contains("sales.orders")
                .contains(RefreshFailureReason.CONNECTION);
    }

    @Test
    void fifthConsecutiveFailureSuspendsWithTheReason() {
        ReportRefreshPolicy seed = new ReportRefreshPolicy();
        seed.setEnabled(true);
        policyStore.writeReportPolicy(REPORT_ID, seed);
        for (int i = 0; i < 5; i++) {
            policyStore.applyRunState(REPORT_ID, new RefreshPolicyStore.RunState(
                    LocalDateTime.now(), null, null, List.of(), "connection refused", null));
        }

        assertThat(stored().getConsecutiveFailures()).isEqualTo(5);
        assertThat(stored().getSuspendedReason())
                .as("영구 실패를 무한 재시도하면 같은 경고가 주기마다 쌓이고 동시성 슬롯도 계속 물린다")
                .contains("connection refused");
    }

    @Test
    void resumingDuringARunIsNotUndoneByThatRunsFailure() {
        ReportRefreshPolicy seed = new ReportRefreshPolicy();
        seed.setEnabled(true);
        seed.setConsecutiveFailures(4);
        policyStore.writeReportPolicy(REPORT_ID, seed);

        ReportRefreshPolicy resumed = new ReportRefreshPolicy();
        resumed.setEnabled(true);
        policyStore.writeUserSettings(REPORT_ID, resumed, true);

        // 그 전에 시작된 회차가 이제야 실패로 끝난다.
        policyStore.applyRunState(REPORT_ID, new RefreshPolicyStore.RunState(
                LocalDateTime.now(), null, null, List.of(), "timeout", null));

        assertThat(stored().getConsecutiveFailures())
                .as("스냅샷의 누계를 그대로 쓰면 '다시 시작' 이 한 회차 만에 무효가 된다")
                .isEqualTo(1);
        assertThat(stored().isSuspended()).isFalse();
    }

    @Test
    void fingerprintMeasuredAgainstAnOldWatchListIsDropped() {
        ReportRefreshPolicy seed = new ReportRefreshPolicy();
        seed.setEnabled(true);
        seed.setProbes(List.of(new WatermarkTarget("sales.orders", "MAX(updated_at)")));
        policyStore.writeReportPolicy(REPORT_ID, seed);

        ReportRefreshPolicy edited = new ReportRefreshPolicy();
        edited.setEnabled(true);
        edited.setProbes(List.of(new WatermarkTarget("sales.regions", null)));
        policyStore.writeUserSettings(REPORT_ID, edited, false);

        policyStore.applyRunState(REPORT_ID, new RefreshPolicyStore.RunState(
                LocalDateTime.now(), null, "12|2026-09-01T00:00",
                List.of("sales.orders"), null, null));

        assertThat(stored().getLastProbeValue())
                .as("옛 목록으로 잰 지문을 새 목록의 비교값으로 쓰면 바뀐 회차를 통째로 놓친다")
                .isNull();
    }

    private void watchedPolicyWithBaseline(String baseline) {
        ReportRefreshPolicy seed = new ReportRefreshPolicy();
        seed.setEnabled(true);
        seed.setProbes(List.of(new WatermarkTarget("sales.orders", "MAX(updated_at)")));
        seed.setLastProbeValue(baseline);
        policyStore.writeReportPolicy(REPORT_ID, seed);
        DbSource target = mock(DbSource.class);
        when(target.getId()).thenReturn(1L);
        when(targetResolver.resolveAll(any())).thenReturn(List.of(target));
    }

    private static ReportWatermarkProbe probeReading(String fingerprint, long elapsedMs) {
        ReportWatermarkProbe probe = mock(ReportWatermarkProbe.class);
        when(probe.measure(any(), any(), anyString(), anyString())).thenReturn(new ReportWatermarkProbe.Result(
                fingerprint, List.of(new ReportWatermarkProbe.Measurement("sales.orders", fingerprint, elapsedMs))));
        return probe;
    }

    @Test
    void aWatermarkChangeIsNotConsumedByARefreshThatFailed() {
        watchedPolicyWithBaseline("fp-old");
        ReportWatermarkProbe probe = probeReading("fp-new", 10);
        AtomicInteger attempts = new AtomicInteger();
        doAnswer(inv -> {
            if (attempts.incrementAndGet() == 1) throw new IllegalStateException("lock wait timeout");
            return null;
        }).when(reportService).refresh(anyLong(), anyString());

        new ReportAutoRefreshDispatcher(reports, policyStore, probe, reportService, targetResolver,
                settingService, designatedOperator, ReportAutoRefreshAcrossInstancesTest.freeLeases(), Runnable::run, CLOCK).tick();

        assertThat(stored().getLastProbeValue())
                .as("실패한 회차가 새 지문을 기준으로 남기면 다음 회차는 '변경 없음' 으로 건너뛰어 스냅샷이 "
                        + "다음 데이터 변경 때까지 낡은 채로 남는다")
                .isEqualTo("fp-old");

        Clock later = Clock.offset(CLOCK, Duration.ofHours(1));
        new ReportAutoRefreshDispatcher(reports, policyStore, probe, reportService, targetResolver,
                settingService, designatedOperator, ReportAutoRefreshAcrossInstancesTest.freeLeases(), Runnable::run, later).tick();

        assertThat(attempts).as("같은 변경을 다음 회차가 다시 갱신한다").hasValue(2);
        assertThat(stored().getLastProbeValue()).isEqualTo("fp-new");
        assertThat(stored().getConsecutiveFailures()).isZero();
    }

    @Test
    void aRefreshWhoseDatasetFailedWithoutThrowingCountsAsAFailure() {
        watchedPolicyWithBaseline("fp-old");
        ReportRefreshResponse.DatasetMeta failed = ReportRefreshResponse.DatasetMeta.builder().idx(0).failed(true).build();
        when(reportService.refresh(anyLong(), anyString()))
                .thenReturn(ReportRefreshResponse.builder().datasets(List.of(failed)).build());

        new ReportAutoRefreshDispatcher(reports, policyStore, probeReading("fp-new", 10), reportService,
                targetResolver, settingService, designatedOperator, ReportAutoRefreshAcrossInstancesTest.freeLeases(), Runnable::run, CLOCK).tick();

        ReportRefreshPolicy after = stored();
        assertThat(after.getConsecutiveFailures()).as("고객 DB 장애는 실패로 센다").isEqualTo(1);
        assertThat(after.getLastErrorReason()).isEqualTo(RefreshFailureReason.DATASET_FAILED);
        assertThat(after.getLastRefreshedAt()).as("갱신되지 않았으니 갱신 시각을 옮기지 않는다").isNull();
        assertThat(after.getLastProbeValue()).as("바뀐 데이터가 아직 스냅샷에 없으니 기준 지문을 옮기지 않는다").isEqualTo("fp-old");
    }

    @Test
    void aWatermarkChangeIsNotConsumedByAProbeThatRanOverBudget() {
        watchedPolicyWithBaseline("fp-old");
        doAnswer(inv -> {
            throw new AssertionError("상한을 넘긴 회차는 갱신하지 않고 멈춘다");
        }).when(reportService).refresh(anyLong(), anyString());

        new ReportAutoRefreshDispatcher(reports, policyStore, probeReading("fp-new", 5000), reportService,
                targetResolver, settingService, designatedOperator, ReportAutoRefreshAcrossInstancesTest.freeLeases(), Runnable::run, CLOCK).tick();

        assertThat(stored().isSuspended()).isTrue();
        assertThat(stored().getLastProbeValue())
                .as("인덱스를 고치고 다시 시작한 첫 회차가 그 사이의 변경을 '변경 없음' 으로 놓치면 안 된다")
                .isEqualTo("fp-old");
    }

    @Test
    void aFailedReadDoesNotWipeTheSettingsItWasAboutToWriteOver() {
        ReportRefreshPolicy seed = new ReportRefreshPolicy();
        seed.setEnabled(true);
        seed.setIntervalSec(3600);
        seed.setCron("0 0 6 * * *");
        seed.setProbes(List.of(new WatermarkTarget("sales.orders", "MAX(updated_at)")));
        policyStore.writeReportPolicy(REPORT_ID, seed);

        rows.readsFail = true;
        assertThatThrownBy(() -> policyStore.applyRunState(REPORT_ID, new RefreshPolicyStore.RunState(
                LocalDateTime.now(), LocalDateTime.now(), null, List.of("sales.orders"), null, null)))
                .as("빈 정책 위에 실행 상태를 얹어 쓰면 자동 갱신이 꺼지고 주기·감시 목록이 사라진다")
                .isInstanceOf(IllegalStateException.class);
        ReportRefreshPolicy edited = new ReportRefreshPolicy();
        edited.setEnabled(true);
        edited.setIntervalSec(7200);
        assertThatThrownBy(() -> policyStore.writeUserSettings(REPORT_ID, edited, true))
                .as("못 읽은 채 저장하면 지문·실패 횟수 같은 실행 상태가 처음부터 다시가 된다")
                .isInstanceOf(IllegalStateException.class);
        assertThat(policyStore.readReportPolicy(REPORT_ID).isEnabled())
                .as("보여 주는 읽기는 실패해도 화면을 막지 않고 off 로 접는다")
                .isFalse();
        rows.readsFail = false;

        assertThat(stored().isEnabled()).isTrue();
        assertThat(stored().getIntervalSec()).isEqualTo(3600);
        assertThat(stored().getCron()).isEqualTo("0 0 6 * * *");
        assertThat(stored().probeTables()).containsExactly("sales.orders");
    }
}
