package com.daquv.quvi.service.workflow;

import com.daquv.quvi.entity.Node;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.NodeRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.atrest.StoredValueCipher;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.agent.event.NodeLifecycleEvent;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.daquv.quvi.util.JsonMappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Quvi Node Service
 * Agent의 NodeService를 참고하여 작성
 * quvi_node 테이블에 node 정보를 저장하는 서비스
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NodeService {

    private final NodeRepository nodeRepository;
    private final WorkflowRepository workflowRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final TextStoreService textStoreService;
    // node state 는 재개가 되읽으므로 가리지 않는다 — 대신 저장 매체에서 읽히지 않게 한다.
    private final StoredValueCipher storedValueCipher;
    private final TurnRecords turnRecords;
    private final ObjectMapper objectMapper = JsonMappers.DEFAULT;

    /** ⚠️ workflow row 가 없으면 NOT_FOUND 로 던진다 — node 생성 전에 workflow 가 있어야 한다. */
    @Transactional
    public void createNode(String workflowId, String nodeId, String nodeName) {
        log.debug("createNode start - workflowId: {}, nodeId: {}, nodeName: {}", workflowId, nodeId,
                nodeName);

        Workflow workflow = workflowRepository.findByWorkflowId(workflowId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "Workflow not found: " + workflowId));

        Node node = Node.builder()
                .nodeId(nodeId)
                .workflow(workflow)
                .nodeName(nodeName)
                .nodeStart(LocalDateTime.now())
                .nodeStatus(Node.NodeStatus.active)
                .build();

        nodeRepository.save(node);
        publishNodeEvent(nodeId, NodeLifecycleEvent.EventType.STARTED);

        log.debug("createNode end - nodeId: {}", nodeId);
    }

    @Transactional
    public void completeNode(String nodeId, Map<String, Object> nodeStateJson) {
        completeNode(nodeId, nodeStateJson, null);
    }

    /**
     * ⚠️ node 가 없으면 <b>조용히 넘어간다</b>(warn 로그만) — trace 기록은 실행을 막지 않는다.
     * state 를 직렬화하지 못하면 completed 가 아니라 error 로 마감한다.
     *
     * @param nodeName null 이면 이름을 건드리지 않는다.
     */
    @Transactional
    public void completeNode(String nodeId, Map<String, Object> nodeStateJson, String nodeName) {
        log.debug("completeNode start - nodeId: {}, nodeName: {}", nodeId, nodeName);

        String nodeStateJsonStr;
        try {
            nodeStateJsonStr = objectMapper.writeValueAsString(nodeStateJson);
        } catch (JsonProcessingException e) {
            // "{}" 로 completed 마감하면 재개가 그 node 를 "state 없음"으로 건너뛰어, 실패가 이전 node 로의
            // 되감기로 묻힌다. error 로 마감해야 trace 에 실패가 남는다.
            log.error("node state 직렬화 실패 — error 로 마감: nodeId={}", nodeId, e);
            markNodeError(nodeId, "node state 직렬화 실패: " + e.getOriginalMessage());
            return;
        }

        Optional<Node> nodeOpt = nodeRepository.findById(nodeId);
        if (nodeOpt.isPresent()) {
            Node node = nodeOpt.get();
            textStoreService.write(
                    TextStoreEntityType.NODE, nodeId, "nodeStateJson", storedValueCipher.seal(nodeStateJsonStr));
            node.setNodeStatus(Node.NodeStatus.completed);
            node.setNodeEnd(LocalDateTime.now());
            if (nodeName != null) {
                node.setNodeName(nodeName);
            }
            nodeRepository.save(node);
            publishNodeEvent(nodeId, NodeLifecycleEvent.EventType.COMPLETED);
        } else {
            log.warn("Node not found for update: {}", nodeId);
        }

        log.debug("completeNode end - nodeId: {}", nodeId);
    }

    /**
     * 이미 종결된 node 의 상태 JSON <b>만</b> 교체한다 — status·nodeEnd·lifecycle 이벤트는 건드리지
     * 않는다. 실행 전에 찍어둔 기록에 실행 후에야 아는 값을 덧붙일 때 쓴다.
     * 새 state 를 직렬화하지 못하면 기존 기록을 그대로 둔다.
     *
     * <p>{@link #completeNode} 로 대신하면 nodeEnd 가 턴 종료 시각으로 밀려 그 node 의 소요 시간이
     * 거짓이 되고 COMPLETED 이벤트가 두 번 나간다.
     */
    @Transactional
    public void replaceNodeState(String nodeId, Map<String, Object> nodeStateJson) {
        String json;
        try {
            json = objectMapper.writeValueAsString(nodeStateJson);
        } catch (JsonProcessingException e) {
            // "{}" 로 덮으면 실행 전 기록까지 지워진다 — 덧붙이지 못한 값만 잃는 편이 낫다.
            log.error("node state 직렬화 실패 — 기존 기록 유지: nodeId={}", nodeId, e);
            return;
        }
        textStoreService.write(TextStoreEntityType.NODE, nodeId, "nodeStateJson", storedValueCipher.seal(json));
    }

    /** @param errorMessage null 이면 "Unknown error" 로 기록한다. */
    @Transactional
    public void markNodeError(String nodeId, String errorMessage) {
        log.debug("markNodeError start - nodeId: {}", nodeId);

        // null 이면 trace 의 node state 에 실패 문구 없이 "error": null 만 남는다.
        String message = errorMessage != null ? errorMessage : "Unknown error";
        String errorJson = objectMapper.createObjectNode().put("error", message).toString();

        Optional<Node> nodeOpt = nodeRepository.findById(nodeId);
        if (nodeOpt.isPresent()) {
            Node node = nodeOpt.get();
            textStoreService.write(
                    TextStoreEntityType.NODE, nodeId, "nodeStateJson", storedValueCipher.seal(errorJson));
            node.setNodeStatus(Node.NodeStatus.error);
            node.setNodeEnd(LocalDateTime.now());
            nodeRepository.save(node);
            publishNodeEvent(nodeId, NodeLifecycleEvent.EventType.ERROR);
        } else {
            log.warn("Node not found for error update: {}", nodeId);
        }

        log.debug("markNodeError end - nodeId: {}", nodeId);
    }

    /**
     * 한 Workflow 의 state 체크포인트 — 역직렬화된 stateMap + 저장 시각.
     * 인메모리 캐시 miss / 실패 turn 재개에서 공유 DB 로 상태를 복원하는 데 사용.
     */
    public record StateCheckpoint(Map<String, Object> stateMap, LocalDateTime savedAt) {}

    /** 읽는 쪽이 "체크포인트 없음" 으로 받는 turn 끝 체크포인트 — 그 시도가 남긴 state 를 잃었다는 사실만 남긴다. */
    public static final String EMPTY_CHECKPOINT = "{}";

    /** {@link #loadLatestState} 가 훑는 최근 체크포인트 수 상한. */
    private static final int LATEST_STATE_SCAN_LIMIT = 10;

    /**
     * turn 끝의 state 체크포인트를 그 turn 의 기록({@link TurnRecords.Kind#FINAL_STATE})으로 남긴다. 직렬화하지 못하면 빈 map
     * 을 남긴다 — 아무것도 안 남기면 재개가 같은 workflowId 의 앞 시도 체크포인트로 이어진다.
     */
    public void saveFinalState(String workflowId, Map<String, Object> stateMap) {
        String json;
        try {
            json = objectMapper.writeValueAsString(stateMap);
        } catch (JsonProcessingException e) {
            log.error("최종 state 직렬화 실패 — 빈 체크포인트로 남긴다: workflowId={}", workflowId, e);
            json = EMPTY_CHECKPOINT;
        }
        turnRecords.append(workflowId, TurnRecords.Kind.FINAL_STATE, LocalDateTime.now(), json);
    }

    /**
     * Workflow 의 가장 최근 turn 끝 체크포인트를 읽어 stateMap 으로 복원.
     * 기록 부재·복호·파싱 실패 시 {@link Optional#empty()} (조용한 degrade — 호출측이 not-found 처리).
     */
    @Transactional(readOnly = true)
    public Optional<StateCheckpoint> loadLatestFinalState(String workflowId) {
        // 가장 늦은 체크포인트가 비었거나 못 읽으면 더 이전 것으로 넘어가지 않는다 — 그건 앞 시도의 state 라 "찾을 수 없음" 으로
        // 실패하는 편이 맞다.
        return turnRecords.latest(workflowId, TurnRecords.Kind.FINAL_STATE).flatMap(this::checkpointOf);
    }

    /**
     * Workflow 의 마지막 state 체크포인트 — turn 끝의 것이든 완료된 node 의 것이든, 시각이 늦은 것. 실패로 끝난 turn 이
     * 어디까지 갔는지 읽는 유일한 경로다 (ADR {@code 0078-durable-turn-resume-scope}: turn 끝 체크포인트는 정상 종단에만
     * 생기므로 에러 turn 엔 없다).
     *
     * <p>계약: state 를 담지 않은 완료 행(추적 전용 null/부분 기록)·빈 체크포인트는 건너뛰고 더 이전 것을 본다.
     * 재진입 마커 유무 판정은 호출자 몫 — 여기선 "읽을 수 있는 최신 map" 까지만 책임진다.
     * 스캔은 최근 {@link #LATEST_STATE_SCAN_LIMIT} 건으로 자른다(그보다 뒤는 재개 가치가 없다).
     */
    @Transactional(readOnly = true)
    public Optional<StateCheckpoint> loadLatestState(String workflowId) {
        // turn 끝 체크포인트의 시각은 앱 시계 그대로, node 의 시각은 DBMS 가 초 단위로 자를 수 있다 — turn 끝 체크포인트는
        // 그 시도의 모든 node 가 시작한 뒤에 쓰이므로 잘린 node 시각보다 앞서지 않는다.
        List<Candidate> candidates = new ArrayList<>();
        for (Node node : nodeRepository.findByWorkflowIdAndNodeStatusOrderByNodeStartDesc(
                workflowId, Node.NodeStatus.completed)) {
            candidates.add(new Candidate(node.getNodeStart(), () -> readCheckpoint(node)));
        }
        for (TurnRecords.Entry entry : turnRecords.entries(workflowId, TurnRecords.Kind.FINAL_STATE)) {
            candidates.add(new Candidate(entry.recordedAt(),
                    () -> turnRecords.read(workflowId, entry.field()).flatMap(this::checkpointOf)));
        }
        candidates.sort(Comparator.comparing(Candidate::at, Comparator.nullsFirst(Comparator.naturalOrder())).reversed());
        int scanned = 0;
        for (Candidate candidate : candidates) {
            if (scanned++ >= LATEST_STATE_SCAN_LIMIT) {
                break;
            }
            Optional<StateCheckpoint> checkpoint = candidate.read().get();
            if (checkpoint.isPresent()) {
                return checkpoint;
            }
        }
        return Optional.empty();
    }

    private record Candidate(LocalDateTime at, Supplier<Optional<StateCheckpoint>> read) {
    }

    private Optional<StateCheckpoint> checkpointOf(TurnRecords.Body body) {
        // 복호 실패·빈 체크포인트는 "없는 것" 이다 — 예외로 올리면 키가 바뀐 배포에서 재개 탐색 자체가 멈춘다.
        if (body.text() == null || body.text().isBlank()) {
            return Optional.empty();
        }
        Map<String, Object> stateMap = parseStateJson(body.text());
        if (stateMap == null || stateMap.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new StateCheckpoint(stateMap, body.entry().recordedAt()));
    }

    /** 한 node 행 → 체크포인트. 텍스트 부재·파싱 실패·null map 이면 empty. */
    private Optional<StateCheckpoint> readCheckpoint(Node node) {
        // 복호 실패는 null 로 온다 — 그 체크포인트를 "없는 것"으로 보고 다음 후보로 넘어간다.
        // 예외로 올리면 키가 바뀐 배포에서 재개 탐색 자체가 멈춘다.
        String json = storedValueCipher.open(textStoreService.read(
                TextStoreEntityType.NODE, node.getNodeId(), "nodeStateJson"));
        if (json == null || json.isBlank()) {
            return Optional.empty();
        }
        Map<String, Object> stateMap = parseStateJson(json);
        if (stateMap == null || stateMap.isEmpty()) {
            return Optional.empty();
        }
        LocalDateTime savedAt = node.getNodeEnd() != null ? node.getNodeEnd() : node.getNodeStart();
        return Optional.of(new StateCheckpoint(stateMap, savedAt));
    }

    /** nodeStateJson 문자열 → Map. 실패 시 null. */
    private Map<String, Object> parseStateJson(String json) {
        try {
            return objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {});
        } catch (JsonProcessingException e) {
            log.error("nodeStateJson→Map 역직렬화 실패: {}", e.getMessage(), e);
            return null;
        }
    }

    private void publishNodeEvent(String nodeId, NodeLifecycleEvent.EventType type) {
        try {
            eventPublisher.publishEvent(new NodeLifecycleEvent(nodeId, type));
        } catch (Exception e) {
            log.warn("NodeLifecycleEvent 발행 실패: {}", e.toString());
        }
    }
}
