package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.report.ReportAutoRefreshRequest;
import com.daquv.quvi.dto.report.ReportAutoRefreshView;
import com.daquv.quvi.dto.report.ReportRefreshPolicy;
import com.daquv.quvi.dto.report.WatermarkTarget;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.SettingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 보고서 화면의 자동 갱신 창구가 콘솔 슬래시와 같은 규칙을 쓰고, 그 창구로
 * 임의의 배경 쿼리가 들어가지 않는다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>화면은 cron 을 쓰지 않고 프리셋을 고른다 — 저장은 cron 으로 되고, 다시 열면 같은 프리셋으로 보인다.</li>
 *   <li>감시 대상은 그 보고서가 읽는 표에서만 온다. 워터마크 식과 그 표를 읽는 dataset 의 좌표는 요청이 아니라 후보에서 붙는다.</li>
 *   <li>소유자가 고른 확인 주기는 그대로 저장되고, 배포 하한은 적용값에만 걸린다.</li>
 *   <li>초 단위로 담을 수 없을 만큼 긴 주기는 넘쳐 음수로 저장되지 않고 거절된다.</li>
 *   <li>저장은 실행 상태(마지막 확인·지문)를 이어받고, 감시 목록이 바뀐 회차에만 지문을 버린다.</li>
 *   <li>저장된 정책을 읽지 못하면 설정 창은 빈 정책을 보여 주지 않고 열리지 않는다 — 빈 정책 위의 저장이 cron·감시 목록을 덮어쓴다.</li>
 *   <li>운영자는 남의 보고서 설정을 열고 고친다 — 목록에 뜬 것이 곧 열리는 것이다.</li>
 *   <li>허용 창 밖이면 화면이 "대기 중" 을 말하고, 창 안 여부와 그 사유는 같은 한 시각으로 판정된다.</li>
 * </ul>
 *
 * Rule: CR-C27
 */
class ReportAutoRefreshSettingsTest {

    private static final Long REPORT_ID = 7L;
    private static final Long UNIVERSE_ID = 1L;
    private static final String OWNER = "owner@daquv.com";
    private static final String STRANGER = "someone-else@daquv.com";
    private static final String OPERATOR = "admin@daquv.com";

    private InMemoryAutoRefreshRows rows;
    private RefreshPolicyStore policyStore;
    private ReportWatermarkSuggester suggester;
    private ReportAccessPolicy accessPolicy;
    private ReportAutoRefreshSettingsService service;

    @BeforeEach
    void setUp() {
        rows = new InMemoryAutoRefreshRows();

        Report report = Report.builder()
                .userId(OWNER).universeId(UNIVERSE_ID).title("월간 매출").build();
        ReflectionTestUtils.setField(report, "reportId", REPORT_ID);
        ReportRepository reports = mock(ReportRepository.class);
        when(reports.findByReportIdAndUserIdAndUniverseId(REPORT_ID, OWNER, UNIVERSE_ID))
                .thenReturn(Optional.of(report));
        // 운영자 축은 소유자를 묻지 않는다 — 목록(findByUniverseId)과 같은 폭이다.
        when(reports.findByReportIdAndUniverseId(REPORT_ID, UNIVERSE_ID))
                .thenReturn(Optional.of(report));

        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(anyString())).thenReturn(UNIVERSE_ID);

        suggester = mock(ReportWatermarkSuggester.class);
        when(suggester.candidates(any())).thenReturn(List.of(
                new ReportWatermarkSuggester.Candidate(
                        "sales.orders", "MAX(updated_at)", "주문", "MAX(updated_at)", 11L),
                new ReportWatermarkSuggester.Candidate(
                        "sales.regions", null, "지역", "row count only", 22L)));

        accessPolicy = new ReportAccessPolicy(reports, settings, mock(ReportShareTargets.class));
        useWindow("");
    }

    private void useWindow(String allowedWindow) {
        policyStore = new RefreshPolicyStore(rows, 300, 1, 3000, allowedWindow);
        service = new ReportAutoRefreshSettingsService(accessPolicy, policyStore, suggester,
                mock(UserRepository.class));
    }

    private ReportAutoRefreshSettingsService at(LocalTime time) {
        ZoneId zone = ZoneId.of("UTC");
        Clock fixed = Clock.fixed(LocalDate.of(2026, 1, 5).atTime(time).atZone(zone).toInstant(), zone);
        return new ReportAutoRefreshSettingsService(accessPolicy, policyStore, suggester,
                mock(UserRepository.class), fixed);
    }

    private static ReportAutoRefreshRequest on(String kind) {
        ReportAutoRefreshRequest req = new ReportAutoRefreshRequest();
        req.setEnabled(true);
        req.setScheduleKind(kind);
        return req;
    }

    private ReportRefreshPolicy stored() {
        return policyStore.readReportPolicy(REPORT_ID);
    }

    @Test
    void weeklyPresetSurvivesTheRoundTripThroughCron() {
        ReportAutoRefreshRequest req = on("WEEKLY");
        req.setDayOfWeek("MONDAY");
        req.setTime("06:10");

        ReportAutoRefreshView saved = service.save(REPORT_ID, OWNER, false, req);

        assertThat(stored().getCron())
                .as("화면은 cron 을 타이핑하지 않는다 — 조립은 서버가 한다")
                .isEqualTo("0 10 6 * * MON");
        assertThat(saved.scheduleKind())
                .as("다시 열었을 때 원시 cron 이 아니라 고른 프리셋으로 보여야 한다")
                .isEqualTo("WEEKLY");
        assertThat(saved.dayOfWeek()).isEqualTo("MONDAY");
        assertThat(saved.time()).isEqualTo("06:10");
    }

    @Test
    void handWrittenCronThatIsNotAPresetStaysRaw() {
        ReportAutoRefreshRequest req = on("CRON");
        req.setCron("0 0 3 L * *");

        ReportAutoRefreshView saved = service.save(REPORT_ID, OWNER, false, req);

        assertThat(saved.scheduleKind()).isEqualTo("CRON");
        assertThat(saved.cron()).isEqualTo("0 0 3 L * *");
    }

    @Test
    void invalidCronIsRejectedInsteadOfStoredSilently() {
        ReportAutoRefreshRequest req = on("CRON");
        req.setCron("every 5 minutes");

        assertThatThrownBy(() -> service.save(REPORT_ID, OWNER, false, req))
                .as("저장하면 dispatcher 가 영영 안 돈다 — 조용한 미갱신보다 거절이 낫다")
                .isInstanceOf(BusinessException.class);
        assertThat(rows.isEmpty()).isTrue();
    }

    @Test
    void chosenIntervalIsStoredAsChosenAndClampedOnlyWhenApplied() {
        ReportAutoRefreshRequest req = on("INTERVAL");
        req.setIntervalMinutes(1);

        ReportAutoRefreshView saved = service.save(REPORT_ID, OWNER, false, req);

        assertThat(stored().getIntervalSec())
                .as("하한이 내려갔을 때 소유자가 고른 값이 남아 있어야 한다 — 올려서 저장하지 않는다")
                .isEqualTo(60);
        assertThat(saved.effectiveIntervalSec())
                .as("실제로 도는 주기는 배포 하한이 정한다")
                .isEqualTo(300);
    }

    @Test
    void intervalTooLongToStoreInSecondsIsRejectedNotWrappedNegative() {
        ReportAutoRefreshRequest yearly = on("INTERVAL");
        yearly.setIntervalMinutes(525_600);
        service.save(REPORT_ID, OWNER, false, yearly);
        assertThat(stored().getIntervalSec()).isEqualTo(525_600 * 60);

        ReportAutoRefreshRequest req = on("INTERVAL");
        req.setIntervalMinutes(Integer.MAX_VALUE / 60 + 1);

        assertThatThrownBy(() -> service.save(REPORT_ID, OWNER, false, req))
                .as("넘쳐 음수로 저장되면 읽는 쪽 clamp 가 배포 하한으로 올려 가장 잦은 갱신이 된다")
                .isInstanceOf(BusinessException.class);
        assertThat(stored().getIntervalSec())
                .as("거절된 저장은 앞서 저장된 주기를 건드리지 않는다")
                .isEqualTo(525_600 * 60);
    }

    @Test
    void watchExpressionAndSourceComeFromTheCandidateNotTheRequest() {
        ReportAutoRefreshRequest req = on("INTERVAL");
        req.setWatchTables(List.of("sales.orders", "sales.regions"));

        service.save(REPORT_ID, OWNER, false, req);

        assertThat(stored().usableProbes())
                .as("식을 요청에서 받으면 이 창구가 배경 스레드에서 도는 임의 SQL 의 통로가 된다")
                .extracting("table", "expression", "sourceId")
                .containsExactly(
                        tuple("sales.orders", "MAX(updated_at)", 11L),
                        tuple("sales.regions", null, 22L));
    }

    @Test
    void tableTheReportDoesNotReadIsRejected() {
        ReportAutoRefreshRequest req = on("INTERVAL");
        req.setWatchTables(List.of("hr.salaries"));

        assertThatThrownBy(() -> service.save(REPORT_ID, OWNER, false, req))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void savingKeepsRuntimeStateAndDropsTheFingerprintOnlyWhenTheWatchListChanges() {
        ReportRefreshPolicy seed = new ReportRefreshPolicy();
        seed.setEnabled(true);
        seed.setProbes(List.of(new WatermarkTarget("sales.orders", "MAX(updated_at)")));
        seed.setLastProbeValue("12|2026-09-01T00:00");
        seed.setLastCheckedAt(LocalDateTime.of(2026, 9, 2, 10, 0));
        policyStore.writeReportPolicy(REPORT_ID, seed);

        ReportAutoRefreshRequest same = on("INTERVAL");
        same.setWatchTables(List.of("sales.orders"));
        service.save(REPORT_ID, OWNER, false, same);

        assertThat(stored().getLastCheckedAt())
                .as("화면은 실행 상태를 보내지 않는다 — 저장 한 번이 '처음부터 다시'가 되면 안 된다")
                .isEqualTo(LocalDateTime.of(2026, 9, 2, 10, 0));
        assertThat(stored().getLastProbeValue())
                .as("목록이 그대로면 지문도 그대로다 — 지우면 저장할 때마다 한 번씩 헛돈다")
                .isEqualTo("12|2026-09-01T00:00");

        ReportAutoRefreshRequest changed = on("INTERVAL");
        changed.setWatchTables(List.of("sales.orders", "sales.regions"));
        service.save(REPORT_ID, OWNER, false, changed);

        assertThat(stored().getLastProbeValue())
                .as("지문은 대상 전부를 이어 붙인 값이라 목록이 바뀌면 비교 대상이 아니다")
                .isNull();
    }

    @Test
    void resumeClearsBothTheSuspensionAndTheFailureCounter() {
        ReportRefreshPolicy seed = new ReportRefreshPolicy();
        seed.setEnabled(true);
        seed.setSuspendedReason("연속 실패 5회");
        seed.setConsecutiveFailures(5);
        policyStore.writeReportPolicy(REPORT_ID, seed);

        ReportAutoRefreshRequest req = on("INTERVAL");
        req.setResume(true);
        service.save(REPORT_ID, OWNER, false, req);

        assertThat(stored().isSuspended()).isFalse();
        assertThat(stored().getConsecutiveFailures())
                .as("카운터를 안 풀면 다음 실패 한 번에 다시 멈춘다")
                .isZero();
    }

    @Test
    void otherPeopleReportsAreNotReachableThroughThisWindow() {
        assertThatThrownBy(() -> service.view(REPORT_ID, STRANGER, false))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void operatorOpensAndChangesSomeoneElsesReport() {
        ReportAutoRefreshRequest req = on("DAILY");
        req.setTime("07:00");

        assertThat(service.view(REPORT_ID, OPERATOR, true).title())
                .as("목록에 뜬 보고서는 남의 것이어도 열린다 — 아니면 목록이 누를 수 없는 줄이 된다")
                .isEqualTo("월간 매출");

        service.save(REPORT_ID, OPERATOR, true, req);

        assertThat(stored().getCron())
                .as("배경 SQL 이 소스에 얹히므로 폭주를 소유자만 멈출 수 있어서는 안 된다")
                .isEqualTo("0 0 7 * * *");
    }

    @Test
    void outsideTheWindowTheViewSaysWaitingAndTheFlagAgrees() {
        useWindow("22:00-06:00");
        service.save(REPORT_ID, OWNER, false, on("INTERVAL"));

        ReportAutoRefreshView outside = at(LocalTime.of(12, 0)).view(REPORT_ID, OWNER, false);
        assertThat(outside.withinWindow()).isFalse();
        assertThat(outside.blockedReason())
                .as("켜져 있는데 안 도는 이유가 화면에 있어야 한다")
                .isEqualTo("허용 시간대(22:00-06:00) 밖이라 지금은 대기 중입니다.");

        ReportAutoRefreshView inside = at(LocalTime.of(23, 0)).view(REPORT_ID, OWNER, false);
        assertThat(inside.withinWindow()).isTrue();
        assertThat(inside.blockedReason())
                .as("창 안이라는 플래그 옆에 창 밖이라는 사유가 함께 뜨면 안 된다")
                .isNull();
    }

    @Test
    void viewRefusesToOpenOnABlankPolicyWhenTheStoredOneCannotBeRead() {
        ReportAutoRefreshRequest req = on("CRON");
        req.setCron("0 0 7 * * *");
        service.save(REPORT_ID, OWNER, false, req);

        rows.readsFail = true;

        assertThatThrownBy(() -> service.view(REPORT_ID, OWNER, false))
                .as("읽기 실패를 꺼짐·기본 주기·빈 감시 목록으로 접어 보이면, 그 위의 저장이 저장된 cron 을 덮어쓴다")
                .isInstanceOf(IllegalStateException.class);

        rows.readsFail = false;
        assertThat(stored().getCron()).isEqualTo("0 0 7 * * *");
    }
}
