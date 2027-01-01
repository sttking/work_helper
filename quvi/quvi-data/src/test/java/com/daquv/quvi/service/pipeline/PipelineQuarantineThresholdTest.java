package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Stream;
import com.daquv.quvi.dto.pipeline.PipelineRunState;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.entity.PipelineRun;
import com.daquv.quvi.entity.TextStoreEntityType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * invariant — 한 실행에서 Stream 이 격리한 레코드가 한도의 건수나 받은 레코드에 대한 비율을 넘으면 그 Stream 은 아무것도 바꾸지 않고
 * 실패하며 대상은 실행 전 그대로다. 비운 한도는 0 이라 격리가 하나라도 있으면 실패한다. 한도 안이면 나머지 레코드가 실린다. 어느 쪽이든
 * 격리한 레코드는 실행 곁에 남는다.
 * Rule: DP-I11
 */
class PipelineQuarantineThresholdTest {

    private static final List<Column> COLUMNS = List.of(
            Column.of("code", NeutralType.TEXT, 5, null, null, null, null),
            Column.of("qty", NeutralType.INTEGER, null, null, null, null, null));
    private static final String GOOD = "{\"code\":\"a\",\"qty\":1}\n{\"code\":\"b\",\"qty\":2}\n";
    private static final String ONE_BAD = "{\"code\":\"c\",\"qty\":3}\n{\"code\":\"d\",\"qty\":\"many\"}\n"
            + "{\"code\":\"e\",\"qty\":5}\n";

    private final PipelineRunHarness h = new PipelineRunHarness();

    PipelineQuarantineThresholdTest() throws SQLException {
    }

    @AfterEach
    void close() throws SQLException {
        h.close();
    }

    @Test
    void withNoThresholdOneBadRecordFailsTheStreamAndTheTargetStays() throws SQLException {
        Stream s = stream(null, null);
        h.willFetch(GOOD).run(PipelineRunHarness.definition(s));

        PipelineRun run = h.willFetch(ONE_BAD).run(PipelineRunHarness.definition(s));

        assertThat(run.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(h.result(run, "sales").getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(h.rows("SELECT code FROM demo.sales ORDER BY code")).containsExactly("a", "b");
        assertThat(h.quarantined).singleElement().satisfies(q -> {
            assertThat(q.getPipelineRunId()).isEqualTo(run.getPipelineRunId());
            assertThat(q.getColumnName()).isEqualTo("qty");
            assertThat(q.getRecordNo()).isEqualTo(2);
        });
        assertThat(h.text).containsKey(TextStoreEntityType.PIPELINE_QUARANTINE + "|" + run.getPipelineRunId() + "|q"
                + h.quarantined.get(0).getPipelineQuarantineId());
    }

    @Test
    void withinTheCountAndTheShareTheOtherRecordsLoad() throws SQLException {
        PipelineRun run = h.willFetch(ONE_BAD).run(PipelineRunHarness.definition(stream(1, 50.0)));

        assertThat(run.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.rows("SELECT code FROM demo.sales ORDER BY code")).containsExactly("c", "e");
        assertThat(h.result(run, "sales").getRowsQuarantined()).isEqualTo(1L);
        assertThat(h.quarantined).hasSize(1);
    }

    @Test
    void pastTheShareTheStreamFailsEvenWithinTheCount() throws SQLException {
        Stream s = stream(5, 10.0);
        h.willFetch(GOOD).run(PipelineRunHarness.definition(s));

        PipelineRun run = h.willFetch(ONE_BAD).run(PipelineRunHarness.definition(s));

        assertThat(run.getState()).isEqualTo(PipelineRunState.FAILED);
        assertThat(h.rows("SELECT code FROM demo.sales ORDER BY code")).containsExactly("a", "b");
        assertThat(h.quarantined).hasSize(1);
    }

    private static Stream stream(Integer maxCount, Double maxPercent) {
        return PipelineRunHarness.thresholds(PipelineRunHarness.stream("sales", SyncMode.FULL_REFRESH_OVERWRITE, COLUMNS,
                null, null), maxCount, maxPercent);
    }
}
