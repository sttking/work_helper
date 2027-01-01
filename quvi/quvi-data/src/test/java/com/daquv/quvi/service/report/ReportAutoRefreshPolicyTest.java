package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.report.ReportRefreshPolicy;
import com.daquv.quvi.dto.report.WatermarkTarget;
import com.daquv.quvi.util.ProductZone;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 자동 갱신이 소스에 거는 부하의 상한은 보고서 소유자가 정하지 않는다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>보고서가 고른 확인 주기는 배포 하한 아래로 못 내려간다. <b>cron 도 그 하한을 우회하지 못한다.</b></li>
 *   <li>허용 창 밖에서는 확인이 일어나지 않으며, 창을 못 읽으면 막지 않고 24시간으로 흘린다.</li>
 *   <li>워터마크 조각은 문장 하나 안에 머물러야 하고, 아니면 실행 전에 거부된다.</li>
 *   <li>감시 대상은 여럿일 수 있고, 테이블 하나로 성립한다 — 식은 없으면 행 수만 본다.</li>
 * </ul>
 */
class ReportAutoRefreshPolicyTest {

    /** 상한은 배포 설정이라 컨텍스트 없이 주입한다 — 이 테스트가 보는 것은 그 값을 쓰는 규칙이다. */
    private static RefreshPolicyStore storeWith(int floorSec, String window) {
        return new RefreshPolicyStore(null, floorSec, 1, 3000, window);
    }

    @Test
    void reportIntervalIsClampedUpToTheFloor() {
        ReportRefreshPolicy report = new ReportRefreshPolicy();
        report.setIntervalSec(5);

        assertThat(storeWith(300, null).effectiveIntervalSec(report))
                .as("소유자가 5초를 골라도 하한이 300초면 300초로 확인한다 — "
                        + "자동 갱신의 부하 상한은 소유자가 정하지 않는다")
                .isEqualTo(300);
    }

    @Test
    void reportIntervalAboveTheFloorIsKept() {
        ReportRefreshPolicy report = new ReportRefreshPolicy();
        report.setIntervalSec(1800);

        assertThat(storeWith(300, null).effectiveIntervalSec(report)).isEqualTo(1800);
    }

    @Test
    void unsetReportIntervalFallsBackToTheFloor() {
        assertThat(storeWith(600, null).effectiveIntervalSec(new ReportRefreshPolicy())).isEqualTo(600);
    }

    @Test
    void cronCannotOutrunTheFloor() {
        ReportRefreshPolicy policy = new ReportRefreshPolicy();
        policy.setCron("0 * * * * *");                       // 매분
        LocalDateTime last = LocalDateTime.of(2026, 3, 2, 9, 0, 0);
        policy.setLastCheckedAt(last);

        assertThat(ReportRefreshSchedule.isDue(policy, 300, 300, last.plusSeconds(120), ProductZone.ZONE))
                .as("cron 이 매분이어도 하한 5분 안에서는 안 돈다 — 하한을 주기 쪽에만 걸면 "
                        + "cron 이 그 상한을 우회하는 구멍이 된다")
                .isFalse();
        assertThat(ReportRefreshSchedule.isDue(policy, 300, 300, last.plusSeconds(301), ProductZone.ZONE)).isTrue();
    }

    @Test
    void dailyCronDoesNotFireBeforeItsWallClockTime() {
        ReportRefreshPolicy policy = new ReportRefreshPolicy();
        policy.setCron("0 10 6 * * *");                      // 매일 06:10
        policy.setLastCheckedAt(LocalDateTime.of(2026, 3, 2, 6, 10, 0));

        assertThat(ReportRefreshSchedule.isDue(policy, 60, 60, LocalDateTime.of(2026, 3, 2, 23, 0), ProductZone.ZONE))
                .as("같은 날 늦은 시각은 다음 발화(다음날 06:10) 전이다")
                .isFalse();
        assertThat(ReportRefreshSchedule.isDue(policy, 60, 60, LocalDateTime.of(2026, 3, 3, 6, 10), ProductZone.ZONE))
                .isTrue();
    }

    @Test
    void freshlyEnabledPolicyChecksImmediately() {
        ReportRefreshPolicy policy = new ReportRefreshPolicy();
        policy.setCron("0 0 3 1 * *");                       // 매월 1일 03:00

        assertThat(ReportRefreshSchedule.isDue(policy, 300, 300, LocalDateTime.of(2026, 3, 2, 9, 0), ProductZone.ZONE))
                .as("막 켠 정책이 다음 벽시계 시점까지 최대 한 달을 기다리면 "
                        + "사용자에게는 '켰는데 아무 일도 안 일어난다'로 보인다")
                .isTrue();
    }

    @Test
    void invalidCronStopsRatherThanFallingBackToInterval() {
        ReportRefreshPolicy policy = new ReportRefreshPolicy();
        policy.setCron("매일 여섯시");
        policy.setLastCheckedAt(LocalDateTime.of(2026, 3, 2, 9, 0));

        assertThat(ReportRefreshSchedule.isDue(policy, 60, 60, LocalDateTime.of(2026, 3, 2, 12, 0), ProductZone.ZONE))
                .as("깨진 cron 을 주기로 대체해 돌리면 사용자가 의도하지 않은 빈도로 돈다")
                .isFalse();
    }

    @Test
    void windowCrossingMidnightIncludesBothSidesOfTheBoundary() {
        RefreshPolicyStore store = storeWith(60, "22:00-06:00");

        assertThat(store.withinWindow(LocalTime.of(23, 30))).isTrue();
        assertThat(store.withinWindow(LocalTime.of(3, 0))).isTrue();
        assertThat(store.withinWindow(LocalTime.of(12, 0))).isFalse();
    }

    @Test
    void sameDayWindowExcludesTheEndInstant() {
        RefreshPolicyStore store = storeWith(60, "09:00-18:00");

        assertThat(store.withinWindow(LocalTime.of(9, 0))).isTrue();
        assertThat(store.withinWindow(LocalTime.of(18, 0))).isFalse();
    }

    @Test
    void unparseableWindowDoesNotSilentlyStopEverything() {
        assertThat(storeWith(60, "밤에만").withinWindow(LocalTime.of(12, 0)))
                .as("창 오타 하나가 자동 갱신을 통째로 멈추면 그 정지는 화면 어디에도 안 보인다")
                .isTrue();
    }

    @Test
    void probeIsRejectedWhenItLeavesTheSingleStatement() {
        ReportWatermarkProbe probe = new ReportWatermarkProbe(null);
        ReportRefreshPolicy policy = new ReportRefreshPolicy();
        policy.setProbes(List.of(new WatermarkTarget("sales; DROP TABLE sales", "MAX(updated_at)")));

        assertThatThrownBy(() -> probe.measure(policy, null, "wf", "u"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("statement separator");
    }

    @Test
    void watchTableAloneIsEnoughToWatch() {
        ReportRefreshPolicy onlyTable = new ReportRefreshPolicy();
        onlyTable.setProbes(List.of(new WatermarkTarget("sales", null)));

        assertThat(onlyTable.hasProbe())
                .as("감시 대상은 테이블이고 식은 정밀도 옵션이다 — 시각 컬럼이 없는 테이블도 "
                        + "행 수만으로 감시할 수 있어야 한다")
                .isTrue();

        assertThat(new ReportRefreshPolicy().hasProbe())
                .as("대상이 하나도 없으면 감시가 아니라 매번 갱신이다")
                .isFalse();
    }

    @Test
    void everySelectedTableIsWatchedNotJustTheFirst() {
        ReportRefreshPolicy policy = new ReportRefreshPolicy();
        policy.setProbes(List.of(
                new WatermarkTarget("orders", "MAX(updated_at)"),
                new WatermarkTarget(null, "MAX(x)"),            // 못 쓰는 항목은 조용히 빠진다
                new WatermarkTarget("shipments", null)));

        assertThat(policy.usableProbes())
                .as("보고서가 읽는 테이블이 셋인데 하나만 감시하면 나머지만 바뀐 회차를 놓치고, "
                        + "그 누락은 '가끔 안 갱신된다' 로만 보인다")
                .hasSize(2)
                .extracting(WatermarkTarget::getTable)
                .containsExactly("orders", "shipments");
    }
}
