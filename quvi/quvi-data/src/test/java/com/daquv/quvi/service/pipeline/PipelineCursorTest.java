package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.DbSourceRead;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.HttpSource;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.SliceKind;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Slicing;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Stream;
import com.daquv.quvi.dto.pipeline.PipelineObjectKind;
import com.daquv.quvi.dto.pipeline.PipelineRunState;
import com.daquv.quvi.dto.pipeline.PipelineRunTrigger;
import com.daquv.quvi.dto.pipeline.PipelineSourceKind;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.entity.PipelineObject;
import com.daquv.quvi.entity.PipelineRun;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * invariant — incremental Stream 의 cursor 는 그 Stream 의 적재가 바꿔 끼운 뒤에야 실은 가장 큰 값으로 옮겨지고, 실패한 Stream 은
 * cursor 를 제자리에 둔다. 실행은 저장된 cursor 와 테이블에 이미 있는 가장 큰 값 중 큰 것부터 받아, 옮긴 기록을 잃은 적재를 두 번
 * 싣지 않는다. replay 는 cursor 를 옮기지 않지만, 없어진 테이블을 새로 만드는 replay·backfill 은 옛 cursor 를 지우고, 그 뒤의 실행은
 * 적재가 끝날 때까지 처음부터 받는다 — key 가 없으면 그 테이블의 행을 버리고, 있으면 같은 key 의 행만 바꾼다. 요청이 날짜나
 * 기간을 싣는 Stream 은 처음부터 받아도 그 기간뿐이라, key 가 없으면 행을 두고 가장 큰 값부터 잇는다. 테이블이
 * 없어진 Stream 은 처음부터 받지만, 두 이름 바꾸기 사이에서 끊긴 바꿔 끼우기가 비켜 둔 테이블은 없어진 것이 아니라 그 자리로 돌아오고
 * 그 cursor 부터 받아, 같은 레코드를 두 번 싣지 않는다. cursor 는 칸 type 으로 견주고(format 이 있는 날짜도), 시각은 초까지 적어
 * 두며, 원천에는 그 칸을 주는 모양 — format 의 글, 아니면 칸 type 의 값 — 으로 보낸다. 칸 type 으로 읽히지 않는 cursor 는 한쪽을
 * 고르지 않고 Stream 을 실패시키고, 둘 수 없을 만큼 긴 cursor 는 바꿔 끼우기 전에 실패시킨다.
 * Rule: DP-I13
 * Rule: DP-I3
 * Rule: DP-I4
 */
class PipelineCursorTest {

    private static final List<Column> COLUMNS = List.of(
            Column.of("code", NeutralType.TEXT, 5, null, null, null, null),
            Column.of("seq", NeutralType.BIGINT, null, null, null, null, null));
    private static final PipelineDefinition DEF = PipelineRunHarness.definition(
            PipelineRunHarness.stream("events", SyncMode.INCREMENTAL_APPEND, COLUMNS, null, "seq"));

    private final PipelineRunHarness h = new PipelineRunHarness();

    PipelineCursorTest() throws SQLException {
    }

    @AfterEach
    void close() throws SQLException {
        h.close();
    }

    @Test
    void aCommittedLoadMovesTheCursorToTheLargestValueLoaded() {
        h.willFetch(lines("a", 1, "b", 3, "c", 2)).run(DEF);

        assertThat(h.cursor("events")).isEqualTo("3");
        h.willFetch(lines()).run(DEF);
        assertThat(h.fetchedCursors).containsExactly(null, "3");
    }

    @Test
    void aFailedStreamLeavesTheCursorWhereItWas() throws SQLException {
        h.willFetch(lines("a", 1, "b", 3)).run(DEF);

        PipelineRun failed = h.willFetch("{\"code\":\"c\",\"seq\":5}\n{\"code\":\"toolong\",\"seq\":6}\n").run(DEF);

        assertThat(failed.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(h.cursor("events")).isEqualTo("3");
        assertThat(h.rows("SELECT code FROM demo.events ORDER BY seq")).containsExactly("a", "b");
    }

    @Test
    void aLostCursorMoveIsNotLoadedTwice() throws SQLException {
        h.willFetch(lines("a", 1, "b", 3)).run(DEF);
        h.cursors.clear();

        h.willFetch(lines("b", 3, "c", 4)).run(DEF);

        assertThat(h.fetchedCursors.get(1)).isEqualTo("3");
        assertThat(h.rows("SELECT code FROM demo.events ORDER BY seq")).containsExactly("a", "b", "c");
        assertThat(h.cursor("events")).isEqualTo("4");
    }

    @Test
    void replayLeavesTheCursorAndTheTable() throws SQLException {
        PipelineRun first = h.willFetch(lines("a", 1, "b", 2)).run(DEF);
        h.willFetch(lines("c", 3, "d", 4)).run(DEF);
        List<String> before = h.rows("SELECT code FROM demo.events ORDER BY seq");

        PipelineRun replay = h.replay(DEF, first);

        assertThat(replay.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.cursor("events")).isEqualTo("4");
        assertThat(h.rows("SELECT code FROM demo.events ORDER BY seq")).isEqualTo(before)
                .containsExactly("a", "b", "c", "d");
    }

    @Test
    void aStreamWhoseTableIsGoneStartsFromTheBeginning() throws SQLException {
        h.willFetch(lines("a", 1, "b", 3)).run(DEF);
        dropEvents();

        h.willFetch(lines("a", 1)).run(DEF);

        assertThat(h.fetchedCursors.get(1)).isNull();
        assertThat(h.rows("SELECT code FROM demo.events ORDER BY seq")).containsExactly("a");
    }

    @Test
    void theRunAfterABackfillRecreatedAMissingTableLoadsFromTheStart() throws SQLException {
        h.willFetch(lines("a", 1, "c", 3, "f", 6)).run(DEF);
        dropEvents();

        backfillNovember(DEF, lines("c", 3));
        assertThat(h.cursor("events")).isNull();
        h.willFetch(lines("a", 1, "c", 3, "f", 6)).run(DEF);
        h.willFetch(lines("g", 7)).run(DEF);

        assertThat(h.fetchedCursors).containsExactly(null, null, null, "6");
        assertThat(h.rows("SELECT code FROM demo.events ORDER BY seq")).containsExactly("a", "c", "f", "g");
        assertThat(h.cursor("events")).isEqualTo("7");
    }

    @Test
    void theRunAfterAReplayRecreatedAMissingTableLoadsFromTheStart() throws SQLException {
        h.willFetch(lines("a", 1, "b", 2)).run(DEF);
        PipelineRun second = h.willFetch(lines("c", 3, "d", 4)).run(DEF);
        dropEvents();

        h.replayPressed(DEF, second);
        assertThat(h.cursor("events")).isNull();
        h.willFetch(lines("a", 1, "b", 2, "c", 3, "d", 4)).run(DEF);

        assertThat(h.fetchedCursors.get(2)).isNull();
        assertThat(h.rows("SELECT code FROM demo.events ORDER BY seq")).containsExactly("a", "b", "c", "d");
    }

    @Test
    void aFailedRunOrResetStillLeavesTheRecreatedTableToBeLoadedFromTheStart() throws SQLException {
        backfillNovember(DEF, lines("c", 3));

        PipelineRun failed = h.willFetch(lines("toolong", 1)).run(DEF);
        PipelineRun failedReset = h.willFetch(lines("toolong", 1)).press(DEF, PipelineRunTrigger.RESET, "events");
        assertThat(List.of(failed.getState(), failedReset.getState())).containsOnly(PipelineRunState.FAILED);
        assertThat(h.rows("SELECT code FROM demo.events")).containsExactly("c");
        h.willFetch(lines("a", 1, "c", 3)).run(DEF);

        assertThat(h.fetchedCursors.get(3)).isNull();
        assertThat(h.rows("SELECT code FROM demo.events ORDER BY seq")).containsExactly("a", "c");
    }

    @Test
    void aKeyedStreamKeepsBackfilledRowsTheSourceNoLongerReturns() throws SQLException {
        PipelineDefinition dedup = PipelineRunHarness.definition(
                PipelineRunHarness.stream("events", SyncMode.INCREMENTAL_DEDUP, COLUMNS, List.of("code"), "seq"));
        backfillNovember(dedup, lines("b", 2, "c", 3));

        h.willFetch(lines("a", 1, "c", 5)).run(dedup);

        assertThat(h.fetchedCursors.get(1)).isNull();
        assertThat(h.rows("SELECT code FROM demo.events ORDER BY seq")).containsExactly("a", "b", "c");
        assertThat(h.cursor("events")).isEqualTo("5");
    }

    @Test
    void aKeylessStreamThatAsksByPeriodKeepsItsBackfilledRows() throws SQLException {
        Stream events = PipelineRunHarness.stream("events", SyncMode.INCREMENTAL_APPEND, COLUMNS, null, "seq");
        PipelineDefinition byPeriod = new PipelineDefinition(null, new DbSourceRead(2L,
                "SELECT * FROM src WHERE d BETWEEN ${start:yyyyMMdd} AND ${end:yyyyMMdd}"), List.of(events));
        backfillNovember(byPeriod, lines("a", 1, "b", 2));

        h.willFetch(lines("c", 3)).run(byPeriod);

        assertThat(h.rows("SELECT code FROM demo.events ORDER BY seq")).containsExactly("a", "b", "c");
        assertThat(h.cursor("events")).isEqualTo("3");
    }

    @Test
    void aRequestAsksByPeriodWhereverItCarriesTheDateOrIsSlicedByPeriod() {
        Stream plain = PipelineRunHarness.stream("events", SyncMode.INCREMENTAL_APPEND, COLUMNS, null, "seq");
        Stream sliced = new Stream("events", SyncMode.INCREMENTAL_APPEND, null, null, COLUMNS, null, "seq", null, null,
                null, null, null, null, null, new Slicing(SliceKind.PERIOD, 1, null));

        assertThat(PipelineStreams.asksByPeriod(http("since", "${cursor}"), PipelineSourceKind.HTTP, plain)).isFalse();
        assertThat(PipelineStreams.asksByPeriod(http("day", "${date:yyyyMMdd:-1}"), PipelineSourceKind.HTTP, plain)).isTrue();
        assertThat(PipelineStreams.asksByPeriod(http("since", "${cursor}"), PipelineSourceKind.HTTP, sliced)).isTrue();
    }

    @Test
    void aBackfillKeepsTheCursorOfATableASwapSetAside() throws SQLException {
        h.willFetch(lines("c", 3, "f", 6)).run(DEF);
        cutBetweenRenames();

        h.willFetch(lines("a", 1)).backfill(DEF, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30));

        assertThat(h.cursor("events")).isEqualTo("6");
        assertThat(h.rows("SELECT code FROM demo.events ORDER BY seq")).containsExactly("a", "c", "f");
    }

    @Test
    void aTableSetAsideByASwapCutBetweenItsRenamesIsNotTakenForAMissingOne() throws SQLException {
        h.willFetch(lines("a", 1, "b", 3)).run(DEF);
        cutBetweenRenames();

        PipelineRun run = h.willFetch(lines("a", 1, "b", 3, "c", 4)).run(DEF);

        assertThat(run.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.fetchedCursors.get(1)).isEqualTo("3");
        assertThat(h.rows("SELECT code FROM demo.events ORDER BY seq")).containsExactly("a", "b", "c");
        assertThat(h.cursor("events")).isEqualTo("4");
    }

    @Test
    void aFormattedDateCursorComparesAsADateAndGoesBackToTheSourceInItsFormat() throws SQLException {
        PipelineDefinition def = PipelineRunHarness.definition(PipelineRunHarness.stream("daily", SyncMode.INCREMENTAL_APPEND,
                List.of(Column.of("code", NeutralType.TEXT, 5, null, null, null, null),
                        Column.of("day", NeutralType.DATE, null, null, null, null, "yyyyMMdd")), null, "day"));

        h.willFetch(days("a", "20261201", "c", "20261203", "b", "20261202")).run(def);
        assertThat(h.cursor("daily")).isEqualTo("2026-12-03");

        PipelineRun second = h.willFetch(days("c", "20261203", "d", "20261204")).run(def);

        assertThat(second.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.fetchedCursors.get(1)).isEqualTo("20261203");
        assertThat(h.fetchedCursorBinds.get(1)).isEqualTo("20261203");
        assertThat(h.rows("SELECT code FROM demo.daily ORDER BY code")).containsExactly("a", "b", "c", "d");
        assertThat(h.cursor("daily")).isEqualTo("2026-12-04");
    }

    @Test
    void aTimestampCursorKeepsItsSecondsWhenTheyAreZeroAndIsBoundAsATimestamp() {
        PipelineDefinition def = PipelineRunHarness.definition(PipelineRunHarness.stream("ticks", SyncMode.INCREMENTAL_APPEND,
                List.of(Column.of("code", NeutralType.TEXT, 5, null, null, null, null),
                        Column.of("at", NeutralType.TIMESTAMP, null, null, null, null, null)), null, "at"));

        h.willFetch("{\"code\":\"a\",\"at\":\"2026-12-01T09:59:59\"}\n{\"code\":\"b\",\"at\":\"2026-12-01 10:00\"}\n")
                .run(def);
        assertThat(h.cursor("ticks")).isEqualTo("2026-12-01T10:00:00");

        h.willFetch("").run(def);
        assertThat(h.fetchedCursors.get(1)).isEqualTo("2026-12-01T10:00:00");
        assertThat(h.fetchedCursorBinds.get(1)).isEqualTo(Timestamp.valueOf("2026-12-01 10:00:00"));
    }

    @Test
    void aNumericCursorIsBoundAsANumber() {
        h.willFetch(lines("a", 1, "b", 3)).run(DEF);
        h.willFetch(lines()).run(DEF);

        assertThat(h.fetchedCursorBinds).containsExactly(null, 3L);
    }

    @Test
    void aCursorThatDoesNotReadAsItsColumnTypeFailsTheStreamInsteadOfPickingASide() {
        PipelineDefinition def = PipelineRunHarness.definition(new PipelineDefinition.Stream("events",
                SyncMode.INCREMENTAL_APPEND, null, null, COLUMNS, null, "seq", "yesterday", null, null, null, null,
                null, null, null));

        PipelineRun run = h.willFetch(lines("a", 1)).run(def);

        assertThat(run.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(run.getFailureReason()).contains("'seq'").doesNotContain("yesterday");
        assertThat(h.cursor("events")).isNull();
        assertThat(h.fetchedCursors).isEmpty();
    }

    @Test
    void aCursorTooLongToKeepFailsTheStreamBeforeTheSwap() throws SQLException {
        PipelineDefinition def = PipelineRunHarness.definition(PipelineRunHarness.stream("notes", SyncMode.INCREMENTAL_APPEND,
                List.of(Column.of("code", NeutralType.TEXT, 4000, null, null, null, null)), null, "code"));
        h.willFetch("{\"code\":\"a\"}\n").run(def);

        // 4000 자 안이지만 UTF-8 로 4000 byte 를 넘는다 — Oracle 의 VARCHAR 는 byte 를 센다.
        PipelineRun run = h.willFetch("{\"code\":\"" + "가".repeat(1400) + "\"}\n").run(def);

        assertThat(run.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(h.rows("SELECT code FROM demo.notes")).containsExactly("a");
        assertThat(h.cursor("notes")).isEqualTo("a");
    }

    private static PipelineDefinition http(String parameter, String value) {
        return new PipelineDefinition(new HttpSource("GET", "https://source.example/events", Map.of(parameter, value), null,
                null, null, null, null, null, null, null), null, List.of());
    }

    private void backfillNovember(PipelineDefinition def, String page) {
        PipelineRun run = h.willFetch(page).backfill(def, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30));
        assertThat(run.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
    }

    private void dropEvents() throws SQLException {
        try (Statement st = h.conn.createStatement()) {
            st.execute("DROP TABLE demo.events");
        }
    }

    // 바꿔 끼우기가 대상을 곁의 이름으로 옮긴 뒤, 새 테이블을 그 자리에 넣기 전에 끊긴 꼴이다.
    private void cutBetweenRenames() throws SQLException {
        String aside = "events" + PipelineLoader.ASIDE_SUFFIX;
        h.objects.add(PipelineObject.builder().pipelineId(h.pipeline.getPipelineId()).dbSourceId(1L)
                .kind(PipelineObjectKind.TABLE).schemaName("demo").objectName(aside).streamTable("events").build());
        try (Statement st = h.conn.createStatement()) {
            st.execute("ALTER TABLE demo.events RENAME TO " + aside);
        }
    }

    private static String days(String... codeDay) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < codeDay.length; i += 2) {
            sb.append("{\"code\":\"").append(codeDay[i]).append("\",\"day\":\"").append(codeDay[i + 1]).append("\"}\n");
        }
        return sb.toString();
    }

    private static String lines(Object... codeSeq) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < codeSeq.length; i += 2) {
            sb.append("{\"code\":\"").append(codeSeq[i]).append("\",\"seq\":").append(codeSeq[i + 1]).append("}\n");
        }
        return sb.toString();
    }
}
