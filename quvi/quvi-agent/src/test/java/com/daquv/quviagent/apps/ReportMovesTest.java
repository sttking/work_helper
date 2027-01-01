package com.daquv.quviagent.apps;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.contract.AppsApi.AppFolder;
import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * invariant — a report moves to its owner's app with what it had: the report set as the owner's dashboard is starred unless
 * they already starred another app; its sharing carries to the app by the app's own sharing rules — a report shared with its whole
 * Universe becomes an app shared to the Groups that reach that Universe, never wider — and the Data Endpoints its
 * datasets became are opened to the same people; a report in a folder goes into the app folder of the same name; what does not
 * carry (a refused share, accounts that can no longer be used, saved definitions) is written on the report's result line. A
 * report whose auto refresh was on gets one SCHEDULE trigger of its owner over the Data Endpoints its datasets became, however
 * many times it is moved, with the tables it watched on the trigger's message. A report already moved is left as the owner
 * has since set it. A dry run writes nothing. One report that fails does not stop the next. The original may be deleted only
 * once its app stands and its owner has opened it.
 *
 * Rule: QAP-C12, QAP-C13, QAP-C15, QAP-C16
 */
@SpringBootTest
class ReportMovesTest {

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ReportMoves moves;
    @Autowired
    private ReportConversions conversions;
    @Autowired
    private AppSharing sharing;
    @Autowired
    private AppStore store;
    @Autowired
    private AppStars stars;
    @Autowired
    private AppMarks marks;
    @Autowired
    private AppShareTargets targets;
    @Autowired
    private AppShareGroups shareGroups;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM quring_report_move");
        jdbc.update("DELETE FROM quring_trigger_fire");
        jdbc.update("DELETE FROM quring_trigger");
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type = 'trigger'");
        jdbc.update("DELETE FROM quring_app_share_target");
        jdbc.update("DELETE FROM quring_app_share_group");
        jdbc.update("DELETE FROM quring_app_star");
        jdbc.update("DELETE FROM quring_app_mark");
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type IN ('app_bundle', 'app_folders')");
        jdbc.update("DELETE FROM quring_app");
        jdbc.update("DELETE FROM quring_app_bundle");
        TestPermissions.clear(jdbc);
        GroupRows.clear(jdbc);
        for (String id : List.of("ada", "bo", "op")) {
            TestPermissions.account(jdbc, id);
            GroupRows.reach(jdbc, id, 1L);
        }
        TestPermissions.role(jdbc, "op", "UNIVERSE_ADMIN");
    }

    /** 표와 Data Endpoint 행 대신 — 보고서 몇 개의 정의를 들고, 만든 endpoint 와 그 공유를 기억한다. */
    private static final class Reports implements ReportConversions.Definitions, ReportConversions.Endpoints {
        final Map<Long, ObjectNode> reports = new LinkedHashMap<>();
        final Map<Long, Map<Long, JsonNode>> versionDefinitions = new LinkedHashMap<>();
        final List<Map<String, Object>> shares = new ArrayList<>();
        final Set<Long> failing = new HashSet<>();
        int made;
        int held;

        ObjectNode add(long id, String title) {
            ObjectNode data = JsonMappers.DEFAULT.createObjectNode();
            ObjectNode report = data.putObject("bundle").putObject("report");
            report.put("title", title);
            ObjectNode text = report.putObject("textFields");
            text.put("templateSource", "<html><body><div id=\"c\"></div></body></html>");
            ArrayNode datasets = JsonMappers.DEFAULT.createArrayNode();
            datasets.addObject().put("sqlQuery", "SELECT 1 AS n").put("userQuestion", "One");
            text.put("datasetsJson", datasets.toString());
            data.put("universeId", 1);
            data.putNull("shareScope");
            data.putArray("shareUserIds");
            data.putNull("folder");
            data.put("dashboard", false);
            data.putNull("autoRefresh");
            data.putArray("versions");
            reports.put(id, data);
            return data;
        }

        @Override
        public JsonNode version(long reportId, long versionId) {
            return versionDefinitions.getOrDefault(reportId, Map.of()).get(versionId);
        }

        @Override
        public String create(String owner, ReportBundles.Dataset dataset) {
            if (failing.contains((long) made + 1)) {
                made++;
                throw new ReportConversions.Refused("its statement may change data");
            }
            held++;
            return "ep" + (++made);
        }

        @Override
        public void share(String endpointId, String visibility, List<String> users) {
            Map<String, Object> call = new LinkedHashMap<>();
            call.put("endpointId", endpointId);
            call.put("visibility", visibility);
            call.put("users", users);
            shares.add(call);
        }

        @Override
        public List<String> delete(java.util.Collection<String> endpointIds) {
            held -= endpointIds.size();
            return List.of();
        }
    }

    // 한 사람의 보고서를 대시보드가 먼저 오는 차례로 — 이관 작업이 하는 그대로.
    private List<ReportMoves.Line> moveAll(String owner, Reports source) {
        List<Long> order = new ArrayList<>(source.reports.keySet());
        order.sort((x, y) -> Boolean.compare(!source.reports.get(x).path("dashboard").asBoolean(),
                !source.reports.get(y).path("dashboard").asBoolean()));
        List<ReportMoves.Line> lines = new ArrayList<>();
        for (long id : order) {
            lines.add(moves.move(owner, id, source.reports.get(id), source, source, false));
        }
        return lines;
    }

    @Test
    void theDashboardReportMovesFirstAndItsAppIsStarred() {
        Reports surface = new Reports();
        surface.add(7, "Weekly");
        surface.add(8, "Overview").put("dashboard", true);

        List<ReportMoves.Line> lines = moveAll("ada", surface);

        assertThat(lines).extracting(ReportMoves.Line::reportId).containsExactly(8L, 7L);
        assertThat(lines.get(0).starred()).isTrue();
        assertThat(lines).allSatisfy(l -> assertThat(l.partly()).isFalse());
        assertThat(stars.of(new PersonKey("ada"))).contains("report-8");
        assertThat(conversions.alreadyMoved("ada", 8)).isPresent();
        assertThat(conversions.alreadyMoved("ada", 7)).isPresent();
    }

    @Test
    void aStarThePersonAlreadyChoseStaysAndTheLineSaysSo() {
        stars.star(new PersonKey("ada"), "mine");
        Reports surface = new Reports();
        surface.add(8, "Overview").put("dashboard", true);

        ReportMoves.Line line = moveAll("ada", surface).get(0);

        assertThat(line.starred()).isFalse();
        assertThat(line.partly()).isTrue();
        assertThat(line.leftOut()).anySatisfy(l -> assertThat(l).contains("first screen is already the app 'mine'"));
        assertThat(stars.of(new PersonKey("ada"))).contains("mine");
    }

    @Test
    void aReportSharedWithChosenAccountsSharesItsAppAndItsDataEndpointsWithThoseWhoseAccountsStillWork() {
        Reports surface = new Reports();
        ObjectNode report = surface.add(7, "Weekly");
        report.put("shareScope", "USERS");
        report.putArray("shareUserIds").add("bo").add("gone");

        ReportMoves.Line line = moveAll("ada", surface).get(0);

        AppStore.View app = store.liveApp("report-7").orElseThrow();
        assertThat(app.visibility()).isEqualTo(AppVisibility.USERS);
        assertThat(targets.read("report-7")).containsExactly("bo");
        assertThat(surface.shares).singleElement().satisfies(call -> {
            assertThat(call.get("endpointId")).isEqualTo("ep1");
            assertThat(call.get("visibility")).isEqualTo("USERS");
            assertThat(call.get("users")).isEqualTo(List.of("bo"));
        });
        assertThat(line.leftOut()).anySatisfy(l -> assertThat(l).contains("not shared with gone"));
        // 결과 줄에도 남는다 — 화면과 다음 대화가 읽는 것은 그 줄이다.
        assertThat(conversions.of("ada")).singleElement().satisfies(l -> assertThat(l.leftOut()).isEqualTo(line.leftOut()));
    }

    @Test
    void aUniverseShareBecomesAGroupShareToTheGroupsThatReachThatUniverse() {
        long universeGroup = jdbc.queryForObject("SELECT group_id FROM quring_group WHERE group_nm = 'Universe 1'",
                Long.class);
        Reports surface = new Reports();
        surface.add(7, "Weekly").put("shareScope", "UNIVERSE");

        ReportMoves.Line line = moveAll("ada", surface).get(0);

        AppStore.View app = store.liveApp("report-7").orElseThrow();
        assertThat(app.visibility()).isEqualTo(AppVisibility.GROUPS);
        assertThat(shareGroups.read("report-7")).containsExactly(universeGroup);
        assertThat(line.leftOut()).isEmpty();
        assertThat(surface.shares).singleElement()
                .satisfies(call -> assertThat(call.get("visibility")).as("the data surface's own word").isEqualTo("UNIVERSE"));
    }

    @Test
    void aUniverseShareThatNoGroupReachesStaysPersonalAndTheLineSaysSo() {
        Reports surface = new Reports();
        surface.add(7, "Weekly").put("shareScope", "UNIVERSE").put("universeId", 99);

        ReportMoves.Line line = moveAll("ada", surface).get(0);

        assertThat(store.liveApp("report-7").orElseThrow().visibility()).isEqualTo(AppVisibility.PERSONAL);
        assertThat(surface.shares).isEmpty();
        assertThat(line.leftOut()).anySatisfy(l -> assertThat(l).contains("no Group reaches that Universe"));
    }

    @Test
    void aUniverseShareReachingAGroupTheOwnerIsNotInIsCarriedOnlyForAnOperator() {
        GroupRows.group(jdbc, "Outsiders", 1L);
        Reports surface = new Reports();
        surface.add(7, "Weekly").put("shareScope", "UNIVERSE");

        ReportMoves.Line refused = moveAll("ada", surface).get(0);

        assertThat(store.liveApp("report-7").orElseThrow().visibility()).isEqualTo(AppVisibility.PERSONAL);
        assertThat(surface.shares).isEmpty();
        assertThat(refused.leftOut()).anySatisfy(l -> assertThat(l).contains("shared with its whole Universe")
                .contains("Groups its owner belongs to"));

        Reports operator = new Reports();
        operator.add(9, "All hands").put("shareScope", "UNIVERSE");
        moveAll("op", operator);

        assertThat(store.liveApp("report-9").orElseThrow().visibility()).isEqualTo(AppVisibility.GROUPS);
        assertThat(shareGroups.read("report-9")).hasSize(2);
        assertThat(operator.shares).singleElement()
                .satisfies(call -> assertThat(call.get("visibility")).isEqualTo("UNIVERSE"));
    }

    @Test
    void aReportInAFolderGoesIntoTheAppFolderOfTheSameName() {
        PersonKey ada = new PersonKey("ada");
        marks.replaceFolders(ada, List.of(new AppFolder("f1", "Finance", List.of("other"))));
        Reports surface = new Reports();
        surface.add(7, "Weekly").putObject("folder").put("id", "r1").put("name", "Finance");
        surface.add(8, "Daily").putObject("folder").put("id", "r2").put("name", "Ops");

        moveAll("ada", surface);

        List<AppFolder> folders = marks.foldersOf(ada);
        assertThat(folders).hasSize(2);
        assertThat(folders.get(0)).isEqualTo(new AppFolder("f1", "Finance", List.of("other", "report-7")));
        assertThat(folders.get(1).name()).isEqualTo("Ops");
        assertThat(folders.get(1).appIds()).containsExactly("report-8");
    }

    @Test
    void savedDefinitionsTheDataSurfaceDoesNotGiveAreNamedOnTheLine() {
        Reports surface = new Reports();
        ArrayNode versions = surface.add(7, "Weekly").putArray("versions");
        versions.addObject().put("id", 2);
        versions.addObject().put("id", 1);

        ReportMoves.Line line = moveAll("ada", surface).get(0);

        assertThat(line.outcome()).isEqualTo(ReportConversions.Outcome.CONVERTED);
        assertThat(line.leftOut()).anySatisfy(l -> assertThat(l)
                .startsWith("2 saved definitions (Report Version 1, 2) of the report could not be carried"));
    }

    @Test
    void oneReportThatFailsDoesNotStopTheNextAndLeavesNothingBehind() {
        Reports surface = new Reports();
        surface.add(7, "Weekly");
        surface.add(8, "Daily");
        surface.failing.add(1L);

        List<ReportMoves.Line> lines = moveAll("ada", surface);

        assertThat(lines.get(0).outcome()).isEqualTo(ReportConversions.Outcome.FAILED);
        assertThat(lines.get(0).reason()).contains("may change data");
        assertThat(lines.get(1).outcome()).isEqualTo(ReportConversions.Outcome.CONVERTED);
        assertThat(store.liveApp("report-7")).isEmpty();
        assertThat(store.liveApp("report-8")).isPresent();
        assertThat(surface.held).as("only the moved report's Data Endpoint stands").isEqualTo(1);
    }

    @Test
    void aDryRunWritesNothingAndSaysWhatWouldMove() {
        Reports surface = new Reports();
        surface.add(7, "Weekly").put("shareScope", "UNIVERSE");
        surface.add(8, "Overview").put("dashboard", true);

        ReportMoves.Line first = moves.move("ada", 8, surface.reports.get(8L), surface, surface, true);
        ReportMoves.Line second = moves.move("ada", 7, surface.reports.get(7L), surface, surface, true);

        assertThat(first.outcome()).isEqualTo(ReportConversions.Outcome.CONVERTED);
        assertThat(first.appId()).as("nothing was made").isNull();
        assertThat(second.outcome()).isEqualTo(ReportConversions.Outcome.CONVERTED);
        assertThat(surface.made).isZero();
        assertThat(store.liveApp("report-8")).isEmpty();
        assertThat(conversions.of("ada")).isEmpty();
        assertThat(stars.of(new PersonKey("ada"))).isEmpty();
    }

    @Test
    void aReportAlreadyMovedIsLeftAsItsOwnerHasSinceSetIt() {
        Reports surface = new Reports();
        surface.add(7, "Weekly").put("shareScope", "UNIVERSE");
        moveAll("op", surface);
        sharing.share("op", "report-7", "PERSONAL", List.of(), null);

        ReportMoves.Line again = moves.move("op", 7, surface.reports.get(7L), surface, surface, false);

        assertThat(again.already()).isTrue();
        assertThat(surface.made).as("no second Data Endpoint").isEqualTo(1);
        assertThat(store.liveApp("report-7").orElseThrow().visibility()).isEqualTo(AppVisibility.PERSONAL);
    }

    @Test
    void aReportOfAnotherUniverseThanTheOwnersCurrentOneStillMovesToTheOwnersApp() {
        Reports surface = new Reports();
        surface.add(7, "Weekly").put("universeId", 99);

        ReportMoves.Line line = moveAll("ada", surface).get(0);

        assertThat(line.outcome()).isEqualTo(ReportConversions.Outcome.CONVERTED);
        assertThat(store.liveApp("report-7").orElseThrow().ownerUserId()).isEqualTo("ada");
    }

    @Test
    void anAutoRefreshBecomesOneScheduleTriggerOfTheOwner_andTheLineSaysWhatDidNotCarry() {
        Reports surface = new Reports();
        ObjectNode weeklyRefresh = surface.add(7, "Weekly").putObject("autoRefresh").put("intervalSec", 300).putNull("cron");
        weeklyRefresh.putArray("watched");
        surface.add(8, "Daily");
        ObjectNode stockRefresh = surface.add(9, "Stock").putObject("autoRefresh").put("intervalSec", 900).putNull("cron");
        stockRefresh.putArray("watched").add("sales.orders");

        List<ReportMoves.Line> lines = moveAll("ada", surface);

        List<Map<String, Object>> made = jdbc.queryForList("SELECT owner_id, universe_id, source_kind, cron_expr, skill_nm, "
                + "trigger_nm FROM quring_trigger WHERE trigger_nm = 'Refresh Weekly'");
        assertThat(made).singleElement().satisfies(t -> {
            assertThat(t.get("OWNER_ID")).isEqualTo("ada");
            assertThat(((Number) t.get("UNIVERSE_ID")).longValue()).isEqualTo(1L);
            assertThat(t.get("SOURCE_KIND")).isEqualTo("SCHEDULE");
            assertThat(t.get("CRON_EXPR")).isEqualTo("0 */15 * * * *");
            assertThat(t.get("SKILL_NM")).isEqualTo("App Refresh");
            assertThat(t.get("TRIGGER_NM")).isEqualTo("Refresh Weekly");
        });
        List<String> messages = jdbc.queryForList("SELECT content FROM quring_text_store WHERE entity_type = "
                + "'trigger'", String.class);
        assertThat(messages).hasSize(2);
        assertThat(messages).filteredOn(m -> m.contains("App: report-7")).singleElement()
                .satisfies(m -> assertThat(m).contains("Data Endpoints: ep1").doesNotContain("Watched:"));
        // A watched target is carried on the message; the scheduled refresh checks it at each fire.
        assertThat(messages).filteredOn(m -> m.contains("App: report-9")).singleElement()
                .satisfies(m -> assertThat(m).contains("Data Endpoints: ep3").endsWith("\nWatched: sales.orders"));

        ReportMoves.Line weekly = lines.get(0);
        assertThat(weekly.partly()).isTrue();
        assertThat(weekly.leftOut()).singleElement()
                .satisfies(l -> assertThat(l).startsWith("its auto refresh ran every 5 minutes"));
        assertThat(lines.get(1).partly()).isFalse();
        assertThat(lines).filteredOn(l -> l.reportId() == 9L).singleElement()
                .satisfies(l -> assertThat(l.partly()).isFalse());
        assertThat(conversions.of("ada")).filteredOn(l -> l.reportId() == 7L).singleElement()
                .satisfies(l -> assertThat(l.leftOut()).isEqualTo(weekly.leftOut()));

        // Moved again, it gets no second trigger.
        moves.move("ada", 7, surface.reports.get(7L), surface, surface, false);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_trigger", Integer.class)).isEqualTo(2);
    }

    @Test
    void theOriginalMayBeDeletedOnlyOnceItsAppStandsAndTheOwnerOpenedIt() {
        Reports surface = new Reports();
        surface.add(7, "Weekly");

        assertThat(moves.cleanUpRefusal("ada", 7)).contains("has not been moved");
        moveAll("ada", surface);
        assertThat(moves.cleanUpRefusal("bo", 7)).as("someone else's move").contains("has not been moved");
        assertThat(moves.cleanUpRefusal("ada", 7)).contains("open its app /app/report-7 first");

        marks.opened(new PersonKey("ada"), "report-7");

        assertThat(moves.cleanUpRefusal("ada", 7)).isNull();
        store.delete("report-7");
        assertThat(moves.cleanUpRefusal("ada", 7)).contains("no longer stands");
    }
}
