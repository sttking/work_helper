package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Stream;
import com.daquv.quvi.dto.pipeline.PipelineRunState;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.entity.PipelineRun;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * invariant — 행 조건이 참이 아닌 레코드는 싣지 않고 격리하지도 않으며, 실행 기록이 Stream 과 실행마다 그 수를 받은 수와 따로 남긴다.
 * 걸러진 레코드는 격리 한도에 들지 않아, 한도 0 인 Stream 도 성공한다. 칸 식이 만든 값과 자연키가 대상 테이블에 실린다. DB 원천의 식은
 * 결과 칸 이름을 대소문자 없이 읽는다.
 * Rule: DP-I25
 */
class PipelineRowFilterRunTest {

    private static final List<Column> COLUMNS = List.of(
            new Column("id", NeutralType.TEXT, 20, null, null, null, null, null, null, null, "CODE || '-' || qty"),
            Column.of("code", NeutralType.TEXT, 5, null, null, null, null),
            Column.of("qty", NeutralType.INTEGER, null, null, null, null, null),
            new Column("size", NeutralType.TEXT, 10, null, null, null, null, null, null, null,
                    "CASE WHEN qty > 1 THEN 'many' ELSE 'one' END"));
    private static final String PAGE = "{\"code\":\"a\",\"qty\":1}\n{\"code\":\"b\",\"qty\":null}\n"
            + "{\"code\":\"c\",\"qty\":3}\n{\"code\":\"d\",\"qty\":\"\"}\n";

    private final PipelineRunHarness h = new PipelineRunHarness();

    PipelineRowFilterRunTest() throws SQLException {
    }

    @AfterEach
    void close() throws SQLException {
        h.close();
    }

    @Test
    void recordsTheRowFilterLeavesOutAreCountedApartAndTheRestLoadWithTheirComputedColumns() throws SQLException {
        Stream base = PipelineRunHarness.stream("sales", SyncMode.FULL_REFRESH_OVERWRITE, COLUMNS, List.of("id"), null);
        Stream s = new Stream(base.table(), base.syncMode(), base.http(), base.statement(), base.columns(),
                base.keyColumns(), base.cursorColumn(), base.cursorInitial(), base.dateColumn(),
                base.schemaChangePolicy(), base.quarantineMaxCount(), base.quarantineMaxPercent(),
                base.rowDropLimitPercent(), base.children(), base.slicing(), null, "QTY IS NOT NULL", true);

        PipelineRun run = h.willFetch(PAGE).run(PipelineRunHarness.definition(s));

        assertThat(run.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        assertThat(h.rows("SELECT id || ':' || size FROM demo.sales ORDER BY id")).containsExactly("a-1:one", "c-3:many");
        assertThat(h.result(run, "sales").getRowsFetched()).isEqualTo(4L);
        assertThat(h.result(run, "sales").getRowsFiltered()).isEqualTo(2L);
        assertThat(h.result(run, "sales").getRowsQuarantined()).isZero();
        assertThat(run.getRowsFiltered()).isEqualTo(2L);
        assertThat(h.quarantined).isEmpty();
    }
}
