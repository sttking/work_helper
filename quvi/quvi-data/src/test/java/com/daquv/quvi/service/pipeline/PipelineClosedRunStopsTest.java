package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineRunState;
import com.daquv.quvi.dto.pipeline.PipelineRunTrigger;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.entity.PipelineRun;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * invariant — a run closed as UNKNOWN while its thread still goes stops at the next step it takes: wherever the closure
 * reaches it, it never moves the cursor, and it never swaps a table unless the closure came after that swap. A later
 * run loads past whatever the stopped run left.
 *
 * Rule: DP-I5
 */
class PipelineClosedRunStopsTest {

    private static final List<Column> COLUMNS = List.of(
            Column.of("code", NeutralType.TEXT, 5, null, null, null, null),
            Column.of("seq", NeutralType.BIGINT, null, null, null, null, null));
    private static final PipelineDefinition DEF = PipelineRunHarness.definition(
            PipelineRunHarness.stream("events", SyncMode.INCREMENTAL_APPEND, COLUMNS, null, "seq"));
    private static final String FIRST = "{\"code\":\"a\",\"seq\":1}\n{\"code\":\"b\",\"seq\":2}\n";
    private static final String NEXT = "{\"code\":\"c\",\"seq\":3}\n";

    private static void runOwned(PipelineRunHarness h, long runId, PipelineRunner.Ownership owned) {
        PipelineRun r = PipelineRun.builder().pipelineRunId(runId).pipelineId(h.pipeline.getPipelineId())
                .trigger(PipelineRunTrigger.SCHEDULE).runDate(LocalDate.of(2026, 12, 1))
                .state(PipelineRunState.RUNNING).startedAt(LocalDateTime.now()).build();
        h.runner.runOnce(h.pipeline, DEF, r, null,
                new PipelineRunner.RunContext("user1", PipelineRunTrigger.SCHEDULE, null, null, owned));
    }

    @Test
    void whereverTheClosureReachesItTheRunStopsWithoutMovingTheCursor() throws SQLException {
        try (PipelineRunHarness h = new PipelineRunHarness()) {
            h.willFetch(FIRST).run(DEF);
            // 닫힘이 k 번째 물음에 닿는 실행을 k = 0 부터 돌린다 — 묻는 자리가 늘어도 시험이 따라간다. 그만두지 않은 첫 k 는 실행이
            // 할 일을 다 한 뒤다.
            int stops = 0;
            for (int held = 0; held < 20; held++, stops++) {
                AtomicInteger asked = new AtomicInteger();
                int answered = held;
                h.willFetch(NEXT);
                List<String> before = h.rows("SELECT code FROM demo.events ORDER BY seq");
                try {
                    runOwned(h, 200 + held, () -> asked.incrementAndGet() <= answered);
                    break;
                } catch (PipelineRunFailure stopped) {
                    assertThat(stopped).as("closed after %d checks", held)
                            .hasMessageContaining(PipelineRunner.Ownership.LOST);
                }
                assertThat(h.cursor("events")).as("closed after %d checks", held).isEqualTo("2");
                assertThat(before).containsExactly("a", "b");
            }
            // 받기·싣기·바꿔 끼우기·cursor 옮기기 앞에서 묻는다. 마지막으로 그만둔 자리는 바꿔 끼운 뒤, cursor 를 옮기기 전이다.
            assertThat(stops).isGreaterThanOrEqualTo(4);

            PipelineRun later = h.willFetch(NEXT).run(DEF);

            assertThat(later.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
            assertThat(h.rows("SELECT code FROM demo.events ORDER BY seq")).containsExactly("a", "b", "c");
            assertThat(h.cursor("events")).isEqualTo("3");
        }
    }
}
