package com.daquv.quviagent.trigger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — a moved report's auto refresh becomes one SCHEDULE trigger of the app's owner, in the app's Universe, running
 * the App Refresh skill over the Data Endpoints the app reads. A report cron that fires at least 15 minutes apart is kept as
 * it is; a denser one fires every 15 minutes in the same hours and days; an interval is rounded up to the nearest schedule a
 * cron can name — 15, 20 or 30 minutes, hours that divide a day, then a day, a week, a month. A changed schedule is said in
 * one sentence. Each fire asks for the background refresh, and a report that refreshed only when watched tables changed
 * carries those tables on the trigger's message; a trigger that cannot be made is said in the line, and an app that already
 * has its trigger gets no second one. The trigger is an ordinary trigger its owner lists. A fire while a refresh of the same
 * app is still running opens no turn and is recorded as skipped, not failed.
 *
 * Rule: QAP-C10, QAP-C16
 */
@SpringBootTest
class AppRefreshTriggersTest extends TriggerRig {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 18, 3, 0);

    private TriggerService service;
    private AppRefreshTriggers refreshes;

    @BeforeEach
    void fresh() {
        clean();
        service = service(Clock.systemUTC());
        refreshes = new AppRefreshTriggers(service, Clock.systemUTC());
    }

    private static AppRefreshTriggers.Plan every(int seconds) {
        return AppRefreshTriggers.plan(new AppRefreshTriggers.Schedule(null, seconds, List.of()), NOW);
    }

    private static AppRefreshTriggers.Plan cron(String cron) {
        return AppRefreshTriggers.plan(new AppRefreshTriggers.Schedule(cron, null, List.of()), NOW);
    }

    @Test
    void anIntervalIsRoundedUpToTheNearestScheduleACronCanName() {
        Map<Integer, String> expected = Map.ofEntries(
                Map.entry(60, "0 */15 * * * *"),
                Map.entry(900, "0 */15 * * * *"),
                Map.entry(1000, "0 */20 * * * *"),
                Map.entry(1500, "0 */30 * * * *"),
                Map.entry(2700, "0 0 * * * *"),
                Map.entry(3600, "0 0 * * * *"),
                Map.entry(5400, "0 0 */2 * * *"),
                Map.entry(5 * 3600, "0 0 */6 * * *"),
                Map.entry(12 * 3600, "0 0 */12 * * *"),
                Map.entry(13 * 3600, "0 0 6 * * *"),
                Map.entry(86_400, "0 0 6 * * *"),
                Map.entry(2 * 86_400, "0 0 6 * * MON"),
                Map.entry(30 * 86_400, "0 0 6 1 * *"));
        expected.forEach((seconds, cron) -> {
            assertThat(every(seconds).cron()).as("%d seconds", seconds).isEqualTo(cron);
            assertThat(TriggerSchedules.tooDense(cron, NOW)).as(cron).isNull();
        });
    }

    @Test
    void aScheduleIsSaidChangedOnlyWhenItsTimesMove() {
        for (int same : List.of(900, 1200, 1800, 3600, 2 * 3600, 12 * 3600, 86_400, 7 * 86_400)) {
            assertThat(every(same).changed()).as("%d seconds", same).isNull();
        }
        assertThat(every(300).changed()).isEqualTo("its auto refresh ran every 5 minutes");
        assertThat(every(90).changed()).isEqualTo("its auto refresh ran every 90 seconds");
        assertThat(every(5 * 3600).changed()).isEqualTo("its auto refresh ran every 5 hours");
        assertThat(every(30 * 86_400).changed()).isEqualTo("its auto refresh ran every 30 days");
    }

    @Test
    void aReportCronIsKeptWhenItFiresFifteenMinutesApart_elseEveryFifteenMinutesInTheSameHoursAndDays() {
        AppRefreshTriggers.Plan kept = cron("0 10 6 * * MON-FRI");
        assertThat(kept.cron()).isEqualTo("0 10 6 * * MON-FRI");
        assertThat(kept.changed()).isNull();

        AppRefreshTriggers.Plan dense = cron("0 */5 9-18 * * MON-FRI");
        assertThat(dense.cron()).isEqualTo("0 */15 9-18 * * MON-FRI");
        assertThat(dense.changed()).contains("'0 */5 9-18 * * MON-FRI'").contains("closer than 15 minutes");

        assertThatThrownBy(() -> cron("*/5 * * * *")).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not a 6-field cron");
    }

    @Test
    void oneTriggerOfTheOwnerInTheAppsUniverse_andNoSecondForTheSameApp() throws Exception {
        AppRefreshTriggers.Outcome first = refreshes.carry(OWNER, UNIVERSE, "report-7", "Monthly sales",
                List.of("ep1", "ep2"), new AppRefreshTriggers.Schedule("0 0 7 * * *", null, List.of()));

        assertThat(first.notes()).isEmpty();
        QuringTrigger trigger = service.owned(OWNER, first.triggerId());
        assertThat(trigger.getSourceKind()).isEqualTo(TriggerSourceKind.SCHEDULE);
        assertThat(trigger.getCron()).isEqualTo("0 0 7 * * *");
        assertThat(trigger.getSkill()).isEqualTo("App Refresh");
        assertThat(trigger.getUniverseId()).isEqualTo(UNIVERSE);
        assertThat(trigger.getName()).isEqualTo("Refresh Monthly sales");
        assertThat(service.message(trigger.getTriggerId())).contains("App: report-7")
                .contains("Data Endpoints: ep1, ep2").contains("snapshot \"scheduled\"").doesNotContain("Watched:");

        AppRefreshTriggers.Outcome again = refreshes.carry(OWNER, UNIVERSE, "report-7", "Monthly sales",
                List.of("ep3"), new AppRefreshTriggers.Schedule("0 0 7 * * *", null, List.of()));
        assertThat(again.triggerId()).isEqualTo(first.triggerId());
        assertThat(again.notes()).isEmpty();
        assertThat(service.list(OWNER)).hasSize(1);

        String listed = new ListTriggersTool(service, OWNER, ZoneId.of("Asia/Seoul")).execute(null, "c1",
                ListTriggersTool.NAME, Map.of());
        JsonNode triggers = JsonMappers.DEFAULT.readTree(listed).path("data").path("triggers");
        assertThat(triggers).singleElement().satisfies(t -> assertThat(t.path("skill").asText()).isEqualTo("App Refresh"));
    }

    @Test
    void aChangedScheduleIsSaidInOneSentence() {
        AppRefreshTriggers.Outcome outcome = refreshes.carry(OWNER, UNIVERSE, "report-8", "Stock", List.of("ep1"),
                new AppRefreshTriggers.Schedule(null, 300, List.of()));

        assertThat(service.owned(OWNER, outcome.triggerId()).getCron()).isEqualTo("0 */15 * * * *");
        assertThat(outcome.notes()).singleElement().satisfies(n -> assertThat(n)
                .startsWith("its auto refresh ran every 5 minutes;").contains("'Refresh Stock'").contains("every 15 minutes"));
    }

    @Test
    void watchedTablesAreCarriedOnTheMessage_andTheAppIsStillGivenItsTrigger() {
        AppRefreshTriggers.Outcome watched = refreshes.carry(OWNER, UNIVERSE, "report-12", "Stock", List.of("ep1"),
                new AppRefreshTriggers.Schedule("0 0 7 * * *", null, List.of("sales.orders", "stock")));

        assertThat(watched.notes()).isEmpty();
        String message = service.message(watched.triggerId());
        assertThat(message).contains("Data Endpoints: ep1").endsWith("\nWatched: sales.orders, stock");
        assertThat(AppRefreshTriggers.appOf(message)).isEqualTo("report-12");
    }

    @Test
    void aFireWhileTheSameAppsRefreshIsStillRunningOpensNoTurn_evenFromASecondTriggerOfThatApp() {
        long first = refreshes.carry(OWNER, UNIVERSE, "report-14", "Sales", List.of("ep1"),
                new AppRefreshTriggers.Schedule("0 0 7 * * *", null, List.of())).triggerId();
        QuringTrigger trigger = service.owned(OWNER, first);
        QuringTrigger byHand = service.create(OWNER, UNIVERSE, new TriggerService.Draft("Sales again",
                TriggerSourceKind.SCHEDULE, null, "0 0 8 * * *", AppRefreshTriggers.SKILL,
                AppRefreshTriggers.message("report-14", "Sales", List.of("ep1"), List.of()))).trigger();
        long other = refreshes.carry(OWNER, UNIVERSE, "report-15", "Stock", List.of("ep2"),
                new AppRefreshTriggers.Schedule("0 0 7 * * *", null, List.of())).triggerId();
        TriggerFiring firing = firing();

        TriggerFiring.Fired running = firing.fire(trigger, new TriggerSource.TriggerEvent("at:1", "At 07:00.", null));
        TriggerFiring.Fired next = firing.fire(trigger, new TriggerSource.TriggerEvent("at:2", "At 07:15.", null));
        TriggerFiring.Fired second = firing.fire(byHand, new TriggerSource.TriggerEvent("at:3", "At 08:00.", null));
        TriggerFiring.Fired elsewhere = firing.fire(service.owned(OWNER, other),
                new TriggerSource.TriggerEvent("at:4", "At 07:00.", null));

        assertThat(running.outcome()).isEqualTo(TriggerFiring.Outcome.STARTED);
        assertThat(next.outcome()).isEqualTo(TriggerFiring.Outcome.SKIPPED);
        assertThat(second.outcome()).isEqualTo(TriggerFiring.Outcome.SKIPPED);
        assertThat(elsewhere.outcome()).as("another app's refresh is not held up").isEqualTo(TriggerFiring.Outcome.STARTED);
        assertThat(opened.starts).hasSize(2);
        assertThat(records().fire(next.fireId())).get().satisfies(f -> {
            assertThat(f.getStatus()).isEqualTo(FireStatus.SKIPPED);
            assertThat(f.getReason()).contains("still running");
        });
        assertThat(service.owned(OWNER, first).on()).as("a skipped fire is not a failure").isTrue();

        records().end(running.fireId(), FireStatus.DONE, null, utcNow());
        assertThat(firing.fire(trigger, new TriggerSource.TriggerEvent("at:5", "At 07:30.", null)).outcome())
                .isEqualTo(TriggerFiring.Outcome.STARTED);
    }

    @Test
    void aTriggerThatCannotBeMadeIsSaidAndNothingIsMade() {
        for (int i = 0; i < TriggerService.MAX_PER_PERSON; i++) {
            service.create(OWNER, UNIVERSE, draft(TriggerSourceKind.CALL, null, null));
        }

        AppRefreshTriggers.Outcome full = refreshes.carry(OWNER, UNIVERSE, "report-9", "Daily", List.of("ep1"),
                new AppRefreshTriggers.Schedule(null, 3600, List.of()));

        assertThat(full.triggerId()).isNull();
        assertThat(full.notes()).singleElement().satisfies(n -> assertThat(n)
                .startsWith("its auto refresh was not carried").contains("20 triggers"));
        assertThat(service.list(OWNER)).hasSize(TriggerService.MAX_PER_PERSON);
    }

    @Test
    void anAppWithNoDataEndpointGetsNoTrigger() {
        AppRefreshTriggers.Outcome none = refreshes.carry(OWNER, UNIVERSE, "report-10", "Static", List.of(),
                new AppRefreshTriggers.Schedule(null, 3600, List.of()));

        assertThat(none.triggerId()).isNull();
        assertThat(none.notes()).isEmpty();
        assertThat(service.list(OWNER)).isEmpty();
    }
}
