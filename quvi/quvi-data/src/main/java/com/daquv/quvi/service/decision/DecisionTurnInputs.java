package com.daquv.quvi.service.decision;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.service.atrest.StoredValueCipher;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 한 turn 에서 Decision Node 가 판정한 입력 — Training Set 이 그 turn 을 가져올 때 읽는다. turn 의 WORKFLOW text_store 칸이라
 * 그 turn 의 Trace 기록과 수명이 같다(Trace 를 지우는 길이 함께 지우고, Trace 가 남는 동안 남는다). 고객 데이터라 봉인한다.
 *
 * <p>모양: 판정 대상마다 같은 칸(LABEL_REVIEW 는 column 목록·질문·SQL·Semantic Layer 참조) 위에 {@code items} 배열 — 대상마다
 * 자기 칸과 그 turn 의 판정 {@code verdict}(선택지의 뜻, 판정하지 못했으면 null), 그 판정을 낸 {@code backend}(HEAD·GENERATION),
 * head 가 채점했으면 그 head 의 id {@code headId} 와 head 가 고른 선택지 {@code headPick}.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DecisionTurnInputs {

    static final String FIELD_PREFIX = "decisionInput:";
    static final String ITEMS = "items";
    static final String VERDICT = "verdict";
    static final String BACKEND = "backend";
    static final String HEAD = "HEAD";
    static final String GENERATION = "GENERATION";
    static final String HEAD_ID = "headId";
    static final String HEAD_PICK = "headPick";
    // 한 turn 의 판정 입력이 이보다 크면 남기지 않는다 — SQL·Semantic Layer 참조에 상한이 없어 한 칸이 끝없이 커질 수 있다
    static final int MAX_CHARS = 200_000;

    private final TextStoreService textStoreService;
    private final StoredValueCipher cipher;

    public static String field(NodeType nodeType) {
        // text_store 의 칸 이름은 30자까지라 이름이 긴 node 는 짧게 줄인다. 다른 node 의 칸 이름은 배포처에 이미 남아 있어 바꾸지 않는다
        if (nodeType == NodeType.EXPRESSION_LINKING) {
            return FIELD_PREFIX + "EXPR_LINKING";
        }
        return FIELD_PREFIX + nodeType.name();
    }

    /** 기록이 실패해도 판정은 그대로다 — log 만 남긴다. */
    public void record(String workflowId, NodeType nodeType, ObjectNode turn) {
        if (workflowId == null) {
            return;
        }
        try {
            String json = JsonMappers.DEFAULT.writeValueAsString(turn);
            if (json.length() > MAX_CHARS) {
                log.info("Decision Node 판정 입력이 커서 남기지 않는다: workflowId={}, node={}, chars={}", workflowId,
                        nodeType, json.length());
                return;
            }
            textStoreService.write(TextStoreEntityType.WORKFLOW, workflowId, field(nodeType), cipher.seal(json));
        } catch (Exception e) {
            log.warn("Decision Node 판정 입력 기록 실패 (판정은 그대로): workflowId={}, node={} - {}", workflowId, nodeType,
                    e.toString());
        }
    }

    public Map<String, ObjectNode> readBatch(List<String> workflowIds, NodeType nodeType) {
        Map<String, ObjectNode> out = new LinkedHashMap<>();
        if (workflowIds.isEmpty()) {
            return out;
        }
        textStoreService.readBatch(TextStoreEntityType.WORKFLOW, workflowIds, field(nodeType)).forEach((id, stored) -> {
            String json = cipher.open(stored);
            if (json == null) {
                return;
            }
            try {
                JsonNode node = JsonMappers.DEFAULT.readTree(json);
                if (node instanceof ObjectNode o) {
                    out.put(id, o);
                }
            } catch (Exception e) {
                log.debug("판정 입력을 읽지 못함: workflowId={} - {}", id, e.toString());
            }
        });
        return out;
    }

    public Optional<ObjectNode> read(String workflowId, NodeType nodeType) {
        return Optional.ofNullable(readBatch(List.of(workflowId), nodeType).get(workflowId));
    }

    /** turn 기록 하나를 대상마다의 판정 입력으로 편다 — 같은 칸 위에 대상의 칸을 얹고 판정·backend·head 의 칸은 뺀다. */
    public static List<Item> items(ObjectNode turn) {
        List<Item> out = new ArrayList<>();
        JsonNode items = turn.path(ITEMS);
        if (!(items instanceof ArrayNode array)) {
            return out;
        }
        for (JsonNode item : array) {
            ObjectNode input = JsonMappers.DEFAULT.createObjectNode();
            turn.fields().forEachRemaining(e -> {
                if (!ITEMS.equals(e.getKey())) {
                    input.set(e.getKey(), e.getValue());
                }
            });
            item.fields().forEachRemaining(e -> {
                if (!VERDICT.equals(e.getKey()) && !BACKEND.equals(e.getKey()) && !HEAD_ID.equals(e.getKey())
                        && !HEAD_PICK.equals(e.getKey())) {
                    input.set(e.getKey(), e.getValue());
                }
            });
            JsonNode verdict = item.path(VERDICT);
            JsonNode headId = item.path(HEAD_ID);
            JsonNode headPick = item.path(HEAD_PICK);
            out.add(new Item(input, verdict.isTextual() ? verdict.asText() : null,
                    HEAD.equals(item.path(BACKEND).asText(null)),
                    headId.canConvertToLong() ? headId.asLong() : null,
                    headPick.isTextual() ? headPick.asText() : null));
        }
        return out;
    }

    /**
     * @param byHead   그 turn 의 판정을 Decision Head 가 냈다 — 생성 판정의 참고로 쓰지 않는다
     * @param headPick head 가 고른 선택지. "고쳐 저장" 처럼 생성으로 넘긴 판정도 담겨 {@code verdict} 와 다를 수 있다. head 가 채점하지
     *                 않았으면 null
     */
    public record Item(ObjectNode input, String verdict, boolean byHead, Long headId, String headPick) {
    }
}
