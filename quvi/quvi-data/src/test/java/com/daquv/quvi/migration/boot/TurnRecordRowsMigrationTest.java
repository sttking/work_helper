package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.Node;
import com.daquv.quvi.entity.StartupCorrection;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.NodeRepository;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.workflow.NodeService;
import com.daquv.quvi.service.workflow.TurnAssemblyRecord;
import com.daquv.quvi.service.workflow.TurnRecords;
import com.daquv.quvi.service.workflow.WorkflowService;
import com.daquv.quvi.service.workflow.WorkflowTraceReader;

/**
 * Purpose: invariant — 업그레이드 전 turn 의 합성 Node 행(조립 기록·검색 기록·turn 끝 체크포인트)은 그 turn 의 Workflow 기록으로
 * 옮겨진 뒤에도 같은 본문으로 읽히고, 옛 행은 Node 기록에서 사라져 실행 단계로 읽히지 않는다. 재개한 turn 은 가장 늦게 쓴
 * 기록이 그 행의 시작 시각을 기록 시각으로 들고 읽힌다. 오류로 끝난 체크포인트 행은 재개가 복원하지 않는 빈 체크포인트가 된다 —
 * 그 글을 state 로도, 앞 시도의 체크포인트로도 잇지 않는다. node state 의 옛 키를 옮기는 보정이 안 끝났으면 손대지 않는다.
 *
 * Rule: DL-A2, TR-I23
 */
class TurnRecordRowsMigrationTest extends BaseIntegrationTest {

    private static final LocalDateTime T0 = LocalDateTime.of(2026, 11, 2, 9, 30, 15);

    @Autowired private TurnRecordRowsMigration migration;
    @Autowired private TurnRecords turnRecords;
    @Autowired private TurnAssemblyRecord turnAssemblyRecord;
    @Autowired private NodeService nodeService;
    @Autowired private NodeRepository nodeRepository;
    @Autowired private WorkflowService workflowService;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(TurnRecordRowsMigration.MARKER_ID);
        done(SemanticTableStoredKeyMigration.MARKER_ID);
        done(SemanticTableStoredKeyMigration.BODIES_MARKER_ID);
    }

    @Test
    void everyOldRowIsReadFromTheWorkflowAfterTheMoveAndNoneStaysAStep() {
        String workflowId = turn();
        oldRow(workflowId, "pipelinePlan", T0, Map.of("_schema", 3, "entryType", "NL2SQL",
                "assembledNodes", List.of(), "nodeSkips", Map.of()));
        oldRow(workflowId, "finalState", T0.plusSeconds(30), Map.of("inputQuestion", "first"));
        String step = UUID.randomUUID().toString();
        nodeService.createNode(workflowId, step, "sqlAgent");
        nodeService.completeNode(step, Map.of("inputQuestion", "step"));
        oldRow(workflowId, "pipelinePlan", T0.plusMinutes(4), Map.of("_schema", 3, "entryType", "NL2SQL_RESUME",
                "assembledNodes", List.of(Map.of("type", "SQL_AGENT")), "nodeSkips", Map.of("LABEL", "no_data")));
        oldRow(workflowId, "retrieval", T0.plusMinutes(5), Map.of("calls", List.of(Map.of("domain", "table"))));
        oldRow(workflowId, "finalState", T0.plusMinutes(5), Map.of("inputQuestion", "resumed"));

        assertThat(migration.migrate()).isEqualTo(5);

        TurnAssemblyRecord.Assembly latest = turnAssemblyRecord.latest(workflowId).orElseThrow();
        assertThat(latest.recordedAt()).isEqualTo(T0.plusMinutes(4));
        assertThat(latest.body().path("entryType").asText()).isEqualTo("NL2SQL_RESUME");
        assertThat(turnAssemblyRecord.latestNodeSkips(workflowId)).containsExactly(Map.entry("LABEL", "no_data"));
        assertThat(turnRecords.latest(workflowId, TurnRecords.Kind.RETRIEVAL).orElseThrow().text()).contains("table");
        assertThat(nodeService.loadLatestFinalState(workflowId).orElseThrow().stateMap())
                .containsEntry("inputQuestion", "resumed");
        assertThat(turnRecords.entries(workflowId)).hasSize(5);
        assertThat(nodeRepository.findByWorkflowIdWithGenerations(workflowId)).extracting(Node::getNodeName)
                .containsExactly("sqlAgent");
        assertThat(startupCorrections.existsById(TurnRecordRowsMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aFailedCheckpointRowBecomesAnEmptyCheckpointNotItsErrorTextNorTheEarlierOne() {
        String workflowId = turn();
        oldRow(workflowId, "finalState", T0, Map.of("inputQuestion", "earlier attempt"));
        String failed = UUID.randomUUID().toString();
        nodeService.createNode(workflowId, failed, "finalState");
        nodeService.markNodeError(failed, "node state 직렬화 실패: x");
        Node row = nodeRepository.findById(failed).orElseThrow();
        row.setNodeStart(T0.plusMinutes(3));
        nodeRepository.saveAndFlush(row);

        migration.migrate();

        assertThat(turnRecords.latest(workflowId, TurnRecords.Kind.FINAL_STATE).orElseThrow().text())
                .isEqualTo(NodeService.EMPTY_CHECKPOINT);
        assertThat(nodeService.loadLatestFinalState(workflowId)).isEmpty();
        assertThat(textStoreService.exists(TextStoreEntityType.NODE, failed, WorkflowTraceReader.NODE_STATE_FIELD))
                .isFalse();
    }

    @Test
    void itWaitsUntilTheStoredKeyCorrectionHasMovedTheNodeStates() {
        startupCorrections.deleteById(SemanticTableStoredKeyMigration.BODIES_MARKER_ID);
        String workflowId = turn();
        oldRow(workflowId, "retrieval", T0, Map.of("calls", List.of()));

        migration.run(null);

        assertThat(nodeRepository.findByWorkflowIdWithGenerations(workflowId)).extracting(Node::getNodeName)
                .containsExactly("retrieval");
        assertThat(startupCorrections.existsById(TurnRecordRowsMigration.MARKER_ID)).isFalse();
    }

    private String turn() {
        String workflowId = UUID.randomUUID().toString();
        workflowService.initializeWorkflow(workflowId, "user1", "매출 알려줘", "NL2SQL");
        return workflowId;
    }

    // 옛 코드가 남긴 모양 — 완료된 합성 행, 본문은 node state 로 봉해 둔다.
    private void oldRow(String workflowId, String name, LocalDateTime start, Map<String, Object> body) {
        String nodeId = UUID.randomUUID().toString();
        nodeService.createNode(workflowId, nodeId, name);
        nodeService.completeNode(nodeId, new LinkedHashMap<>(body));
        Node node = nodeRepository.findById(nodeId).orElseThrow();
        node.setNodeStart(start);
        nodeRepository.saveAndFlush(node);
    }

    private void done(String marker) {
        if (!startupCorrections.existsById(marker)) {
            startupCorrections.save(StartupCorrection.builder().correctionName(marker).doneAt(LocalDateTime.now()).build());
        }
    }
}
