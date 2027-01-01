package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineRunState;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.entity.PipelineRun;
import com.daquv.quvi.service.audit.AuditLogService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

/**
 * invariant — 바꿔 끼우며 남길 수를 넘은 세대를 실행이 대상에서 지우면, 지운 세대마다 그 실행의 다른 줄과 같은 Actor 로 Audit Log
 * 줄이 남는다. 지운 세대가 없으면 지운 줄도 없다.
 * Rule: DP-C1
 */
class PipelineDroppedGenerationAuditLineTest {

    private static final PipelineDefinition DEFINITION = PipelineRunHarness.definition(PipelineRunHarness.stream("sales",
            SyncMode.FULL_REFRESH_OVERWRITE, List.of(Column.of("code", NeutralType.TEXT, 10, null, null, null, null)),
            null, null));

    private final PipelineRunHarness h = new PipelineRunHarness();
    // "actor target summary" — 지운 일의 Audit Log 줄.
    private final List<String> drops = new ArrayList<>();
    private final List<String> swapActors = new ArrayList<>();

    PipelineDroppedGenerationAuditLineTest() throws SQLException {
        AuditLogService audit = mock(AuditLogService.class);
        doAnswer(inv -> {
            if ("pipeline.drop".equals(inv.getArgument(1))) {
                drops.add(inv.getArgument(0) + " " + inv.getArgument(2) + " " + inv.getArgument(5));
            }
            if ("pipeline.swap".equals(inv.getArgument(1))) swapActors.add(inv.getArgument(0));
            return null;
        }).when(audit).recordAs(anyString(), anyString(), anyString(), anyBoolean(), any(), any());
        h.runner.wire(null, null, null, audit, null);
    }

    @AfterEach
    void close() throws SQLException {
        h.close();
    }

    @Test
    void aGenerationPastTheKeptNumberLeavesADropLineWithTheRunsActor() {
        ReflectionTestUtils.setField(h.runner, "generations", 1);

        load();
        load();
        assertThat(drops).isEmpty();

        PipelineRun third = load();
        assertThat(drops).containsExactly(swapActors.get(2) + " demo.sales_qg0 pipeline=" + third.getPipelineId()
                + " run=" + third.getPipelineRunId());
    }

    @Test
    void keepingNoGenerationRecordsTheReplacedTableAsDropped() {
        ReflectionTestUtils.setField(h.runner, "generations", 0);

        load();
        assertThat(drops).isEmpty();

        PipelineRun second = load();
        assertThat(drops).containsExactly(swapActors.get(1) + " demo.sales_qpo pipeline=" + second.getPipelineId()
                + " run=" + second.getPipelineRunId());
    }

    @Test
    void aReplacedTableTheNextRunDropsIsRecordedByThatRun() {
        ReflectionTestUtils.setField(h.runner, "generations", 0);
        load();
        h.targetConnection = c -> FailingConnection.failing(c,
                sql -> sql.startsWith("DROP TABLE") && sql.contains("sales_qpo"), "HY000");
        load();
        assertThat(drops).isEmpty();

        h.targetConnection = c -> c;
        PipelineRun third = load();
        String line = swapActors.get(2) + " demo.sales_qpo pipeline=" + third.getPipelineId() + " run="
                + third.getPipelineRunId();
        // 앞 실행이 남긴 것과 이 실행이 바꿔 끼우며 비켜 둔 것 — 둘 다 이 실행이 지웠다.
        assertThat(drops).containsExactly(line, line);
    }

    private PipelineRun load() {
        PipelineRun run = h.willFetch("{\"code\":\"a\"}\n").run(DEFINITION);
        assertThat(run.getState()).isEqualTo(PipelineRunState.SUCCEEDED);
        return run;
    }
}
