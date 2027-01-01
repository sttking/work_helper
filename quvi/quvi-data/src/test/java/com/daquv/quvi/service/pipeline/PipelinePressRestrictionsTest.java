package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Stream;
import com.daquv.quvi.dto.pipeline.PipelineRunState;
import com.daquv.quvi.dto.pipeline.PipelineRunTrigger;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.entity.Pipeline;
import com.daquv.quvi.entity.PipelineRun;
import com.daquv.quvi.entity.PipelineRunStream;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.PipelineRepository;
import com.daquv.quvi.repository.PipelineRunRepository;
import com.daquv.quvi.repository.PipelineRunStreamRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * invariant — replay and backfill never run a history Stream, backfill never runs a full refresh overwrite Stream, and
 * reset runs only an incremental append or incremental dedup Stream; a refused Stream is left as it was while the
 * others of the same press load. Reset clears the cursor, fills the table anew from the start, and then moves the cursor
 * to the largest value loaded. A replay never loads a Stream whose fetch stopped before its last page: its raw is only
 * part of the source, and swapping it in would replace the table with that part. One whose fetch stopped before its
 * first page, or stopped part-way, is refused at the press, before any run starts. One a response rule ended with no
 * records keeps no page but reached its end: it is replayed, and loads no records.
 *
 * Rule: DP-C5
 */
class PipelinePressRestrictionsTest {

    private static final List<Column> COLUMNS = List.of(
            Column.of("code", NeutralType.TEXT, 5, null, null, null, null),
            Column.of("seq", NeutralType.INTEGER, null, null, null, null, null));

    private final PipelineRunHarness h = new PipelineRunHarness();

    PipelinePressRestrictionsTest() throws SQLException {
    }

    @AfterEach
    void close() throws SQLException {
        h.close();
    }

    private static Stream stream(SyncMode mode) {
        boolean keyed = mode.keyed();
        return PipelineRunHarness.stream("t", mode, COLUMNS, keyed ? List.of("code") : null,
                mode.incremental() || mode == SyncMode.HISTORY ? "seq" : null);
    }

    @Test
    void eachPressRefusesTheSyncModesItCannotRun() {
        assertThat(PipelineRunner.refusalFor(PipelineRunTrigger.REPLAY, stream(SyncMode.HISTORY))).isNotNull();
        assertThat(PipelineRunner.refusalFor(PipelineRunTrigger.BACKFILL, stream(SyncMode.HISTORY))).isNotNull();
        assertThat(PipelineRunner.refusalFor(PipelineRunTrigger.BACKFILL, stream(SyncMode.FULL_REFRESH_OVERWRITE)))
                .isNotNull();
        for (SyncMode mode : List.of(SyncMode.FULL_REFRESH_OVERWRITE, SyncMode.FULL_REFRESH_APPEND, SyncMode.HISTORY)) {
            assertThat(PipelineRunner.refusalFor(PipelineRunTrigger.RESET, stream(mode))).as(mode.name()).isNotNull();
        }
        assertThat(PipelineRunner.refusalFor(PipelineRunTrigger.RESET, stream(SyncMode.INCREMENTAL_APPEND))).isNull();
        assertThat(PipelineRunner.refusalFor(PipelineRunTrigger.RESET, stream(SyncMode.INCREMENTAL_DEDUP))).isNull();
        assertThat(PipelineRunner.refusalFor(PipelineRunTrigger.REPLAY, stream(SyncMode.FULL_REFRESH_OVERWRITE))).isNull();
        assertThat(PipelineRunner.refusalFor(PipelineRunTrigger.BACKFILL, stream(SyncMode.INCREMENTAL_DEDUP))).isNull();
    }

    @Test
    void aBackfillLeavesItsOverwriteStreamAsItWasAndLoadsTheOthers() throws SQLException {
        PipelineDefinition def = PipelineRunHarness.definition(
                PipelineRunHarness.stream("today", SyncMode.FULL_REFRESH_OVERWRITE, COLUMNS, null, null),
                PipelineRunHarness.stream("daily", SyncMode.FULL_REFRESH_APPEND, COLUMNS, null, null));
        h.willFetch("{\"code\":\"a\",\"seq\":1}\n").willFetch("{\"code\":\"a\",\"seq\":1}\n").run(def);

        PipelineRun backfill = h.willFetch("{\"code\":\"old\",\"seq\":0}\n")
                .press(def, PipelineRunTrigger.BACKFILL, null);

        assertThat(backfill.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.result(backfill, "today").getState()).isEqualTo(PipelineRunState.SKIPPED);
        assertThat(h.result(backfill, "daily").getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.rows("SELECT code FROM demo.today")).containsExactly("a");
        assertThat(h.rows("SELECT code FROM demo.daily ORDER BY code")).contains("old");
    }

    @Test
    void aResetFillsTheTableAnewAndMovesTheCursorToTheLargestLoaded() throws SQLException {
        PipelineDefinition def = PipelineRunHarness.definition(
                PipelineRunHarness.stream("events", SyncMode.INCREMENTAL_APPEND, COLUMNS, null, "seq"));
        h.willFetch("{\"code\":\"a\",\"seq\":5}\n{\"code\":\"b\",\"seq\":9}\n").run(def);
        assertThat(h.cursor("events")).isEqualTo("9");

        PipelineRun reset = h.willFetch("{\"code\":\"x\",\"seq\":1}\n{\"code\":\"y\",\"seq\":2}\n")
                .press(def, PipelineRunTrigger.RESET, "events");

        assertThat(reset.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        // 처음부터 받았다 — cursor 를 비우고 받기의 ${cursor} 는 시작 값이다.
        assertThat(h.fetchedCursors.get(h.fetchedCursors.size() - 1)).isNull();
        assertThat(h.rows("SELECT code FROM demo.events ORDER BY code")).containsExactly("x", "y");
        assertThat(h.cursor("events")).isEqualTo("2");
    }

    @Test
    void aReplayRefusesAStreamWhoseFetchStoppedPartWay() throws SQLException {
        PipelineDefinition def = PipelineRunHarness.definition(
                PipelineRunHarness.stream("t", SyncMode.FULL_REFRESH_OVERWRITE, COLUMNS, null, null));
        h.willFetch("{\"code\":\"a\",\"seq\":1}\n", "{\"code\":\"b\",\"seq\":2}\n").run(def);
        PipelineRun stopped = h.willFetchThenStop("{\"code\":\"x\",\"seq\":1}\n").run(def);
        assertThat(stopped.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(h.result(stopped, "t").getRawPages()).isEqualTo(1);

        PipelineRun replay = h.replay(def, stopped);

        assertThat(replay.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(h.result(replay, "t").getFailureReason()).contains("끝까지 받지 못해");
        assertThat(h.rows("SELECT code FROM demo.t ORDER BY code")).containsExactly("a", "b");
    }

    @Test
    void aReplayPressRefusesAStreamWhoseFetchStoppedBeforeItsFirstPage() {
        PipelineDefinition def = PipelineRunHarness.definition(
                PipelineRunHarness.stream("t", SyncMode.FULL_REFRESH_OVERWRITE, COLUMNS, null, null),
                PipelineRunHarness.stream("u", SyncMode.FULL_REFRESH_OVERWRITE, COLUMNS, null, null));
        PipelineService service = pressing(def,
                PipelineRunStream.builder().streamTable("t").rawPages(0).rawComplete(false).build(),
                PipelineRunStream.builder().streamTable("u").rawPages(2).rawComplete(true).build());

        assertThatThrownBy(() -> service.replay("user1", 1L, 4L, "t"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("Stream t ");
        assertThatThrownBy(() -> service.replay("user1", 1L, 4L))
                .isInstanceOf(BusinessException.class).hasMessageContaining("Stream t ");
        assertThat(service.replay("user1", 1L, 4L, "u")).as("원본을 끝까지 받은 Stream 하나는 replay 한다").isEqualTo(7L);
    }

    @Test
    void aReplayPressRefusesAStreamWhoseFetchStoppedPartWay() {
        PipelineDefinition def = PipelineRunHarness.definition(
                PipelineRunHarness.stream("t", SyncMode.FULL_REFRESH_OVERWRITE, COLUMNS, null, null));
        PipelineService service = pressing(def,
                PipelineRunStream.builder().streamTable("t").rawPages(1).rawComplete(false).build());

        assertThatThrownBy(() -> service.replay("user1", 1L, 4L))
                .isInstanceOf(BusinessException.class).hasMessageContaining("끝까지 받지 못해");
    }

    @Test
    void aReplayPressTakesAStreamWhoseCompleteFetchKeptNoPage() {
        PipelineDefinition def = PipelineRunHarness.definition(
                PipelineRunHarness.stream("t", SyncMode.FULL_REFRESH_OVERWRITE, COLUMNS, null, null),
                PipelineRunHarness.stream("u", SyncMode.FULL_REFRESH_OVERWRITE, COLUMNS, null, null));
        PipelineService service = pressing(def,
                PipelineRunStream.builder().streamTable("t").rawPages(0).rawComplete(true).build(),
                PipelineRunStream.builder().streamTable("u").rawPages(2).rawComplete(true).build());

        assertThat(service.replay("user1", 1L, 4L)).isEqualTo(7L);
        assertThat(service.replay("user1", 1L, 4L, "t")).isEqualTo(7L);
    }

    @Test
    void aReplayLoadsNoRecordsForAStreamThatEndedEmptyAndLoadsTheOthers() throws SQLException {
        PipelineDefinition def = PipelineRunHarness.definition(
                PipelineRunHarness.stream("t", SyncMode.FULL_REFRESH_OVERWRITE, COLUMNS, null, null),
                PipelineRunHarness.stream("u", SyncMode.FULL_REFRESH_OVERWRITE, COLUMNS, null, null));
        PipelineRun first = h.willBeEmptySlice("013").willFetch("{\"code\":\"a\",\"seq\":1}\n").run(def);
        assertThat(h.result(first, "t").getRawPages()).isZero();
        h.willFetch("{\"code\":\"x\",\"seq\":2}\n").willFetch("{\"code\":\"y\",\"seq\":2}\n").run(def);

        PipelineRun replay = h.replay(def, first);

        assertThat(replay.getState()).as(replay.getFailureReason()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.rows("SELECT code FROM demo.t")).isEmpty();
        assertThat(h.rows("SELECT code FROM demo.u")).containsExactly("a");
    }

    // 실행 4 의 Stream 들이 이 원본을 남긴 Pipeline 1 — 누름이 지나가면 실행 7 이 시작한다.
    private static PipelineService pressing(PipelineDefinition def, PipelineRunStream... kept) {
        PipelineRepository pipelines = mock(PipelineRepository.class);
        PipelineRunRepository runs = mock(PipelineRunRepository.class);
        PipelineRunStreamRepository runStreams = mock(PipelineRunStreamRepository.class);
        PipelineDefinitionStore store = mock(PipelineDefinitionStore.class);
        PipelineRunner runner = mock(PipelineRunner.class);
        when(pipelines.findById(1L)).thenReturn(Optional.of(Pipeline.builder().pipelineId(1L).build()));
        when(runs.findById(4L)).thenReturn(Optional.of(PipelineRun.builder().pipelineRunId(4L).pipelineId(1L)
                .state(PipelineRunState.FAILED).rawKept(true).build()));
        when(runStreams.findByPipelineRunIdOrderByPipelineRunStreamIdAsc(4L)).thenReturn(List.of(kept));
        when(store.read(1L)).thenReturn(def);
        when(runner.start(anyLong(), any())).thenReturn(Optional.of(7L));
        return new PipelineService(pipelines, runs, runStreams, null, null, null, null, store, null, runner, null,
                null, null, null, null, null, null, null, null);
    }
}
