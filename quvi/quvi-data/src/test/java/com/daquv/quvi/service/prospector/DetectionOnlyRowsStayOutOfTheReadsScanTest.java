package com.daquv.quvi.service.prospector;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.prospector.ProspectorReads.Item;
import com.daquv.quvi.dto.prospector.ProspectorReads.Page;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.entity.WorkflowType;

/**
 * Purpose: invariant — Detection 몫만 한 읽기의 행은 Reads 탭에 나오지 않고, 그 행이 아무리 많아도 Reads 탭이 보이는 읽기·건수·토큰과
 * 목록이 잘렸다는 표시를 바꾸지 않는다. 그 행을 읽은 뒤에 거르면 최근 Detection 행이 읽는 상한을 채워 그보다 오래된 Prospector 읽기가
 * 목록에서 사라진다.
 *

 */
class DetectionOnlyRowsStayOutOfTheReadsScanTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 990_610L;

    @Autowired private ProspectorReadsService reads;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void detectionOnlyRowsFillingTheScanCapDoNotPushAnOlderProspectorReadOut() {
        LocalDateTime now = LocalDateTime.now();
        insert(List.of(ProspectorReadRecords.runId("wf-old")), now.minusHours(1));
        List<String> detectionRuns = new ArrayList<>(ProspectorReadsService.SCAN_CAP);
        for (int i = 0; i < ProspectorReadsService.SCAN_CAP; i++) {
            detectionRuns.add(ProspectorReadRecords.detectionRunId("wf-" + i));
        }
        insert(detectionRuns, now.minusMinutes(1));

        Page page = reads.list(UNIVERSE, null, 7, null, 0, 50);

        assertThat(page.items()).extracting(Item::sourceWorkflowId).containsExactly("wf-old");
        assertThat(page.total()).isEqualTo(1);
        assertThat(page.capped()).isFalse();
    }

    // 상한만큼의 행을 entity 로 저장하면 행마다 merge 조회가 붙어 느리다 — 묶어서 넣는다.
    private void insert(List<String> runIds, LocalDateTime start) {
        jdbc.batchUpdate("INSERT INTO quvi_workflow (workflow_id, universe_id, user_id, workflow_type, workflow_start,"
                        + " workflow_status) VALUES (?, ?, ?, ?, ?, ?)",
                runIds.stream().map(id -> new Object[] { id, UNIVERSE, "asker", WorkflowType.PROSPECTOR,
                        Timestamp.valueOf(start), WorkflowStatus.completed.name() }).toList());
    }
}
