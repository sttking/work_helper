package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.report.ReportAutoRefreshEntry;
import com.daquv.quvi.dto.report.ReportAutoRefreshView;
import com.daquv.quvi.dto.report.ReportRefreshPolicy;
import com.daquv.quvi.dto.report.WatermarkTarget;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.SettingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 운영자는 범위 안 전 소유자의 켜진 자동 갱신을 한 목록에서 훑고 멈출 수 있고, 그 목록은
 * 보고서의 자동 갱신 창과 같은 정책·같은 상한·같은 화면 모양을 쓴다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>목록에는 켜진 것만 소유자를 가리지 않고 오며, 자동 정지된 것도 그 사유와 함께 온다.</li>
 *   <li>목록의 한 줄은 그 보고서의 창이 그리는 것과 같은 주기·적용 주기를 말한다.</li>
 *   <li>멈추기는 끄기만 한다 — 고른 주기·감시 목록·실행 상태는 남고, 목록에서는 빠진다.</li>
 *   <li>운영자가 아니면 남의 보고서를 멈출 수 없다.</li>
 * </ul>
 *
 * Rule: TUI-I6-S
 */
class ReportAutoRefreshOperatorListTest {

    private static final Long UNIVERSE_ID = 1L;
    private static final String OPERATOR = "admin@daquv.com";
    private static final String ALICE = "alice@daquv.com";
    private static final String BOB = "bob@daquv.com";

    private static final Long ALICE_DAILY = 11L;
    private static final Long BOB_SUSPENDED = 12L;
    private static final Long BOB_OFF = 13L;

    private RefreshPolicyStore policyStore;
    private ReportAutoRefreshSettingsService service;

    @BeforeEach
    void setUp() {
        policyStore = new RefreshPolicyStore(new InMemoryAutoRefreshRows(), 300, 1, 3000, "");

        ReportRepository reports = mock(ReportRepository.class);
        Report aliceDaily = report(ALICE_DAILY, ALICE, "월간 매출", reports);
        Report bobSuspended = report(BOB_SUSPENDED, BOB, "재고 현황", reports);
        Report bobOff = report(BOB_OFF, BOB, "꺼 둔 보고서", reports);
        when(reports.findByUniverseId(UNIVERSE_ID)).thenReturn(List.of(bobOff, aliceDaily, bobSuspended));

        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(anyString())).thenReturn(UNIVERSE_ID);

        UserRepository users = mock(UserRepository.class);
        when(users.findAllLiveById(any())).thenReturn(List.of(new User(ALICE, "pw", "앨리스", false)));

        ReportWatermarkSuggester suggester = mock(ReportWatermarkSuggester.class);
        when(suggester.candidates(any())).thenReturn(List.of());

        service = new ReportAutoRefreshSettingsService(
                new ReportAccessPolicy(reports, settings, mock(ReportShareTargets.class)), policyStore, suggester,
                users);

        ReportRefreshPolicy daily = new ReportRefreshPolicy();
        daily.setEnabled(true);
        daily.setCron("0 0 7 * * *");
        daily.setProbes(List.of(new WatermarkTarget("sales.orders", "MAX(updated_at)")));
        daily.setLastProbeValue("12|2026-09-01T00:00");
        daily.setLastCheckedAt(LocalDateTime.of(2026, 9, 2, 7, 0));
        policyStore.writeReportPolicy(ALICE_DAILY, daily);

        ReportRefreshPolicy suspended = new ReportRefreshPolicy();
        suspended.setEnabled(true);
        suspended.setIntervalSec(60);
        suspended.setSuspendedReason("failed 5 times in a row");
        policyStore.writeReportPolicy(BOB_SUSPENDED, suspended);

        ReportRefreshPolicy off = new ReportRefreshPolicy();
        off.setEnabled(false);
        off.setIntervalSec(600);
        policyStore.writeReportPolicy(BOB_OFF, off);
    }

    private static Report report(Long id, String owner, String title, ReportRepository reports) {
        Report report = Report.builder().userId(owner).universeId(UNIVERSE_ID).title(title).build();
        ReflectionTestUtils.setField(report, "reportId", id);
        when(reports.findByReportIdAndUniverseId(id, UNIVERSE_ID)).thenReturn(Optional.of(report));
        when(reports.findByReportIdAndUserIdAndUniverseId(id, owner, UNIVERSE_ID)).thenReturn(Optional.of(report));
        return report;
    }

    private ReportAutoRefreshEntry entry(List<ReportAutoRefreshEntry> list, Long reportId) {
        return list.stream().filter(e -> e.settings().reportId().equals(reportId)).findFirst().orElseThrow();
    }

    @Test
    void listCarriesEveryOwnersEnabledReportsAndOnlyThose() {
        List<ReportAutoRefreshEntry> list = service.listEnabled(OPERATOR);

        assertThat(list).extracting(e -> e.settings().reportId())
                .as("운영자가 훑는 목록 — 남의 것도 오고, 꺼 둔 것은 멈출 것이 없어 안 온다")
                .containsExactlyInAnyOrder(ALICE_DAILY, BOB_SUSPENDED);
        assertThat(entry(list, ALICE_DAILY).ownerName()).isEqualTo("앨리스");
        assertThat(entry(list, BOB_SUSPENDED).ownerName())
                .as("이름이 없는 계정은 아이디로 선다")
                .isEqualTo(BOB);
        assertThat(entry(list, BOB_SUSPENDED).settings().blockedReason())
                .as("자동 정지는 켜진 채 안 도는 상태라, 목록이 그 사유를 말해야 운영자가 왜 조용한지 안다")
                .contains("failed 5 times in a row");
    }

    @Test
    void listRowSaysWhatTheReportsOwnWindowSays() {
        ReportAutoRefreshView row = entry(service.listEnabled(OPERATOR), BOB_SUSPENDED).settings();
        ReportAutoRefreshView window = service.view(BOB_SUSPENDED, OPERATOR, true);

        assertThat(row.scheduleKind()).isEqualTo(window.scheduleKind());
        assertThat(row.intervalMinutes()).isEqualTo(window.intervalMinutes());
        assertThat(row.effectiveIntervalSec())
                .as("두 자리가 같은 상한을 지나야 '목록은 1분, 창은 5분' 이 갈리지 않는다")
                .isEqualTo(window.effectiveIntervalSec())
                .isEqualTo(300);
        assertThat(entry(service.listEnabled(OPERATOR), ALICE_DAILY).settings().scheduleKind())
                .as("cron 은 창과 같은 해석으로 프리셋이 된다")
                .isEqualTo("DAILY");
    }

    @Test
    void stopTurnsItOffAndKeepsWhatTheOwnerChose() {
        ReportAutoRefreshView stopped = service.stop(ALICE_DAILY, OPERATOR, true);

        assertThat(stopped.enabled()).isFalse();
        ReportRefreshPolicy stored = policyStore.readReportPolicy(ALICE_DAILY);
        assertThat(stored.isEnabled()).isFalse();
        assertThat(stored.getCron())
                .as("소유자가 다시 켜면 고른 그대로 돌아야 한다 — 멈추기가 설정을 지우면 안 된다")
                .isEqualTo("0 0 7 * * *");
        assertThat(stored.probeTables()).containsExactly("sales.orders");
        assertThat(stored.getLastProbeValue())
                .as("감시 목록이 그대로면 지문도 그대로다")
                .isEqualTo("12|2026-09-01T00:00");
        assertThat(stored.getLastCheckedAt()).isEqualTo(LocalDateTime.of(2026, 9, 2, 7, 0));

        assertThat(service.listEnabled(OPERATOR)).extracting(e -> e.settings().reportId())
                .containsExactly(BOB_SUSPENDED);
    }

    @Test
    void someoneWhoIsNotAnOperatorCannotStopAnotherOwnersReport() {
        assertThatThrownBy(() -> service.stop(ALICE_DAILY, BOB, false))
                .isInstanceOf(BusinessException.class);
        assertThat(policyStore.readReportPolicy(ALICE_DAILY).isEnabled()).isTrue();
    }
}
