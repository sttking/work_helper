package com.daquv.quvi.service.workflow;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.service.workflow.GenerationRequestFormatter;
import com.daquv.quvi.entity.Generation;
import com.daquv.quvi.entity.Node;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.dto.tool.ConversationMessage;
import com.daquv.quvi.dto.tool.ResponseFormatDto;
import com.daquv.quvi.repository.GenerationRepository;
import com.daquv.quvi.repository.NodeRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.TextStoreService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — 한 turn 판독의 입출력. workflowId 를 주면 node 가 일어난 순서로,
 *          각 node 의 generation 이 채워진 채 나온다(호출자가 트랜잭션 밖에서 순회한다).
 *          generation id 로 그 node 를 되짚을 수 있어야 상세 화면이 남의 발화를 못 훔쳐본다.
 */
class WorkflowTraceReaderTest extends BaseIntegrationTest {

    private static final String WORKFLOW_ID = "trace-wf-001";
    private static final String EARLY_GENERATION_ID = "trace-gen-early";

    @Autowired private WorkflowTraceReader workflowTraceReader;
    @Autowired private WorkflowRepository workflowRepository;
    @Autowired private NodeRepository nodeRepository;
    @Autowired private GenerationRepository generationRepository;
    @Autowired private TextStoreService textStoreService;

    @PersistenceContext private EntityManager entityManager;

    @BeforeEach
    void seed() {
        LocalDateTime early = LocalDateTime.of(2026, 1, 1, 10, 0);
        LocalDateTime late = LocalDateTime.of(2026, 1, 1, 11, 0);

        Workflow workflow = workflowRepository.save(Workflow.builder()
                .workflowId(WORKFLOW_ID)
                .userId("trace-user")
                .workflowStart(early)
                .workflowStatus(WorkflowStatus.completed)
                .build());

        Node first = nodeRepository.save(Node.builder()
                .nodeId("trace-node-first")
                .workflow(workflow)
                .nodeName("먼저 돈 node")
                .nodeStatus(Node.NodeStatus.completed)
                .nodeStart(early)
                .nodeEnd(early.plusMinutes(5))
                .build());
        Node second = nodeRepository.save(Node.builder()
                .nodeId("trace-node-second")
                .workflow(workflow)
                .nodeName("나중 돈 node")
                .nodeStatus(Node.NodeStatus.completed)
                .nodeStart(late)
                .nodeEnd(late.plusMinutes(5))
                .build());

        generationRepository.save(Generation.builder()
                .id(EARLY_GENERATION_ID)
                .node(first)
                .model("test-model")
                .generationStart(early)
                .generationEnd(early.plusMinutes(1))
                .build());
        generationRepository.save(Generation.builder()
                .id("trace-gen-late")
                .node(second)
                .model("test-model")
                .generationStart(late)
                .generationEnd(late.plusMinutes(1))
                .build());

        textStoreService.write(TextStoreEntityType.NODE, first.getNodeId(), "nodeStateJson", "{\"a\":1}");
        textStoreService.write(TextStoreEntityType.GENERATION, EARLY_GENERATION_ID, "prompt", "물어본 것");

        entityManager.flush();
        entityManager.clear();
    }

    @Test
    @DisplayName("node 는 일어난 순서로, generation 이 채워진 채 나온다")
    void nodesComeInOrderWithGenerations() {
        List<Node> nodes = workflowTraceReader.nodesOf(WORKFLOW_ID);

        assertThat(nodes).hasSize(2);
        assertThat(nodes.get(0).getNodeName()).isEqualTo("먼저 돈 node");
        assertThat(nodes.get(1).getNodeName()).isEqualTo("나중 돈 node");
        assertThat(nodes).allSatisfy(n -> assertThat(n.getGenerations()).hasSize(1));
    }

    @Test
    @DisplayName("없는 발화는 예외가 아니라 빈 목록이다")
    void unknownWorkflowIsEmpty() {
        assertThat(workflowTraceReader.nodesOf("그런발화없음")).isEmpty();
    }

    @Test
    @DisplayName("generation 으로 그 node 를 되짚는다")
    void generationResolvesToItsNode() {
        assertThat(workflowTraceReader.nodeOfGeneration(EARLY_GENERATION_ID))
                .get()
                .extracting(Node::getNodeId)
                .isEqualTo("trace-node-first");
        assertThat(workflowTraceReader.nodeOfGeneration("그런generation없음")).isEmpty();
    }

    @Test
    @DisplayName("본문 없이 있고/없고만 묻는 길이 본문 읽기와 같은 답을 준다")
    void presenceMatchesContent() {
        assertThat(workflowTraceReader.nodeIdsWithState(
                List.of("trace-node-first", "trace-node-second")))
                .containsExactly("trace-node-first");
        assertThat(workflowTraceReader.nodeState("trace-node-first")).isEqualTo("{\"a\":1}");

        assertThat(workflowTraceReader.generationIdsWithPrompt(
                List.of(EARLY_GENERATION_ID, "trace-gen-late")))
                .containsExactly(EARLY_GENERATION_ID);
        assertThat(workflowTraceReader.generationIdsWithOutput(
                List.of(EARLY_GENERATION_ID, "trace-gen-late")))
                .isEmpty();

        GenerationView legacy = workflowTraceReader.viewOf(EARLY_GENERATION_ID);
        assertThat(legacy.format()).isEqualTo(GenerationView.LEGACY);
        assertThat(legacy.promptText()).isEqualTo("물어본 것");
        assertThat(legacy.output()).isNull();
        assertThat(legacy.input().messages()).isEmpty();
    }

    @Test
    @DisplayName("필드로 저장된 기록은 표지(messages)만으로 있다고 답하고, 같은 글을 다시 만든다")
    void structuredGenerationIsFoundByItsMessagesField() {
        textStoreService.writeBatchFields(TextStoreEntityType.GENERATION, "trace-gen-late", Map.of(
                "systemPrompt", "시스템 지시",
                "messages", "[{\"role\":\"user\",\"content\":\"질문입니다\"}]",
                "responseFormat", "{\"name\":\"answer\",\"schema\":{\"type\":\"object\"}}"));
        Generation late = generationRepository.findById("trace-gen-late").orElseThrow();
        late.setToolChoice("specific(ExecuteSql)");
        entityManager.flush();
        entityManager.clear();

        assertThat(workflowTraceReader.generationIdsWithPrompt(List.of(EARLY_GENERATION_ID, "trace-gen-late")))
                .containsExactlyInAnyOrder(EARLY_GENERATION_ID, "trace-gen-late");
        GenerationView view = workflowTraceReader.viewOf("trace-gen-late");
        assertThat(view.format()).isEqualTo(GenerationView.STRUCTURED);
        assertThat(view.input().systemPrompt()).isEqualTo("시스템 지시");
        assertThat(view.input().messages()).hasSize(1);
        assertThat(view.input().toolChoice()).isEqualTo("specific(ExecuteSql)");
        assertThat(view.input().responseFormat()).containsEntry("name", "answer");
        assertThat(view.promptText()).isEqualTo(GenerationRequestFormatter.format("시스템 지시",
                List.of(ConversationMessage.user("질문입니다")), null, "specific(ExecuteSql)",
                ResponseFormatDto.builder().name("answer").schema(Map.of("type", "object")).build()));
    }

    @Test
    @DisplayName("루프의 직전 호출은 base 이름이 같은 Node 의 Generation 을 시작 순서로 늘어놓은 바로 앞 것이다")
    void previousGenerationIsTheOneBeforeInTheSameLoop() {
        Workflow workflow = workflowRepository.findById(WORKFLOW_ID).orElseThrow();
        LocalDateTime t = LocalDateTime.of(2026, 1, 1, 12, 0);
        Node a = nodeRepository.save(Node.builder().nodeId("loop-a").workflow(workflow)
                .nodeName("orchestrator - LoadTools").nodeStatus(Node.NodeStatus.completed).nodeStart(t).build());
        Node b = nodeRepository.save(Node.builder().nodeId("loop-b").workflow(workflow)
                .nodeName("orchestrator - ExecuteSql").nodeStatus(Node.NodeStatus.completed)
                .nodeStart(t.plusMinutes(1)).build());
        generationRepository.save(Generation.builder().id("loop-gen-a").node(a).generationStart(t).build());
        generationRepository.save(Generation.builder().id("loop-gen-b").node(b)
                .generationStart(t.plusMinutes(1)).build());
        entityManager.flush();
        entityManager.clear();

        assertThat(workflowTraceReader.previousGenerationId(WORKFLOW_ID, "loop-gen-b")).contains("loop-gen-a");
        assertThat(workflowTraceReader.previousGenerationId(WORKFLOW_ID, "loop-gen-a")).isEmpty();
        // 이름이 다른 Node 의 Generation 은 같은 루프가 아니다
        assertThat(workflowTraceReader.previousGenerationId(WORKFLOW_ID, "trace-gen-late")).isEmpty();
    }
}
