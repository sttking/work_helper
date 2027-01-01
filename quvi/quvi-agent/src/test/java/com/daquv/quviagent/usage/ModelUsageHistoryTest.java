package com.daquv.quviagent.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.time.Instant;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.OrchestratorEvent.ModelTokens;
import com.daquv.quviagent.adapter.event.OrchestratorEvent.ModelTokens.Count;
import com.daquv.quviagent.adapter.event.OrchestratorEvent.ModelTokens.Model;
import com.daquv.quviagent.store.SessionStore;

/**
 * invariant — the tokens of each model are counted once: a call by what it used, a running total by what it grew by since the
 * last one, never the past of a conversation whose earlier total is not known; a turn of a conversation is counted as it runs, and
 * goes on when the count cannot be written.
 *
 * Rule: AGH-I44
 */
@SpringBootTest
class ModelUsageHistoryTest {

    private static final Instant T = Instant.parse("2026-12-19T03:20:00Z");

    @Autowired
    private ModelUsageHistory history;
    @Autowired
    private SessionStore store;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private QuringModelUsageRepository modelRows;
    @Autowired
    private QuringSessionModelUsageRepository totalRows;

    @BeforeEach
    void fresh() {
        jdbc.update("DELETE FROM quring_model_usage");
        jdbc.update("DELETE FROM quring_session_model_usage");
    }

    private void total(Count count, long input, long output) {
        history.record("c-1", new ModelTokens("claude", count, List.of(new Model("m", input, input / 2, output))), T);
    }

    private List<String> hours() {
        return jdbc.query("SELECT orchestrator, model_nm, input_tokens, cached_input_tokens, output_tokens"
                + " FROM quring_model_usage ORDER BY orchestrator, model_nm, bucket_start",
                (rs, n) -> String.join(" ", rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5)));
    }

    @Test
    void callsAddUpByModelAndHour() {
        history.record("c-1", ModelTokens.call("native", "m", 100, 40, 10), T);
        history.record("c-2", ModelTokens.call("native", "m", 50, 0, 5), T.plusSeconds(60));
        history.record("c-2", ModelTokens.call("codex", null, 7, 0, 1), T);
        history.record("c-2", ModelTokens.call("native", "m", 1, 0, 1), T.plusSeconds(3600));

        assertThat(hours()).containsExactly("codex unknown 7 0 1", "native m 150 40 15", "native m 1 0 1");
    }

    @Test
    void aCountThatGetsNoConnectionDoesNotStopTheTurn() {
        ModelUsageHistory down = new ModelUsageHistory(modelRows, totalRows, new NoConnection());

        assertThatCode(() -> down.record("c-1", ModelTokens.call("native", "m", 100, 40, 10), T)).doesNotThrowAnyException();
        assertThat(hours()).isEmpty();
    }

    @Test
    void callsOfSeveralInstancesAtOnceAreAllCounted() {
        IntStream.range(0, 16).parallel().forEach(
                i -> history.record("c-" + i, ModelTokens.call("native", "m", 10, 0, 1), T));

        assertThat(hours()).containsExactly("native m 160 0 16");
    }

    @Test
    void aRunningTotalCountsWhatItGrewBy() {
        total(Count.RUNNING_FROM_ZERO, 100, 10);
        total(Count.RUNNING, 160, 15);
        total(Count.RUNNING, 0, 0);
        total(Count.RUNNING, 180, 20);

        assertThat(hours()).containsExactly("claude m 180 90 20");
    }

    @Test
    void theFirstTotalOfAResumedConversationIsOnlyTheMeasureOfTheNext() {
        total(Count.RUNNING, 9_000, 900);
        assertThat(hours()).isEmpty();

        total(Count.RUNNING, 9_100, 910);
        assertThat(hours()).containsExactly("claude m 100 50 10");
    }

    @Test
    void aTotalThatStartsOverIsCountedFromZero() {
        total(Count.RUNNING_FROM_ZERO, 100, 10);
        total(Count.RUNNING, 30, 3);

        assertThat(hours()).containsExactly("claude m 130 65 13");
    }

    @Test
    void aTurnOfAConversationIsCountedAsItRuns() {
        String session = "conv-model-usage-" + System.nanoTime();
        store.open(session, null, "native", "ada");
        var log = store.beginWorkflow(session, "w-model-usage", "ada", event -> { });
        log.emit(new OrchestratorEvent.WorkflowStarted("w-model-usage"));
        log.emit(new OrchestratorEvent.Usage("w-model-usage", 10, 5, 15, ModelTokens.call("native", "m", 10, 0, 5)));

        assertThat(hours()).containsExactly("native m 10 0 5");
    }
}
