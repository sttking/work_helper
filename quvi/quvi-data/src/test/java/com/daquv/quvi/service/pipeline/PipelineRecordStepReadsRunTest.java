package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.JoinKind;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NamedExpression;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Stream;
import com.daquv.quvi.dto.pipeline.PipelineRunState;
import com.daquv.quvi.dto.pipeline.PipelineRunTrigger;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.entity.PipelineRun;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

import static com.daquv.quvi.service.pipeline.PipelineRecordStepsRunTest.asc;
import static com.daquv.quvi.service.pipeline.PipelineRecordStepsRunTest.desc;
import static com.daquv.quvi.service.pipeline.PipelineRecordStepsRunTest.join;
import static com.daquv.quvi.service.pipeline.PipelineRecordStepsRunTest.latest;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * invariant — what a join or union reads of another Stream: the records that Stream fetched in this run as its own steps
 * left them; its table as it stands when it is not part of the run or is incremental; a Stream that failed to fetch in
 * this run stops the reader without loading; and a replay reads what the run read — the other Stream's kept raw, or the
 * table rows that run kept — so it loads the same rows however the other table has changed since.
 * Rule: DP-I32
 */
class PipelineRecordStepReadsRunTest {

    private static final Column CODE = Column.of("code", NeutralType.TEXT, 20, null, null, null, null);
    private static final Column NAME = Column.of("name", NeutralType.TEXT, 20, null, null, null, null);
    private static final Column AMOUNT = Column.of("amount", NeutralType.TEXT, 20, null, null, null, null);
    private static final Column SEQ = Column.of("seq", NeutralType.INTEGER, null, null, null, null, null);

    private final PipelineRunHarness h = new PipelineRunHarness();

    PipelineRecordStepReadsRunTest() throws SQLException {
    }

    @AfterEach
    void close() throws SQLException {
        h.close();
    }

    private static Stream items(SyncMode mode) {
        return PipelineRunHarness.stream("items", mode, List.of(SEQ, CODE, NAME),
                mode.incremental() ? List.of("seq") : null, mode.incremental() ? "seq" : null);
    }

    private static Stream reader(PipelineDefinition.RecordStep... steps) {
        return PipelineRunHarness.stepped(PipelineRunHarness.stream("reader", SyncMode.FULL_REFRESH_OVERWRITE,
                List.of(CODE, AMOUNT, NAME), null, null), steps);
    }

    private static PipelineDefinition.RecordStep leftJoinItems() {
        return join("items", JoinKind.LEFT, "this.code = other.code", List.of(new NamedExpression("name", "other.name")));
    }

    private List<String> readerRows() throws SQLException {
        return h.rows("SELECT code || ':' || COALESCE(name, '-') FROM demo.reader ORDER BY code");
    }

    @Test
    void readsTheOtherStreamsRecordsAsItsOwnStepsLeftThem() throws SQLException {
        Stream newest = PipelineRunHarness.stepped(items(SyncMode.FULL_REFRESH_OVERWRITE),
                latest(List.of("code"), List.of(desc("seq"))));

        PipelineRun run = h.willFetch("{\"seq\":1,\"code\":\"1\",\"name\":\"old\"}\n{\"seq\":2,\"code\":\"1\",\"name\":\"new\"}\n")
                .willFetch("{\"code\":\"1\",\"amount\":\"5\"}\n")
                .run(PipelineRunHarness.definition(newest, reader(leftJoinItems())));

        assertThat(run.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(readerRows()).containsExactly("1:new");
    }

    @Test
    void doesNotLoadWhenTheStreamItReadsCouldNotBeFetchedInThisRun() throws SQLException {
        PipelineDefinition def = PipelineRunHarness.definition(items(SyncMode.FULL_REFRESH_OVERWRITE),
                reader(leftJoinItems()));
        h.willFetch("{\"seq\":1,\"code\":\"1\",\"name\":\"one\"}\n").willFetch("{\"code\":\"1\",\"amount\":\"5\"}\n").run(def);
        h.fetches.clear();

        PipelineRun run = h.willFetchThenStop("{\"seq\":1,\"code\":\"1\",\"name\":\"changed\"}\n").run(def);

        assertThat(run.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(h.result(run, "reader").getState()).isEqualTo(PipelineRunState.SKIPPED);
        assertThat(h.result(run, "reader").getFailureReason()).contains("items");
        assertThat(readerRows()).containsExactly("1:one");
    }

    @Test
    void readsTheTableAsItStandsWhenTheStreamIsNotPartOfTheRun() throws SQLException {
        Stream incremental = PipelineRunHarness.stepped(PipelineRunHarness.stream("reader", SyncMode.INCREMENTAL_APPEND,
                List.of(SEQ, CODE, AMOUNT, NAME), List.of("seq"), "seq"),
                join("items", JoinKind.LEFT, "this.code = other.code", List.of(new NamedExpression("name", "other.name"))));
        PipelineDefinition def = PipelineRunHarness.definition(items(SyncMode.FULL_REFRESH_OVERWRITE), incremental);
        h.willFetch("{\"seq\":1,\"code\":\"1\",\"name\":\"one\"}\n").willFetch("{\"seq\":1,\"code\":\"1\",\"amount\":\"5\"}\n")
                .run(def);

        PipelineRun run = h.willFetch("{\"seq\":2,\"code\":\"1\",\"amount\":\"6\"}\n")
                .press(def, PipelineRunTrigger.RESET, "reader");

        assertThat(run.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.rows("SELECT seq || ':' || name FROM demo.reader ORDER BY seq")).containsExactly("2:one");
    }

    @Test
    void readsTheTableAsItStandsWhenTheStreamIsIncrementalEvenInTheRun() throws SQLException {
        PipelineDefinition def = PipelineRunHarness.definition(items(SyncMode.INCREMENTAL_APPEND), reader(leftJoinItems()));
        h.willFetch("{\"seq\":1,\"code\":\"1\",\"name\":\"one\"}\n").willFetch("{\"code\":\"1\",\"amount\":\"5\"}\n").run(def);

        PipelineRun run = h.willFetch("{\"seq\":2,\"code\":\"2\",\"name\":\"two\"}\n")
                .willFetch("{\"code\":\"1\",\"amount\":\"6\"}\n{\"code\":\"2\",\"amount\":\"7\"}\n").run(def);

        assertThat(run.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        // 이번 실행이 받은 레코드는 늘어난 몫(2)뿐이다 — 1 은 테이블에서 읽는다.
        assertThat(readerRows()).containsExactly("1:one", "2:two");
    }

    @Test
    void aReplayReadsTheOtherStreamsKeptRawNotItsTableAsItIsNow() throws SQLException {
        PipelineDefinition def = PipelineRunHarness.definition(items(SyncMode.FULL_REFRESH_OVERWRITE),
                reader(leftJoinItems()));
        PipelineRun run = h.willFetch("{\"seq\":1,\"code\":\"1\",\"name\":\"one\"}\n")
                .willFetch("{\"code\":\"1\",\"amount\":\"5\"}\n").run(def);
        try (Statement st = h.conn.createStatement()) {
            st.execute("UPDATE demo.items SET name = 'changed'");
        }

        PipelineRun replay = h.replay(def, run);

        assertThat(replay.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(readerRows()).containsExactly("1:one");
    }

    @Test
    void aReplayReadsTheTableRowsTheRunKeptWhenItReadTheTable() throws SQLException {
        Stream incremental = PipelineRunHarness.stepped(PipelineRunHarness.stream("reader", SyncMode.INCREMENTAL_APPEND,
                List.of(SEQ, CODE, AMOUNT, NAME), List.of("seq"), "seq"),
                join("items", JoinKind.LEFT, "this.code = other.code", List.of(new NamedExpression("name", "other.name"))));
        PipelineDefinition def = PipelineRunHarness.definition(items(SyncMode.FULL_REFRESH_OVERWRITE), incremental);
        h.willFetch("{\"seq\":1,\"code\":\"1\",\"name\":\"one\"}\n").willFetch("{\"seq\":1,\"code\":\"1\",\"amount\":\"5\"}\n")
                .run(def);
        PipelineRun reset = h.willFetch("{\"seq\":2,\"code\":\"1\",\"amount\":\"6\"}\n")
                .press(def, PipelineRunTrigger.RESET, "reader");
        try (Statement st = h.conn.createStatement()) {
            st.execute("UPDATE demo.items SET name = 'changed'");
        }

        PipelineRun replay = h.replayPressed(def, reset, "reader");

        assertThat(replay.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.rows("SELECT seq || ':' || name FROM demo.reader ORDER BY seq")).containsExactly("2:one");
    }

    @Test
    void aReplayIsRefusedWhenTheOtherStreamsRawOfThatRunIsGone() throws SQLException {
        PipelineDefinition def = PipelineRunHarness.definition(items(SyncMode.FULL_REFRESH_OVERWRITE),
                reader(leftJoinItems()));
        PipelineRun run = h.willFetch("{\"seq\":1,\"code\":\"1\",\"name\":\"one\"}\n")
                .willFetch("{\"code\":\"1\",\"amount\":\"5\"}\n").run(def);
        h.streamResults.stream().filter(s -> s.getStreamTable().equals("items")).forEach(s -> s.setRawComplete(false));

        PipelineRun replay = h.replay(def, run);

        assertThat(h.result(replay, "reader").getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(h.result(replay, "reader").getFailureReason()).contains("items").contains("replay");
    }
}
