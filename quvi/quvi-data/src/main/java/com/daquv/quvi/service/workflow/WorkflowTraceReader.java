package com.daquv.quvi.service.workflow;

import com.daquv.quvi.dto.query.ExecutionRewrite;
import com.daquv.quvi.entity.Generation;
import com.daquv.quvi.entity.Node;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.GenerationRepository;
import com.daquv.quvi.repository.NodeRepository;
import com.daquv.quvi.service.atrest.StoredValueCipher;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sql.access.AccessDisclosure;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.mask.MaskedValueRegistry;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 한 turn 의 실행 기록을 읽는 자리. 소비자가 둘이다 — quvibot 의 trace 도구와 운영자 콘솔의
 * 발화 상세. 갈라 놓으면 에이전트가 보는 turn 과 사람이 보는 turn 이 달라지므로 여기 하나로 둔다.
 *
 * <p>큰 텍스트(node state·prompt·output)는 text_store 에 있어 node 목록에 딸려오지 않는다.
 * 목록은 {@link #nodesOf} 로 받고 본문은 필요한 것만 뒤이어 읽는다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class WorkflowTraceReader {

    /** node state 를 담는 text_store field 이름. */
    public static final String NODE_STATE_FIELD = "nodeStateJson";
    public static final String PROMPT_FIELD = "prompt";
    public static final String OUTPUT_FIELD = "output";
    /** 응답을 받은 뒤 처리에서 실패한 호출의 오류. 응답 전에 실패한 호출은 오류를 {@link #OUTPUT_FIELD} 에 적는다. */
    public static final String FAILURE_FIELD = "failure";

    private final NodeRepository nodeRepository;
    private final TextStoreService textStoreService;
    private final StoredValueCipher storedValueCipher;
    private final MaskedValueRegistry maskedValueRegistry;
    private final GenerationRepository generationRepository;
    private final TurnRecords turnRecords;

    /** generations 까지 채워 돌려준다 — 호출자가 lazy 초기화를 걱정하지 않아도 된다. */
    public List<Node> nodesOf(String workflowId) {
        return nodeRepository.findByWorkflowIdWithGenerations(workflowId);
    }

    public Optional<Node> nodeById(String nodeId) {
        return nodeRepository.findById(nodeId);
    }

    public Optional<Node> nodeOfGeneration(String generationId) {
        return nodeRepository.findByGenerationId(generationId);
    }

    /**
     * Workflow 단위로 붙어 있는 text_store 필드 ({@link WorkflowProfileRecorder} 의 profile·
     * sqlAttempts 등). 계약: 없으면 {@code null} — 기록 도입 전 발화이거나 기록이 실패한 것이다.
     */
    public String workflowText(String workflowId, String fieldName) {
        return textStoreService.read(TextStoreEntityType.WORKFLOW, workflowId, fieldName);
    }

    /** 복호 실패 시 화면에 서는 문구 — 빈 값으로 두면 "기록이 없다" 로 읽힌다. */
    public static final String UNREADABLE = "복호화 불가(키 불일치)";

    public static final String MASK_VALUES_FIELD = "maskValues";

    /**
     * 그 turn 이 가린 값 집합(원본 → 가린 값) — 운영자 Trace 용, 일반 사용자용, 운영자 화면용.
     *
     * @param unknown         승계한 Masking 기록을 되살리지 못한 turn 이다 — 값 집합이 전부가 아니다
     * @param operatorScreens null 이면 운영자 화면용 값 집합을 모른다 — 되살리지 못했거나, 이 칸이 생기기 전에 남긴 기록이다
     */
    public record MaskValues(Map<String, String> operators, Map<String, String> users, boolean unknown,
                             Map<String, String> operatorScreens) {
    }

    // 운영자는 Trace 와 화면의 판정이 다르다 — Trace 는 Hide from everyone 만, 화면은 Hide on screens 까지 가린다.
    private enum Viewer { OPERATOR_TRACE, OPERATOR_SCREEN, CUSTOMER }

    /**
     * 사람에게 낼 node state — 그 turn 이 가린 값을 치환하고 셰이핑본과 주입 내용을 뺀 것. {@link #nodeState(String)} 는
     * 재개가 되읽는 원본이라 사람에게 그대로 내면 안 된다.
     *
     * <p>값 집합은 두 곳에서 모은다: turn 이 끝나며 Workflow 에 남긴 것, 그리고 이 node state 자신이
     * 체크포인트로 들고 있는 것(turn 이 값 집합을 남기기 전에 죽은 경우의 재료). 무엇을 가려야 하는지 모르는
     * turn 이면 본문을 통째로 버린다.
     */
    public String nodeStateForDisplay(String workflowId, String nodeId, boolean operator) {
        return stateForDisplay(workflowId, nodeState(nodeId), operator);
    }

    private String stateForDisplay(String workflowId, String raw, boolean operator) {
        String state = withoutAccessShaping(raw);
        if (state == null || state.isBlank() || UNREADABLE.equals(state)) {
            return state;
        }
        // 이 본문 자신이 체크포인트라 Workflow 에 남은 것만 더한다 — 다른 node 를 다 읽으면 목록이 node 수의 제곱이 된다.
        Map<String, String> turnValues = storedMaskValues(workflowId, operator ? Viewer.OPERATOR_TRACE : Viewer.CUSTOMER);
        boolean unknown = turnValues == null;
        if (unknown && maskValuesUndecryptable(workflowId)) {
            return UNREADABLE;
        }
        Map<String, String> values = unknown ? new LinkedHashMap<>() : turnValues;
        try {
            JsonNode root = JsonMappers.DEFAULT.readTree(state);
            unknown |= root.path("maskRestoreFailed").asBoolean(false);
            collect(values, root.path("maskedValues"));
            if (!operator) collect(values, root.path("userMaskedValues"));
        } catch (Exception e) {
            // JSON 이 아닌 state 는 안에 든 값 집합이 없다 — Workflow 에 남은 것만으로 가린다.
        }
        if (unknown) {
            return SensitiveMasker.RESTORE_FAILED_MARKER;
        }
        return values.isEmpty() ? state : SensitiveMasker.redact(state, values);
    }

    /** Masking 원본 예외를 받은 사람에게 낼 node state — 가린 값은 원본이어도 셰이핑본과 주입 내용은 빠진다. */
    public String originalNodeStateForDisplay(String nodeId) {
        return withoutAccessShaping(nodeState(nodeId));
    }

    /**
     * 사람에게 낼 turn 기록({@link TurnRecords}) — node state 와 같은 선으로 가린다. turn 끝 체크포인트는 재개가 되읽는 원본이다.
     *
     * @return 그 turn 에 없는 칸이면 null
     */
    public String recordForDisplay(String workflowId, String field, boolean operator) {
        return turnRecords.read(workflowId, field)
                .map(body -> stateForDisplay(workflowId, recordText(body), operator)).orElse(null);
    }

    /** Masking 원본 예외를 받은 사람에게 낼 turn 기록. 그 turn 에 없는 칸이면 null. */
    public String originalRecordForDisplay(String workflowId, String field) {
        return turnRecords.read(workflowId, field).map(body -> withoutAccessShaping(recordText(body))).orElse(null);
    }

    /** 그 turn 의 그 종류 기록, 기록 시각 순. 본문은 {@link #recordForDisplay} 로 읽는다. */
    public List<TurnRecords.Entry> records(String workflowId, TurnRecords.Kind kind) {
        return turnRecords.entries(workflowId, kind);
    }

    private static String recordText(TurnRecords.Body body) {
        return body.unreadable() ? UNREADABLE : body.text();
    }

    // 재개가 되읽으려고 체크포인트는 실행한 셰이핑본, 주입한 규칙식(이번 요청자의 Request Attribute 값이 채워진 것)과
    // 그 물리 테이블을 싣는다. 사람에게는 운영자에게도 셰이핑 전 본문과 규칙 이름표만 낸다 — 응답과 같은 선이다.
    // 고칠 것이 없으면 받은 문자열을 그대로 돌린다: 다시 쓰면 key 순서와 공백이 바뀐다.
    private static String withoutAccessShaping(String state) {
        if (state == null || state.isBlank() || UNREADABLE.equals(state)) {
            return state;
        }
        JsonNode root;
        try {
            root = JsonMappers.DEFAULT.readTree(state);
        } catch (Exception e) {
            return state; // JSON 이 아닌 state 에는 실행 항목이 없다
        }
        if (!(root instanceof ObjectNode object)) {
            return state;
        }
        boolean changed = false;
        JsonNode items = object.path("sqlQuery");
        if (items.isArray()) {
            for (JsonNode item : items) {
                if (item instanceof ObjectNode entry) {
                    changed |= unshape(entry);
                }
            }
        }
        JsonNode applied = object.get("appliedAccessRules");
        if (applied != null && applied.isArray() && !applied.isEmpty()) {
            List<AccessShaper.AppliedRule> rules;
            try {
                rules = JsonMappers.DEFAULT.convertValue(applied, new TypeReference<List<AccessShaper.AppliedRule>>() {});
            } catch (IllegalArgumentException e) {
                rules = List.of(); // 읽지 못한 목록은 이름표로 옮길 수 없다 — 규칙식이 남지 않게 비운다
            }
            List<Map<String, Object>> tags = AccessDisclosure.of(rules);
            object.set("appliedAccessRules", JsonMappers.DEFAULT.valueToTree(tags == null ? List.of() : tags));
            changed = true;
        }
        if (!changed) {
            return state;
        }
        try {
            return JsonMappers.DEFAULT.writeValueAsString(object);
        } catch (Exception e) {
            return state;
        }
    }

    private static boolean unshape(ObjectNode entry) {
        boolean changed = false;
        JsonNode rewrites = entry.get("rewrites");
        boolean injected = false;
        if (rewrites instanceof ArrayNode list) {
            for (int i = list.size() - 1; i >= 0; i--) {
                if (ExecutionRewrite.Kind.from(list.get(i).path("kind").asText(null))
                        == ExecutionRewrite.Kind.ACCESS_RULE) {
                    list.remove(i);
                    injected = true;
                }
            }
            changed = injected;
        }
        JsonNode unshaped = entry.get("unshapedSql");
        if (unshaped != null && unshaped.isTextual()) {
            if (!unshaped.equals(entry.get("sqlQuery"))) {
                entry.set("sqlQuery", unshaped);
                changed = true;
            }
        } else if (injected || hasAccessRules(entry)) {
            // 셰이핑 전 본문을 남기기 전의 체크포인트 — 실행문은 셰이핑본이라 agent 원문으로 갈음한다.
            JsonNode authored = entry.get("authoredSql");
            if (authored != null && authored.isTextual()) {
                entry.set("sqlQuery", authored);
            } else {
                entry.remove("sqlQuery");
            }
            changed = true;
        }
        return changed;
    }

    private static boolean hasAccessRules(ObjectNode entry) {
        JsonNode tags = entry.get("accessRules");
        return tags != null && tags.isArray() && !tags.isEmpty();
    }

    /**
     * 그 turn 이 가린 값 집합(원본 → 가린 값) — 일반 사용자 판정이면 사용자용까지 합친다. 저장된 LLM 입력·출력은 모두에게
     * 가림만 거친 채 남아 있어, 사람·바깥 agent 에게 낼 때 이것으로 마저 가린다.
     *
     * <p>Workflow 에 남는 값 집합은 turn 이 끝날 때(또는 되물음으로 멈출 때)만 적힌다. 그래서 도는 turn·적기 전에 죽은 turn·
     * 재개된 turn 은 그것만으로 모자라다 — node 체크포인트(누적 값 집합을 싣는다)와 이 인스턴스가 지금 돌리는 turn 의 기록을
     * 함께 합친다. 다른 인스턴스가 도는 turn 도 체크포인트로 덮인다: Generation 입력은 앞 회차 node 가 체크포인트를 남긴 뒤에야
     * 그 회차의 도구 결과를 싣는다.
     *
     * <p>운영자에게는 Trace 의 판정(Hide from everyone 만)이다 — Trace 밖으로 내는 출구는 {@link #maskValuesForScreen} 을 쓴다.
     *
     * @return 무엇을 가려야 하는지 모르는 turn 이면 null — 호출자는 본문을 내지 않는다. 가린 것이 없으면 빈 map
     */
    public Map<String, String> maskValuesForDisplay(String workflowId, boolean operator) {
        return maskValues(workflowId, operator ? Viewer.OPERATOR_TRACE : Viewer.CUSTOMER);
    }

    /**
     * {@link #maskValuesForDisplay} 의 Trace 밖 출구(알림 등)용 — 운영자에게도 Hide on screens 값까지 가린다.
     *
     * @return 무엇을 가려야 하는지 모르는 turn 이면 null. 운영자 화면용 값 집합을 남기기 전의 turn 도 null 이다
     */
    public Map<String, String> maskValuesForScreen(String workflowId, boolean operator) {
        return maskValues(workflowId, operator ? Viewer.OPERATOR_SCREEN : Viewer.CUSTOMER);
    }

    private Map<String, String> maskValues(String workflowId, Viewer viewer) {
        Map<String, String> values = storedMaskValues(workflowId, viewer);
        if (values == null) {
            return null;
        }
        // 체크포인트는 node state 와 turn 끝 체크포인트 두 곳에 있다 — 둘 다 누적 값 집합을 싣는다.
        List<String> states = new ArrayList<>();
        for (String nodeId : nodeRepository.findIdsByWorkflowId(workflowId)) {
            states.add(nodeState(nodeId));
        }
        for (TurnRecords.Body checkpoint : turnRecords.newestFirst(workflowId, TurnRecords.Kind.FINAL_STATE)) {
            states.add(checkpoint.unreadable() ? UNREADABLE : checkpoint.text());
        }
        for (String state : states) {
            if (state == null || state.isBlank()) {
                continue;
            }
            if (UNREADABLE.equals(state)) {
                return null;
            }
            JsonNode root;
            try {
                root = JsonMappers.DEFAULT.readTree(state);
            } catch (Exception e) {
                continue; // JSON 이 아닌 state 는 값 집합을 싣지 않는다
            }
            if (root.path("maskRestoreFailed").asBoolean(false)) {
                return null;
            }
            collect(values, root.path("maskedValues"));
            if (viewer == Viewer.CUSTOMER) collect(values, root.path("userMaskedValues"));
            if (viewer == Viewer.OPERATOR_SCREEN) collect(values, root.path("operatorMaskedValues"));
        }
        MaskedValueRegistry book = viewer == Viewer.CUSTOMER ? maskedValueRegistry.forUsers()
                : viewer == Viewer.OPERATOR_SCREEN ? maskedValueRegistry.forOperators() : null;
        if (maskedValueRegistry.restoreFailed(workflowId) || (book != null && book.restoreFailed(workflowId))) {
            return null;
        }
        collect(values, maskedValueRegistry.maskedValues(workflowId));
        if (book != null) collect(values, book.maskedValues(workflowId));
        return values;
    }

    /** turn 이 Workflow 에 남긴 값 집합만 — 모르는 turn 이면 null, 남긴 것이 없으면 빈 map. */
    private Map<String, String> storedMaskValues(String workflowId, Viewer viewer) {
        Map<String, String> values = new LinkedHashMap<>();
        String stored = textStoreService.read(TextStoreEntityType.WORKFLOW, workflowId, MASK_VALUES_FIELD);
        if (stored == null || stored.isBlank()) {
            return values;
        }
        try {
            String json = storedValueCipher.open(stored);
            MaskValues turn = json == null ? null : JsonMappers.DEFAULT.readValue(json, MaskValues.class);
            if (turn == null || turn.unknown()) {
                return null;
            }
            if (viewer == Viewer.OPERATOR_SCREEN && turn.operatorScreens() == null) {
                return null;
            }
            collect(values, turn.operators());
            if (viewer == Viewer.CUSTOMER) collect(values, turn.users());
            if (viewer == Viewer.OPERATOR_SCREEN) collect(values, turn.operatorScreens());
            return values;
        } catch (Exception e) {
            return null;
        }
    }

    // 키가 바뀐 것과 승계한 기록을 모르는 것은 다른 사실이다 — 앞은 "복호화 불가", 뒤는 "본문을 저장하지 않았다" 로 갈라 보인다.
    private boolean maskValuesUndecryptable(String workflowId) {
        String stored = textStoreService.read(TextStoreEntityType.WORKFLOW, workflowId, MASK_VALUES_FIELD);
        return stored != null && !stored.isBlank() && storedValueCipher.open(stored) == null;
    }

    private static void collect(Map<String, String> into, Map<String, String> values) {
        if (values != null) values.forEach(into::putIfAbsent);
    }

    private static void collect(Map<String, String> into, JsonNode values) {
        if (values != null && values.isObject()) {
            values.fields().forEachRemaining(e -> into.putIfAbsent(e.getKey(), e.getValue().asText()));
        }
    }

    /**
     * node state 는 저장 매체에서만 at-rest 암호화돼 있고 사람이 보는 자리에서는 원본이다 — 같은 trace 의
     * prompt·output 이 <b>가려진 채</b> 저장되는 것과 다른 취급이다({@link StoredValueCipher}).
     *
     * <p>복호에 실패하면(키가 바뀐 배포) 그 사실을 문구로 돌려준다. null 로 돌리면 화면이 "이 node 는
     * 상태를 안 남겼다" 로 보여 주는데, 남겼지만 못 읽는 것과는 다른 사실이다.
     */
    public String nodeState(String nodeId) {
        String stored = textStoreService.read(TextStoreEntityType.NODE, nodeId, NODE_STATE_FIELD);
        if (stored == null || stored.isBlank()) {
            return stored;
        }
        String opened = storedValueCipher.open(stored);
        return opened != null ? opened : UNREADABLE;
    }

    public Set<String> nodeIdsWithState(List<String> nodeIds) {
        return textStoreService.existsBatch(TextStoreEntityType.NODE, nodeIds, NODE_STATE_FIELD);
    }

    /** 구조화 기록은 {@code messages} 가, 옛 기록은 {@code prompt} 가 표지다. */
    public Set<String> generationIdsWithPrompt(List<String> generationIds) {
        Set<String> found = new HashSet<>(
                textStoreService.existsBatch(TextStoreEntityType.GENERATION, generationIds, PROMPT_FIELD));
        found.addAll(textStoreService.existsBatch(
                TextStoreEntityType.GENERATION, generationIds, GenerationInput.FIELD_MESSAGES));
        return found;
    }

    public Set<String> generationIdsWithOutput(List<String> generationIds) {
        return textStoreService.existsBatch(TextStoreEntityType.GENERATION, generationIds, OUTPUT_FIELD);
    }

    /** 누적 prompt 는 반복마다 커진다 — output 만 필요한 자리에서 prompt 까지 끌어오지 않게 따로 연다. */
    public GenerationView viewOf(String generationId) {
        Map<String, String> fields = generationFields(generationId);
        String output = fields.get(OUTPUT_FIELD);
        String failure = fields.get(FAILURE_FIELD);
        if (fields.containsKey(GenerationInput.FIELD_MESSAGES)) {
            String toolChoice = generationRepository.findById(generationId).map(Generation::getToolChoice).orElse(null);
            return new GenerationView(GenerationView.STRUCTURED, GenerationInput.fromStored(fields, toolChoice), output,
                    null, failure);
        }
        String legacy = fields.get(PROMPT_FIELD);
        return new GenerationView(GenerationView.LEGACY, GenerationInput.fromLegacyText(legacy), output, legacy,
                failure);
    }

    /**
     * 같은 workflow 에서 base 이름이 같은 Node 들의 Generation 을 시작 순서로 늘어놓았을 때 이 Generation 바로 앞 것 —
     * 루프의 직전 호출이다. 없으면 empty.
     */
    public Optional<String> previousGenerationId(String workflowId, String generationId) {
        List<Node> nodes = nodesOf(workflowId);
        Node owner = nodes.stream()
                .filter(n -> n.getGenerations().stream().anyMatch(g -> g.getId().equals(generationId)))
                .findFirst().orElse(null);
        if (owner == null) {
            return Optional.empty();
        }
        String base = TraceNodeNames.baseName(owner.getNodeName());
        List<String> chain = generationChain(nodes, base);
        int at = chain.indexOf(generationId);
        return at > 0 ? Optional.of(chain.get(at - 1)) : Optional.empty();
    }

    /** base 이름이 같은 Node 의 Generation id 를 (node 시작, generation 시작) 순으로. */
    public static List<String> generationChain(List<Node> nodes, String base) {
        List<Generation> chain = new ArrayList<>();
        nodes.stream()
                .filter(n -> TraceNodeNames.baseName(n.getNodeName()).equals(base))
                .sorted(Comparator.comparing(Node::getNodeStart, Comparator.nullsFirst(Comparator.naturalOrder()))
                        .thenComparing(Node::getNodeId))
                .forEach(n -> n.getGenerations().stream()
                        .sorted(Comparator.comparing(Generation::getGenerationStart,
                                Comparator.nullsFirst(Comparator.naturalOrder())).thenComparing(Generation::getId))
                        .forEach(chain::add));
        return chain.stream().map(Generation::getId).toList();
    }

    private Map<String, String> generationFields(String generationId) {
        List<String> names = new ArrayList<>(GenerationInput.FIELDS);
        names.add(OUTPUT_FIELD);
        names.add(PROMPT_FIELD);
        names.add(FAILURE_FIELD);
        return textStoreService.readBatchMultiField(TextStoreEntityType.GENERATION, List.of(generationId), names)
                .getOrDefault(generationId, Map.of());
    }
}
