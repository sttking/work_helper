package com.daquv.quvi.service.agent;

import com.daquv.quvi.agent.common.tool.NodeToolHandlers;
import com.daquv.quvi.dto.sl.DiffStatus;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.entity.DecisionHead;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.dto.context.Tool;
import com.daquv.quvi.repository.DecisionHeadRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.NodeConfigRepository;
import com.daquv.quvi.service.mcp.McpToolEntry;
import com.daquv.quvi.service.mcp.McpToolService;
import com.daquv.quvi.service.prompt.PromptService;
import com.daquv.quvi.service.tool.ToolService;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Strings;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 배선(node 배선 · agentTypes · custom context 가 실릴 node)의 version 축 — fork 복사, diff 재료, merge 적용,
 * version 삭제, 그리고 옛 Universe 단위 값을 version 으로 옮기는 이행.
 *
 * <p>diff 항목 하나는 node 하나이거나 (종류, 이름) 하나다. 항목을 고르는 키는 {@link Item#key()} 이고, apply 는
 * {@link DiffEntry#getDescription()} 에 실린 종류로 갈린다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WiringVersioning {

    /** node 배선 항목의 종류. agentTypes 항목은 {@link ContextScopeKind#field()} 를 종류로 쓴다. */
    public static final String NODE = "node";

    static final String F_TYPES = "pipelineTypes";
    static final String F_NODES = "nodes";

    private final NodeConfigRepository nodeConfigRepository;
    private final LayerVersionRepository layerVersionRepository;
    private final ContextScopeService contextScopeService;
    private final PromptService promptService;
    private final ToolService toolService;
    private final McpToolService mcpToolService;
    private final DecisionHeadRepository decisionHeadRepository;

    /**
     * diff 의 한 항목. {@code fields} 의 순서가 화면의 순서다. 값은 비어 있어도 {@code ""} 가 아니다 — 빈 집합은
     * {@code "[]"} 로 적는다(빈 문자열은 diff 가 "값 없음" 으로 버린다).
     */
    public record Item(String key, String kind, String name, Map<String, String> fields) {}

    /**
     * version 을 따라 다니는 node 배선 칸 — export·import·diff·merge 가 모두 이 목록을 돈다. 순서가 export 와 diff 의
     * 순서다. {@code key} 는 export file 과 diff 의 칸 이름이라 바꾸지 못한다.
     */
    enum WiringField {
        CONTEXT("contextName", NodeConfig::getContextName, NodeConfig::setContextName),
        SYSTEM("systemPromptDescription", NodeConfig::getSystemPromptDescription, NodeConfig::setSystemPromptDescription),
        USER("userPromptDescription", NodeConfig::getUserPromptDescription, NodeConfig::setUserPromptDescription),
        TOOLS("toolNames", NodeConfig::getToolNames, NodeConfig::setToolNames),
        OVERRIDE("nodeOverride", NodeConfig::getNodeOverride, NodeConfig::setNodeOverride);

        private final String key;
        private final Function<NodeConfig, String> stored;
        private final BiConsumer<NodeConfig, String> store;

        WiringField(String key, Function<NodeConfig, String> stored, BiConsumer<NodeConfig, String> store) {
            this.key = key;
            this.stored = stored;
            this.store = store;
        }

        String key() {
            return key;
        }

        Object exported(NodeConfig nc) {
            return this == TOOLS ? nc.getToolNameList() : stored.apply(nc);
        }

        String shown(NodeConfig nc) {
            return this == TOOLS ? String.join("\n", nc.getToolNameList()) : stored.apply(nc);
        }

        void copy(NodeConfig from, NodeConfig to) {
            store.accept(to, stored.apply(from));
        }
    }

    // ===== 이행 =====

    /**
     * 옛 Universe 단위 node 배선을 그 Universe 의 <b>모든</b> version(지난 main 커밋 포함 — revert 의 대상이다)에
     * 옮기고 지운다. 이미 그 node 를 든 version 은 건너뛴다. version 이 아직 없으면 옮기지 않는다(첫 version 이
     * 생긴 뒤 옮긴다). 모르는 이름의 행은 옮기지도 지우지도 않는다. 멱등.
     */
    @Transactional
    public void migrateLegacyNodes(Long universeId) {
        // 모르는 이름의 옛 행은 건드리지 않는다 — 범위가 통째로 지워질 때만 함께 지운다. 이 조회가 그 행을 걸러 내므로
        // 남아 있어도 이 이행은 다시 서지 않는다.
        List<NodeConfig> legacy = nodeConfigRepository.findByUniverseIdAndVersionIdIsNull(universeId);
        if (legacy.isEmpty()) return;
        List<LayerVersion> versions = layerVersionRepository.findByUniverseIdOrderByVersionDesc(universeId);
        if (versions.isEmpty()) return;
        for (LayerVersion v : versions) {
            Set<NodeType> present = nodeConfigRepository.findByVersionId(v.getVersionId()).stream()
                    .map(NodeConfig::getNodeType)
                    .collect(Collectors.toCollection(() -> EnumSet.noneOf(NodeType.class)));
            for (NodeConfig row : legacy) {
                if (!present.contains(row.getNodeType())) {
                    nodeConfigRepository.save(row.copyFor(v.getVersionId()));
                }
            }
        }
        nodeConfigRepository.deleteAll(legacy);
        nodeConfigRepository.flush();
        log.info("[Wiring] node 배선 {}행을 version {}개로 옮겼다 (universeId={})", legacy.size(), versions.size(), universeId);
    }

    /** {@link #migrateLegacyNodes} 가 이 version 에 옮겨 놓을 행의 저장하지 않은 사본 — 쓰지 못하는 읽기가 이행 뒤의 배선을 보게. */
    public List<NodeConfig> legacyNodesFor(Long universeId, Long versionId, List<NodeConfig> present) {
        Set<NodeType> held = present.stream()
                .map(NodeConfig::getNodeType)
                .collect(Collectors.toCollection(() -> EnumSet.noneOf(NodeType.class)));
        return nodeConfigRepository.findByUniverseIdAndVersionIdIsNull(universeId).stream()
                .filter(row -> !held.contains(row.getNodeType()))
                .map(row -> row.copyFor(versionId))
                .toList();
    }

    /**
     * 옛 Universe 단위 agentTypes 를 그 종류가 아직 적힌 적 없는 version 마다 옮긴다. 옛 칸은 지우지 않는다 —
     * 아무도 읽지 않고, 지우면 그 위의 옛 이행이 더 옛 구조에서 다시 채운다. 멱등.
     */
    @Transactional
    public void migrateLegacyScopes(Long universeId) {
        List<LayerVersion> versions = layerVersionRepository.findByUniverseIdOrderByVersionDesc(universeId);
        if (versions.isEmpty()) return;
        for (ContextScopeKind kind : ContextScopeKind.values()) {
            String json = contextScopeService.legacyJson(kind, universeId);
            if (json == null) continue;
            for (LayerVersion v : versions) {
                contextScopeService.adoptLegacy(kind, v.getVersionId(), json);
            }
        }
    }

    // ===== version lifecycle =====

    @Transactional
    public void forkToScope(Long fromVersionId, Long toVersionId) {
        List<NodeConfig> sources = nodeConfigRepository.findByVersionId(fromVersionId);
        nodeConfigRepository.saveAll(sources.stream().map(row -> row.copyFor(toVersionId)).toList());
        contextScopeService.copyAll(fromVersionId, toVersionId);
    }

    @Transactional
    public void deleteByScope(Long versionId) {
        nodeConfigRepository.deleteByVersionId(versionId);
        contextScopeService.deleteScope(versionId);
    }

    // ===== export / import =====

    /** 그 version 의 node 배선 — SL export 의 {@code pipelineNodes} 블록. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> exportNodes(Long versionId) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (NodeConfig nc : nodeConfigRepository.findByVersionId(versionId)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("nodeType", nc.getNodeType().name());
            for (WiringField field : WiringField.values()) {
                m.put(field.key(), field.exported(nc));
            }
            out.add(m);
        }
        return out;
    }

    /**
     * {@link #exportNodes} 의 모양을 그 version 에 덮는다 — node 마다 행이 없으면 만든다. 모르는 node 이름은 건너뛰고
     * {@code warnings} 에 적는다. 쓰기 게이트는 호출자(import)가 이미 탔다. contextName 은 file 에서 읽지 않는다 —
     * 있는 행은 제 값을 지키고 새 행은 그 node 의 제품 기본을 받는다. 프롬프트 description 과 도구 이름은 node 편집기와
     * 같은 기준으로 거른다 — 그 행에 이미 있거나 그 version 에 살아 있는 값만 들이고, 나머지는 {@code warnings} 에 적고
     * 버린다(description 은 행의 현재 값을 지킨다).
     *
     * @return 쓴 node 수
     */
    @Transactional
    public int importNodes(Long versionId, List<Map<String, Object>> nodes, List<String> warnings) {
        int written = 0;
        for (Map<String, Object> m : nodes) {
            Object type = m.get("nodeType");
            NodeType nodeType = type instanceof String name ? NodeType.byExportedName(name) : null;
            if (nodeType == null) {
                warnings.add("pipelineNodes: 모르는 node '" + type + "' — 건너뜀");
                continue;
            }
            NodeConfig row = nodeConfigRepository.findByVersionIdAndNodeType(versionId, nodeType)
                    .orElseGet(() -> NodeConfig.builder()
                            .universeId(universeOf(versionId)).versionId(versionId).nodeType(nodeType)
                            .contextName(nodeType.getDefaultContextName()).build());
            // 칸을 덮기 전에 읽어 둔다 — SYSTEM 을 적은 뒤의 행으로 USER 를 거르면 원래 행에 있던 값이 거절된다.
            Set<String> storedOnRow = new HashSet<>();
            storedOnRow.add(row.getSystemPromptDescription());
            storedOnRow.add(row.getUserPromptDescription());
            for (WiringField field : WiringField.values()) {
                Object claimed = m.get(field.key());
                // switch 식이라 칸이 늘면 여기서 컴파일이 깨진다 — 칸마다 file 의 값을 들이는 기준이 다르다.
                String value = switch (field) {
                    case CONTEXT -> keptContextName(row, text(claimed), warnings);
                    // 카탈로그에 없는 값을 들이면 실행 시 로그 한 줄만 남기고 조용히 탈락한다 — 편집기가 거절하는 값이 import 로 선다.
                    case SYSTEM, USER -> checkedDescription(row, versionId, field.key(), text(claimed),
                            field.stored.apply(row), storedOnRow, warnings);
                    case TOOLS -> {
                        row.setToolNameList(checkedToolNames(row, versionId,
                                claimed instanceof List<?> list ? list : List.of(), warnings));
                        yield row.getToolNames();
                    }
                    case OVERRIDE -> withValidDecision(row, withKnownPresetEfforts(nodeType,
                            withLoopTimeInRange(nodeType, text(claimed),
                                    warnings), warnings), warnings);
                };
                field.store.accept(row, value);
            }
            nodeConfigRepository.save(row);
            written++;
        }
        return written;
    }

    // contextName 은 prompt 이름이자 response format 이름이다 — 손으로 고친 file 이 한 글자만 바꿔도 그 node 는
    // 둘을 함께 잃고 조용히 돈다. 그래서 file 의 값은 다를 때 알리기만 한다.
    private static String keptContextName(NodeConfig row, String claimed, List<String> warnings) {
        if (claimed != null && !claimed.equals(row.getContextName())) {
            warnings.add("pipelineNodes: node '" + row.getNodeType().name() + "' 의 contextName='" + claimed
                    + "' 는 무시했다 (현재 값 " + (row.getContextName() == null ? "없음" : "'" + row.getContextName() + "'")
                    + "). contextName 은 제품이 정한다");
        }
        return row.getContextName();
    }

    // NodeEditorService#checkedDescription 과 같은 기준이다 — 이미 행에 있는 값은 어느 칸의 것이든 카탈로그에 없어도 통과한다.
    private String checkedDescription(NodeConfig row, Long versionId, String field, String claimed, String stored,
                                      Set<String> storedOnRow, List<String> warnings) {
        if (claimed == null || storedOnRow.contains(claimed)) return claimed;
        String contextName = row.getContextName();
        if (promptService.listDescriptions(contextName, versionId).contains(claimed)) return claimed;
        warnings.add("pipelineNodes: node '" + row.getNodeType().name() + "' 의 " + field + "='" + claimed
                + "' 는 무시했다 (현재 값 " + (stored == null ? "없음" : "'" + stored + "'")
                + "). contextName '" + contextName + "' 아래 살아 있는 프롬프트가 아니다");
        return stored;
    }

    // NodeEditorService#checkedToolNames 와 같은 기준이다 — 이미 행에 있는 이름, 그 node 에 핸들러가 있는 active 네이티브
    // 도구, 연결된 MCP Server 의 도구만 들인다.
    private List<String> checkedToolNames(NodeConfig row, Long versionId, List<?> claimed, List<String> warnings) {
        NodeType nodeType = row.getNodeType();
        Set<String> allowed = new HashSet<>(row.getToolNameList());
        boolean catalogRead = false;
        List<String> out = new ArrayList<>(claimed.size());
        for (Object value : claimed) {
            String name = text(value);
            if (name == null || out.contains(name)) continue;
            if (!allowed.contains(name) && !catalogRead) {
                toolService.findActiveByScope(versionId).stream()
                        .map(Tool::getToolName)
                        .filter(n -> NodeToolHandlers.handles(nodeType, n))
                        .forEach(allowed::add);
                for (McpToolEntry e : mcpToolService.listAvailable()) {
                    allowed.add(e.definition().getName());
                }
                catalogRead = true;
            }
            if (!allowed.contains(name)) {
                warnings.add("pipelineNodes: node '" + nodeType.name() + "' 의 도구 '" + name
                        + "' 는 건너뜀 — 그 node 에 핸들러가 있는 active 도구도, 연결된 MCP Server 의 도구도 아니다");
                continue;
            }
            out.add(name);
        }
        return out;
    }

    // 1 미만의 루프 시간을 들이면 node 편집기·확인 카드가 거절하는 값이 import 로 선다 — 그 뒤 node 를 고칠 때마다 override 가
    // 통째로 돌아가 거절된다. 재시도 횟수처럼 그 칸만 버리고 override 의 나머지는 들인다.
    private static String withLoopTimeInRange(NodeType nodeType, String override, List<String> warnings) {
        if (override == null) return null;
        try {
            if (!(JsonMappers.DEFAULT.readTree(override) instanceof ObjectNode tree) || !tree.has("maxLoopSeconds")) {
                return override;
            }
            NodeOverride probe = new NodeOverride();
            probe.setMaxLoopSeconds(JsonMappers.DEFAULT.convertValue(tree.get("maxLoopSeconds"), Integer.class));
            String refusal = NodeOverrideChoices.loopTimeRefusal(probe);
            if (refusal == null) return override;
            warnings.add("pipelineNodes: node '" + nodeType.name() + "' 의 " + refusal + " — maxLoopSeconds 를 건너뜀");
            tree.remove("maxLoopSeconds");
            return tree.isEmpty() ? null : JsonMappers.DEFAULT.writeValueAsString(tree);
        } catch (JsonProcessingException | IllegalArgumentException e) {
            // 읽히지 않는 override 는 런타임도 통째로 미지정으로 읽는다 — 그 node 에 설 루프 시간이 없다.
            return override;
        }
    }

    // 모르는 Effort Preset 이름이나 effort 를 들이면 그 Effort Preset 으로 도는 질문이 공급자에서 전부 거절된다 — node 편집기가
    // 거절하는 값이다. 그 단계만 버리고 presetEfforts 의 나머지와 override 의 나머지는 들인다.
    private static String withKnownPresetEfforts(NodeType nodeType, String override, List<String> warnings) {
        if (override == null) return null;
        try {
            if (!(JsonMappers.DEFAULT.readTree(override) instanceof ObjectNode tree)
                    || !(tree.get("presetEfforts") instanceof ObjectNode levels)) {
                return override;
            }
            List<String> refused = new ArrayList<>();
            levels.fields().forEachRemaining(e -> {
                Map<String, String> one = new HashMap<>();
                one.put(e.getKey(), JsonMappers.DEFAULT.convertValue(e.getValue(), String.class));
                NodeOverride probe = new NodeOverride();
                probe.setPresetEfforts(one);
                String refusal = NodeOverrideChoices.presetEffortsRefusal(probe);
                if (refusal == null) return;
                warnings.add("pipelineNodes: node '" + nodeType.name() + "' 의 " + refusal + " — 그 단계를 건너뜀");
                refused.add(e.getKey());
            });
            if (refused.isEmpty()) return override;
            levels.remove(refused);
            if (levels.isEmpty()) tree.remove("presetEfforts");
            return tree.isEmpty() ? null : JsonMappers.DEFAULT.writeValueAsString(tree);
        } catch (JsonProcessingException | IllegalArgumentException e) {
            // 읽히지 않는 override 는 런타임도 통째로 미지정으로 읽는다 — 그 node 에 설 생각 수준이 없다.
            return override;
        }
    }

    // node 편집기·확인 카드와 같은 기준이다 — 다른 배포의 file 은 이 Universe 에서 다른 head 를 뜻하는 id 나 아무도 재지 않은
    // Threshold(0 은 모든 후보를 고른다)를 들고 온다. 거절된 칸만 버리고 override 의 나머지는 들인다.
    private String withValidDecision(NodeConfig row, String override, List<String> warnings) {
        NodeOverride asked = override == null ? null : NodeOverrideJson.parse(override);
        if (asked == null || (asked.getDecisionMode() == null && asked.getDecisionHeadId() == null
                && asked.getDecisionThreshold() == null)) {
            return override;
        }
        NodeType nodeType = row.getNodeType();
        List<String> dropped = new ArrayList<>();
        // 어느 칸이 틀렸는지 가르려 칸을 따로 시험한다 — Threshold 의 범위·node 종류 먼저, 그 다음 방식과 head.
        NodeOverride onlyThreshold = new NodeOverride();
        onlyThreshold.setDecisionThreshold(asked.getDecisionThreshold());
        String refusal = NodeOverrideChoices.decisionRefusal(nodeType, onlyThreshold);
        if (refusal != null) {
            warnings.add("pipelineNodes: node '" + nodeType.name() + "' 의 " + refusal + " — decisionThreshold 를 건너뜀");
            dropped.add("decisionThreshold");
            asked.setDecisionThreshold(null);
        }
        List<Double> measured = List.of();
        if (asked.getDecisionHeadId() != null) {
            DecisionHead head = decisionHeadRepository.findByIdAndUniverseId(asked.getDecisionHeadId(), row.getUniverseId())
                    .filter(h -> h.getNodeType() == nodeType).orElse(null);
            if (head == null) {
                warnings.add("pipelineNodes: node '" + nodeType.name() + "' 의 decisionHeadId 는 이 Universe 의 " + nodeType
                        + " Decision Head 가 아니다: " + asked.getDecisionHeadId() + " — decisionHeadId 를 건너뜀");
                dropped.add("decisionHeadId");
                asked.setDecisionHeadId(null);
            }
        }
        NodeOverride method = new NodeOverride();
        method.setDecisionMode(asked.getDecisionMode());
        method.setDecisionHeadId(asked.getDecisionHeadId());
        refusal = NodeOverrideChoices.decisionRefusal(nodeType, method);
        if (refusal != null) {
            warnings.add("pipelineNodes: node '" + nodeType.name() + "' 의 " + refusal
                    + " — decisionMode 와 decisionHeadId 를 건너뜀");
            dropped.add("decisionMode");
            dropped.add("decisionHeadId");
            asked.setDecisionMode(null);
            asked.setDecisionHeadId(null);
            measured = List.of();
        }
        refusal = NodeOverrideChoices.unmeasuredThresholdRefusal(asked, NodeOverrideJson.parse(row), measured);
        if (refusal != null) {
            warnings.add("pipelineNodes: node '" + nodeType.name() + "' 의 " + refusal + " — decisionThreshold 를 건너뜀");
            dropped.add("decisionThreshold");
        }
        if (dropped.isEmpty()) return override;
        try {
            ObjectNode tree = (ObjectNode) JsonMappers.DEFAULT.readTree(override);
            tree.remove(dropped);
            return tree.isEmpty() ? null : JsonMappers.DEFAULT.writeValueAsString(tree);
        } catch (JsonProcessingException | ClassCastException e) {
            return override;
        }
    }

    private static String text(Object value) {
        return value == null ? null : Strings.blankToNull(String.valueOf(value));
    }

    // ===== diff =====

    /** 그 version 의 배선 항목 전량, key 순. */
    @Transactional(readOnly = true)
    public Map<String, Item> snapshot(Long versionId) {
        Map<String, Item> out = new TreeMap<>();
        for (NodeConfig nc : nodeConfigRepository.findByVersionId(versionId)) {
            Map<String, String> fields = new LinkedHashMap<>();
            for (WiringField field : WiringField.values()) {
                fields.put(field.key(), field.shown(nc));
            }
            Item item = new Item(NODE + ":" + nc.getNodeType().name(), NODE, nc.getNodeType().name(), fields);
            out.put(item.key(), item);
        }
        for (ContextScopeKind kind : ContextScopeKind.values()) {
            String field = kind == ContextScopeKind.CUSTOM_CONTEXT_NODES ? F_NODES : F_TYPES;
            contextScopeService.names(kind, versionId).forEach((name, values) -> {
                Map<String, String> fields = new LinkedHashMap<>();
                fields.put(field, listOf(values));
                Item item = new Item(kind.field() + ":" + name.toLowerCase(Locale.ROOT), kind.field(), name, fields);
                out.put(item.key(), item);
            });
        }
        return out;
    }

    // ===== apply =====

    /**
     * merge·되돌리기·rebase 가 대상 version 에 직접 쓴다 — branch 게이트를 타지 않는다(호출자가 이미 판정했다).
     * 값은 diff 의 문자열이 아니라 {@code sourceVersionId} 의 같은 항목에서 읽는다 — diff 의 값은 표시용이라 JSON 이
     * 펼쳐져 있고, 그것을 적으면 다음 diff 에 값은 같은데 글자만 다른 변경이 선다. 무엇을 옮길지는 항목의 변경 목록이
     * 정한다(rebase 에서 ours 를 고른 칸은 목록에서 빠져 온다).
     */
    @Transactional
    public void applyDiff(DiffEntry entry, Long targetVersionId, Long sourceVersionId) {
        String kind = entry.getDescription();
        if (NODE.equals(kind)) {
            applyNode(entry, targetVersionId, sourceVersionId);
            return;
        }
        ContextScopeKind scopeKind = Arrays.stream(ContextScopeKind.values())
                .filter(k -> k.field().equals(kind)).findFirst()
                .orElseThrow(() -> new IllegalStateException("모르는 배선 종류: " + kind));
        String name = entry.getName();
        switch (entry.getStatus()) {
            case DELETED -> contextScopeService.remove(scopeKind, targetVersionId, name);
            case ADDED, MODIFIED -> {
                String field = scopeKind == ContextScopeKind.CUSTOM_CONTEXT_NODES ? F_NODES : F_TYPES;
                if (!changes(entry, field)) return;
                Set<String> values = sourceVersionId == null ? null
                        : contextScopeService.names(scopeKind, sourceVersionId).get(name);
                if (values == null) {
                    log.warn("[Wiring] diff 원본이 없다 — 건너뛴다: {}={}, sourceVersionId={}", kind, name, sourceVersionId);
                    return;
                }
                if (scopeKind == ContextScopeKind.CUSTOM_CONTEXT_NODES) {
                    contextScopeService.setNames(scopeKind, targetVersionId, name, values);
                } else {
                    contextScopeService.set(scopeKind, targetVersionId, name,
                            values.stream().flatMap(v -> AgentType.fromStored(v).stream()).toList());
                }
            }
        }
    }

    private void applyNode(DiffEntry entry, Long targetVersionId, Long sourceVersionId) {
        NodeType nodeType = NodeType.byStoredName(entry.getName());
        if (nodeType == null) {
            log.warn("[Wiring] 모르는 node 의 diff — 건너뛴다: {}", entry.getName());
            return;
        }
        Optional<NodeConfig> existing = nodeConfigRepository.findByVersionIdAndNodeType(targetVersionId, nodeType);
        switch (entry.getStatus()) {
            case DELETED -> existing.ifPresent(nodeConfigRepository::delete);
            case ADDED, MODIFIED -> {
                Optional<NodeConfig> source = sourceVersionId == null ? Optional.empty()
                        : nodeConfigRepository.findByVersionIdAndNodeType(sourceVersionId, nodeType);
                if (source.isEmpty()) {
                    log.warn("[Wiring] diff 원본이 없다 — 건너뛴다: node={}, sourceVersionId={}", nodeType, sourceVersionId);
                    return;
                }
                NodeConfig from = source.get();
                NodeConfig row = existing.orElseGet(() -> NodeConfig.builder()
                        .universeId(universeOf(targetVersionId))
                        .versionId(targetVersionId)
                        .nodeType(nodeType)
                        .build());
                // ADDED 는 값이 없는 칸을 싣지 않는다 — 이미 선 행에 덮을 때 그 칸도 원본대로 비워야 하므로 전부 옮긴다.
                boolean all = entry.getStatus() == DiffStatus.ADDED;
                for (WiringField field : WiringField.values()) {
                    if (all || changes(entry, field.key())) field.copy(from, row);
                }
                nodeConfigRepository.save(row);
            }
        }
    }

    private static boolean changes(DiffEntry entry, String field) {
        return entry.getChanges() != null
                && entry.getChanges().stream().anyMatch(c -> field.equals(c.getField()));
    }

    private Long universeOf(Long versionId) {
        return layerVersionRepository.findById(versionId)
                .map(LayerVersion::getUniverseId)
                .orElseThrow(() -> new IllegalStateException("version 이 없습니다: " + versionId));
    }

    /** 집합을 diff 에 싣는 모양 — 빈 집합도 {@code "[]"} 로 남는다. */
    static String listOf(Set<String> values) {
        return "[" + String.join(", ", values) + "]";
    }
}
