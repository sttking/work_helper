package com.daquv.quvi.service.workflow;

import com.daquv.quvi.entity.Node;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.WorkflowFixtures;
import com.daquv.quvi.repository.NodeRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.atrest.StoredValueCipher;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.atrest.SecretCipher;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import static com.daquv.quvi.fixture.TestConstants.*;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Purpose: invariant — `NodeService` 가 Node 를 4계층 1:N 누적 모델
 *          (`Session(1)→Workflow→Node→Generation`) 에 맞춰 생성/전이.
 *            (1) createNode: workflow 부착 + status `active` + `nodeStart` 설정.
 *                workflow 미존재 시 BusinessException (fail-fast — orphan node 차단).
 *            (2) completeNode: active → completed + `nodeEnd` 설정. nodeName overload 시
 *                이름 갱신도 함께.
 *            (3) markNodeError: active → error + `nodeEnd` 설정.
 *
 *          Purpose: refactor-safety — `completeNode` 가 node 없을 때 silent no-op (fire-and-
 *          forget — completion 핸들러 자체가 깨지면 안 됨, workflow 의 complete 와 같은 정책).
 */
@ExtendWith(MockitoExtension.class)
public class QuviNodeServiceTest {

    @Mock
    private NodeRepository nodeRepository;

    @Mock
    private WorkflowRepository workflowRepository;

    @Mock
    private TextStoreService textStoreService;

    // mock 이 아니라 실물이다 — mock 이면 seal/open 이 null 을 돌려줘 state 가 통째로 사라진다.
    // 키를 주입하지 않은 SecretCipher 는 평문 passthrough 라, 이 테스트가 보는
    // 문자열은 at-rest 암호화 도입 전과 같다.
    @Spy
    private StoredValueCipher storedValueCipher = new StoredValueCipher(SecretCipher.disabled());

    @Mock
    private TurnRecords turnRecords;

    @InjectMocks
    private NodeService nodeService;

    private Workflow testWorkflow;

    @BeforeEach
    public void setUp() {
        testWorkflow = WorkflowFixtures.createActiveWorkflow();
    }

    @Test
    public void testCreateNode_ValidWorkflowId_SavesNode() {
        // Given
        String workflowId = WORKFLOW_ID;
        String nodeId = NODE_ID;
        String nodeName = "extractMetrics";

        when(workflowRepository.findByWorkflowId(workflowId)).thenReturn(Optional.of(testWorkflow));
        when(nodeRepository.save(any(Node.class))).thenAnswer(inv -> inv.getArgument(0));

        // When
        nodeService.createNode(workflowId, nodeId, nodeName);

        // Then
        ArgumentCaptor<Node> captor = ArgumentCaptor.forClass(Node.class);
        verify(nodeRepository).save(captor.capture());

        Node saved = captor.getValue();
        assertThat(saved.getNodeId()).isEqualTo(nodeId);
        assertThat(saved.getNodeName()).isEqualTo(nodeName);
        assertThat(saved.getWorkflow()).isEqualTo(testWorkflow);
        assertThat(saved.getNodeStatus()).isEqualTo(Node.NodeStatus.active);
        assertThat(saved.getNodeStart()).isNotNull();
    }

    @Test
    public void testCreateNode_WorkflowNotFound_ThrowsException() {
        // Given
        String workflowId = "wf-nonexistent";
        String nodeId = "node-002";
        String nodeName = "extractFilter";

        when(workflowRepository.findByWorkflowId(workflowId)).thenReturn(Optional.empty());

        // When & Then
        assertThatThrownBy(() -> nodeService.createNode(workflowId, nodeId, nodeName))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Workflow not found");
    }

    @Test
    public void testCompleteNode_ExistingNode_SetsCompletedStatusAndState() {
        // Given
        String nodeId = "node-003";
        Map<String, Object> stateJson = new HashMap<>();
        stateJson.put("sql", "SELECT * FROM users");

        Node node = Node.builder()
                .nodeId(nodeId)
                .workflow(testWorkflow)
                .nodeName("extractMetrics")
                .nodeStatus(Node.NodeStatus.active)
                .nodeStart(LocalDateTime.now())
                .build();

        when(nodeRepository.findById(nodeId)).thenReturn(Optional.of(node));
        when(nodeRepository.save(any(Node.class))).thenAnswer(inv -> inv.getArgument(0));

        // When
        nodeService.completeNode(nodeId, stateJson);

        // Then
        assertThat(node.getNodeStatus()).isEqualTo(Node.NodeStatus.completed);
        assertThat(node.getNodeEnd()).isNotNull();
        verify(nodeRepository).save(node);
    }

    @Test
    public void testCompleteNode_WithNodeName_UpdatesNodeName() {
        // Given
        String nodeId = "node-004";
        Map<String, Object> stateJson = Map.of("result", "success");
        String newNodeName = "updatedNodeName";

        Node node = Node.builder()
                .nodeId(nodeId)
                .workflow(testWorkflow)
                .nodeName("originalName")
                .nodeStatus(Node.NodeStatus.active)
                .nodeStart(LocalDateTime.now())
                .build();

        when(nodeRepository.findById(nodeId)).thenReturn(Optional.of(node));
        when(nodeRepository.save(any(Node.class))).thenAnswer(inv -> inv.getArgument(0));

        // When
        nodeService.completeNode(nodeId, stateJson, newNodeName);

        // Then
        assertThat(node.getNodeName()).isEqualTo(newNodeName);
        assertThat(node.getNodeStatus()).isEqualTo(Node.NodeStatus.completed);
        verify(nodeRepository).save(node);
    }

    @Test
    public void testCompleteNode_NodeNotFound_NoException() {
        // Given
        String nodeId = "node-nonexistent";
        Map<String, Object> stateJson = Map.of("key", "value");

        when(nodeRepository.findById(nodeId)).thenReturn(Optional.empty());

        // When (should not throw)
        nodeService.completeNode(nodeId, stateJson);

        // Then
        verify(nodeRepository, never()).save(any());
    }

    @Test
    public void testMarkNodeError_ExistingNode_SetsErrorStatusAndMessage() {
        // Given
        String nodeId = "node-005";
        String errorMessage = "LLM API timeout";

        Node node = Node.builder()
                .nodeId(nodeId)
                .workflow(testWorkflow)
                .nodeName("extractMetrics")
                .nodeStatus(Node.NodeStatus.active)
                .nodeStart(LocalDateTime.now())
                .build();

        when(nodeRepository.findById(nodeId)).thenReturn(Optional.of(node));
        when(nodeRepository.save(any(Node.class))).thenAnswer(inv -> inv.getArgument(0));

        // When
        nodeService.markNodeError(nodeId, errorMessage);

        // Then
        assertThat(node.getNodeStatus()).isEqualTo(Node.NodeStatus.error);
        assertThat(node.getNodeEnd()).isNotNull();
        verify(nodeRepository).save(node);
    }

    // Purpose: incident — 2026-10-29 null 메시지(e.getMessage())로 markNodeError 를 부르면 Map.of 가 NPE 를
    //          던지고 호출자가 삼켜 node 가 active 로 남아, 실제 실패가 "도중에 죽음" 신호로 읽혔다 (#2551).
    @Test
    public void testMarkNodeError_NullMessage_StillMarksError() {
        String nodeId = "node-006";
        Node node = Node.builder()
                .nodeId(nodeId)
                .workflow(testWorkflow)
                .nodeName("contextCompact")
                .nodeStatus(Node.NodeStatus.active)
                .nodeStart(LocalDateTime.now())
                .build();

        when(nodeRepository.findById(nodeId)).thenReturn(Optional.of(node));
        when(nodeRepository.save(any(Node.class))).thenAnswer(inv -> inv.getArgument(0));

        nodeService.markNodeError(nodeId, null);

        assertThat(node.getNodeStatus()).isEqualTo(Node.NodeStatus.error);
        assertThat(node.getNodeEnd()).isNotNull();
        ArgumentCaptor<String> stored = ArgumentCaptor.forClass(String.class);
        verify(textStoreService).write(eq(TextStoreEntityType.NODE), eq(nodeId), eq("nodeStateJson"), stored.capture());
        assertThat(stored.getValue()).contains("Unknown error");
    }

    // Purpose: invariant — 직렬화하지 못한 node state 는 "{}" 로 completed 마감되지 않고 error 로 마감된다.
    //          빈 state 의 completed 행은 재개가 "state 없음"으로 건너뛰어 실패가 이전 node 로의 되감기로 묻힌다.
    @Test
    public void testCompleteNode_UnserializableState_MarksErrorInsteadOfEmptyState() {
        String nodeId = "node-007";
        Node node = Node.builder()
                .nodeId(nodeId)
                .workflow(testWorkflow)
                .nodeName("extractMetrics")
                .nodeStatus(Node.NodeStatus.active)
                .nodeStart(LocalDateTime.now())
                .build();
        when(nodeRepository.findById(nodeId)).thenReturn(Optional.of(node));
        when(nodeRepository.save(any(Node.class))).thenAnswer(inv -> inv.getArgument(0));

        // 기본 mapper 는 JavaTimeModule 이 없어 LocalDateTime 을 직렬화하지 못한다.
        Map<String, Object> state = new HashMap<>();
        state.put("savedAt", LocalDateTime.now());
        nodeService.completeNode(nodeId, state, "renamed");

        assertThat(node.getNodeStatus()).isEqualTo(Node.NodeStatus.error);
        assertThat(node.getNodeEnd()).isNotNull();
        ArgumentCaptor<String> stored = ArgumentCaptor.forClass(String.class);
        verify(textStoreService).write(eq(TextStoreEntityType.NODE), eq(nodeId), eq("nodeStateJson"), stored.capture());
        assertThat(stored.getValue()).isNotEqualTo("{}").contains("\"error\"").contains("직렬화 실패");
    }

    // Purpose: invariant — replaceNodeState 가 새 state 를 직렬화하지 못하면 실행 전에 찍어둔 기록을 "{}" 로 덮지 않는다.
    @Test
    public void testReplaceNodeState_UnserializableState_KeepsExistingRecord() {
        Map<String, Object> state = new HashMap<>();
        state.put("savedAt", LocalDateTime.now());

        nodeService.replaceNodeState("node-008", state);

        verify(textStoreService, never()).write(any(), anyString(), anyString(), any());
    }

    // ===== resume DB 복원 로더 (turn 끝 체크포인트) =====
    // Purpose: refactor-safety — loadLatestFinalState 가 workflowId 의 가장 늦은 turn 끝 체크포인트를 stateMap 으로
    //          복원한다 (resume DB 복원). 체크포인트 부재 시 조용한 degrade(Optional.empty).

    private Node checkpointNode(String nodeId, String nodeName) {
        return Node.builder()
                .nodeId(nodeId)
                .workflow(testWorkflow)
                .nodeName(nodeName)
                .nodeStatus(Node.NodeStatus.completed)
                .nodeStart(LocalDateTime.now().minusMinutes(1))
                .nodeEnd(LocalDateTime.now())
                .build();
    }

    @Test
    public void testLoadLatestFinalState_RestoresCheckpoint() {
        String workflowId = WORKFLOW_ID;
        when(turnRecords.latest(workflowId, TurnRecords.Kind.FINAL_STATE))
                .thenReturn(Optional.of(checkpoint(LocalDateTime.now(), "{\"inputQuestion\":\"매출 알려줘\"}")));

        Optional<NodeService.StateCheckpoint> cp = nodeService.loadLatestFinalState(workflowId);

        assertThat(cp).isPresent();
        assertThat(cp.get().stateMap()).containsEntry("inputQuestion", "매출 알려줘");
        assertThat(cp.get().savedAt()).isNotNull();
    }

    @Test
    public void testLoadLatestFinalState_NoCheckpoint_ReturnsEmpty() {
        when(turnRecords.latest(WORKFLOW_ID, TurnRecords.Kind.FINAL_STATE)).thenReturn(Optional.empty());

        assertThat(nodeService.loadLatestFinalState(WORKFLOW_ID)).isEmpty();
    }

    // Purpose: invariant — 가장 최근 turn 끝 체크포인트가 비었으면(직렬화 실패로 빈 map 을 남긴 시도) 그것도, 더 이전 시도의
    //          체크포인트도 돌려주지 않는다. 돌려주면 재개가 빈 state 나 앞 시도의 state 로 이어진다.
    @Test
    public void testLoadLatestFinalState_LatestCheckpointEmpty_ReturnsEmpty() {
        when(turnRecords.latest(WORKFLOW_ID, TurnRecords.Kind.FINAL_STATE))
                .thenReturn(Optional.of(checkpoint(LocalDateTime.now(), NodeService.EMPTY_CHECKPOINT)));

        assertThat(nodeService.loadLatestFinalState(WORKFLOW_ID)).isEmpty();
    }

    // Purpose: invariant — 직렬화하지 못한 turn 끝 state 도 기록을 남긴다(빈 map). 안 남기면 재개가 같은 workflowId 의 앞 시도
    //          체크포인트로 이어진다.
    @Test
    public void testSaveFinalState_Unserializable_LeavesEmptyCheckpoint() {
        Map<String, Object> state = new HashMap<>();
        state.put("savedAt", LocalDateTime.now());

        nodeService.saveFinalState(WORKFLOW_ID, state);

        verify(turnRecords).append(eq(WORKFLOW_ID), eq(TurnRecords.Kind.FINAL_STATE), any(), eq(NodeService.EMPTY_CHECKPOINT));
    }

    // Purpose: invariant — 마지막 state 는 turn 끝 체크포인트와 완료된 node 의 state 중 시각이 늦은 것이다. 빈 체크포인트는
    //          건너뛰고 더 이전 것을 본다 — 실패로 끝난 turn 은 turn 끝 체크포인트가 없거나 비어 있다.
    @Test
    public void testLoadLatestState_LaterTurnEndCheckpointWins() {
        Node step = checkpointNode("step-1", "SQL_AGENT");
        when(nodeRepository.findByWorkflowIdAndNodeStatusOrderByNodeStartDesc(WORKFLOW_ID, Node.NodeStatus.completed))
                .thenReturn(List.of(step));
        lenient().when(textStoreService.read(TextStoreEntityType.NODE, "step-1", "nodeStateJson"))
                .thenReturn("{\"inputQuestion\":\"step\"}");
        TurnRecords.Body later = checkpoint(LocalDateTime.now().plusSeconds(1), "{\"inputQuestion\":\"turn end\"}");
        when(turnRecords.entries(WORKFLOW_ID, TurnRecords.Kind.FINAL_STATE)).thenReturn(List.of(later.entry()));
        when(turnRecords.read(WORKFLOW_ID, later.entry().field())).thenReturn(Optional.of(later));

        assertThat(nodeService.loadLatestState(WORKFLOW_ID)).get()
                .extracting(cp -> cp.stateMap().get("inputQuestion")).isEqualTo("turn end");
    }

    @Test
    public void testLoadLatestState_EmptyCheckpointFallsBackToTheStep() {
        Node step = checkpointNode("step-1", "SQL_AGENT");
        when(nodeRepository.findByWorkflowIdAndNodeStatusOrderByNodeStartDesc(WORKFLOW_ID, Node.NodeStatus.completed))
                .thenReturn(List.of(step));
        when(textStoreService.read(TextStoreEntityType.NODE, "step-1", "nodeStateJson"))
                .thenReturn("{\"inputQuestion\":\"step\"}");
        TurnRecords.Body empty = checkpoint(LocalDateTime.now().plusSeconds(1), NodeService.EMPTY_CHECKPOINT);
        when(turnRecords.entries(WORKFLOW_ID, TurnRecords.Kind.FINAL_STATE)).thenReturn(List.of(empty.entry()));
        when(turnRecords.read(WORKFLOW_ID, empty.entry().field())).thenReturn(Optional.of(empty));

        assertThat(nodeService.loadLatestState(WORKFLOW_ID)).get()
                .extracting(cp -> cp.stateMap().get("inputQuestion")).isEqualTo("step");
    }

    private static TurnRecords.Body checkpoint(LocalDateTime at, String json) {
        String field = TurnRecords.field(TurnRecords.Kind.FINAL_STATE, at);
        return new TurnRecords.Body(new TurnRecords.Entry(TurnRecords.Kind.FINAL_STATE, field, at), json, false);
    }
}
