package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Stream;
import com.daquv.quvi.dto.pipeline.PipelineRunState;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.service.audit.AuditLogService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

/**
 * invariant — 실행이 목록에서 빠진 이어받은 테이블을 다시 올리면 Audit Log 는 그것을 이어받은 일로 남기고 만든 일로 남기지 않는다 —
 * 그 테이블은 다른 이가 만들었다. 이어받은 테이블이 사라져 실행이 새로 만든 때만 만든 일이다.
 * Rule: DP-C1
 */
class PipelineAdoptedTableAuditLineTest {

    private static final List<Column> COLUMNS = List.of(
            Column.of("code", NeutralType.TEXT, 10, null, null, null, null));

    private final PipelineRunHarness h = new PipelineRunHarness();
    // "action target" — 이 실행이 남긴 Audit Log 줄.
    private final List<String> lines = new ArrayList<>();

    PipelineAdoptedTableAuditLineTest() throws SQLException {
        AuditLogService audit = mock(AuditLogService.class);
        doAnswer(inv -> lines.add(inv.getArgument(1) + " " + inv.getArgument(2)))
                .when(audit).recordAs(anyString(), anyString(), anyString(), anyBoolean(), any(), any());
        h.runner.wire(null, null, null, audit, null);
    }

    @AfterEach
    void close() throws SQLException {
        h.close();
    }

    @Test
    void anAdoptedTableFoundOffTheListIsRecordedAsAdoptedNotCreated() throws SQLException {
        exec("CREATE SCHEMA demo");
        exec("CREATE TABLE demo.sales (code VARCHAR(40))");

        assertThat(h.willFetch("{\"code\":\"a\"}\n").run(definition()).getState()).isEqualTo(PipelineRunState.SUCCEEDED);

        assertThat(lines).contains("pipeline.adopt demo.sales").doesNotContain("pipeline.create demo.sales");
    }

    @Test
    void anAdoptedTableThatIsGoneIsRecordedAsCreated() {
        assertThat(h.willFetch("{\"code\":\"a\"}\n").run(definition()).getState()).isEqualTo(PipelineRunState.SUCCEEDED);

        assertThat(lines).contains("pipeline.create demo.sales").doesNotContain("pipeline.adopt demo.sales");
    }

    private static PipelineDefinition definition() {
        Stream s = PipelineRunHarness.stream("sales", SyncMode.FULL_REFRESH_OVERWRITE, COLUMNS, null, null);
        return PipelineRunHarness.definition(new Stream(s.table(), s.syncMode(), s.http(), s.statement(), s.columns(),
                s.keyColumns(), s.cursorColumn(), s.cursorInitial(), s.dateColumn(), s.schemaChangePolicy(),
                s.quarantineMaxCount(), s.quarantineMaxPercent(), s.rowDropLimitPercent(), s.children(), s.slicing(),
                true));
    }

    private void exec(String sql) throws SQLException {
        try (Statement st = h.conn.createStatement()) {
            st.execute(sql);
        }
    }
}
