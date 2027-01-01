package com.daquv.quvi.service.tool;

import com.daquv.quvi.agent.common.tool.NodeToolHandlers;
import com.daquv.quvi.config.bootstrap.SeedManifest;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.service.mcp.McpToolRegistry;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 릴리스가 seed manifest 로 선언한 도구의 기본 배치 — 어느 node 에 기본으로 붙고, 어느 node 에서 끌 수 없으며, 설정 화면에서
 * 어느 묶음에 서는가.
 *
 * <p>둘 다 행이 아니라 manifest 를 읽는다 — 행에 없는 표시·배선 값이라 version 마다 복사할 이유가 없다. 이름
 * 대조는 표기만 접고 옛 이름({@code formerNames})은 접지 않는다 — 핸들러가 받지 않는 이름이라 어디에도 기본으로
 * 붙지 않는다.
 */
@Component
public class NativeToolDefaults {

    public static final String MCP_CATEGORY = "MCP";
    public static final String OTHER_CATEGORY = "Other";

    private final Map<String, Set<NodeType>> defaultIn = new HashMap<>();
    private final Map<NodeType, List<String>> requiredIn = new EnumMap<>(NodeType.class);
    private final Map<String, String> categories = new HashMap<>();

    public NativeToolDefaults() {
        this(SeedManifest.readSeededToolDefaults(), SeedManifest.readSeededToolCategories(),
                SeedManifest.readSeededToolResidency(), SeedManifest.readSeededToolRequirements());
    }

    NativeToolDefaults(Map<String, List<String>> declaredDefaults, Map<String, String> declaredCategories,
            Map<String, List<String>> declaredResidency) {
        this(declaredDefaults, declaredCategories, declaredResidency, Map.of());
    }

    /**
     * 함정: 없는 node 나 tool-calling 이 아닌 node 를 {@code defaultIn}·{@code residentIn} 에 적거나 그 도구의 핸들러가
     * 없는 node 를 {@code defaultIn} 에 적으면 기동이 멈춘다 — 앞의 것은 적힌 값이 아무 일도 하지 않는데 읽는 사람은
     * 붙어 있다고(Resident 라고) 믿게 되고, 뒤의 것은 새 node 마다 부를 때마다 실패하는 도구를 기본으로 단다.
     * {@code requiredIn} 은 그 node 의 {@code defaultIn} 에도 있어야 한다 — 새 node 가 받지 않는 도구를 끌 수 없게 하면,
     * 처음 만든 배선과 실행이 받는 배선이 갈린다.
     */
    NativeToolDefaults(Map<String, List<String>> declaredDefaults, Map<String, String> declaredCategories,
            Map<String, List<String>> declaredResidency, Map<String, List<String>> declaredRequirements) {
        // residentIn 은 ToolDeferral 이 처음 도구를 실을 때에야 읽고 모르는 이름은 조용히 버린다 — 오타가
        // Resident 도구를 말없이 Deferred 로 바꾸지 않도록 여기서 기동 때 함께 검사한다.
        declaredResidency.forEach((name, nodeNames) -> nodeNames.forEach(
                nodeName -> toolCallingNode(name, "residentIn", nodeName)));
        declaredDefaults.forEach((name, nodeNames) -> {
            Set<NodeType> nodes = EnumSet.noneOf(NodeType.class);
            for (String nodeName : nodeNames) {
                NodeType nt = toolCallingNode(name, "defaultIn", nodeName);
                if (!NodeToolHandlers.handles(nt, name)) {
                    throw new IllegalStateException("seed tool " + name + " defaultIn names " + nt
                            + ", which has no handler for it");
                }
                nodes.add(nt);
            }
            defaultIn.put(key(name), nodes);
        });
        declaredRequirements.forEach((name, nodeNames) -> nodeNames.forEach(nodeName -> {
            NodeType nt = toolCallingNode(name, "requiredIn", nodeName);
            if (!isDefaultIn(name, nt)) {
                throw new IllegalStateException("seed tool " + name + " requiredIn names " + nt
                        + ", which its defaultIn does not");
            }
            requiredIn.computeIfAbsent(nt, unused -> new ArrayList<>()).add(name);
        }));
        declaredCategories.forEach((name, category) -> categories.put(key(name), category));
    }

    private static NodeType toolCallingNode(String tool, String field, String nodeName) {
        NodeType nt = NodeType.valueOf(nodeName.trim());
        if (!nt.isToolCalling()) {
            throw new IllegalStateException("seed tool " + tool + " " + field + " names " + nt
                    + ", which is not a tool-calling node");
        }
        return nt;
    }

    /** seed 에 없는 이름(운영자가 만든 도구·MCP 도구·옛 이름)은 어느 node 에도 기본으로 붙지 않는다. */
    public boolean isDefaultIn(String toolName, NodeType nodeType) {
        Set<NodeType> nodes = defaultIn.get(key(toolName));
        return nodes != null && nodes.contains(nodeType);
    }

    /** 그 node 에서 끌 수 없는 도구 — 편집기와 설정 카드가 끄기를 거절하고, 실행은 배선에 없어도 싣는다. */
    public boolean isRequiredIn(String toolName, NodeType nodeType) {
        String k = key(toolName);
        return requiredIn.getOrDefault(nodeType, List.of()).stream().anyMatch(name -> key(name).equals(k));
    }

    /**
     * {@code linked} 뒤에 그 node 의 필수 도구 중 빠진 것을 붙인 목록. 저장된 배선은 바꾸지 않는다 — 필수가 된 뒤에도 옛 배선을
     * 든 version(이미 병합된 main 커밋 포함)이 그 도구를 받게 하려는 것이다.
     *
     * @param active 그 version 의 active 도구 이름 — 없는 도구는 붙이지 않는다(쓰는 곳이 해석하지 못한다). 붙는 이름은 이 표기를 따른다
     */
    public List<String> withRequired(NodeType nodeType, List<String> linked, Collection<String> active) {
        List<String> required = requiredIn.getOrDefault(nodeType, List.of());
        if (required.isEmpty()) return linked;
        Set<String> present = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        present.addAll(linked);
        List<String> out = new ArrayList<>(linked);
        for (String name : active) {
            if (isRequiredIn(name, nodeType) && present.add(name)) out.add(name);
        }
        return out;
    }

    public String categoryOf(String toolName) {
        if (toolName == null) return OTHER_CATEGORY;
        if (toolName.contains(McpToolRegistry.NAMESPACE_SEPARATOR)) return MCP_CATEGORY;
        return categories.getOrDefault(key(toolName), OTHER_CATEGORY);
    }

    // ToolName#canonicalKey 를 쓰지 않는다 — 그것은 옛 이름을 지금 이름으로 접는 대조 값용이라, 여기서 쓰면 옛 이름의
    // 행이 기본 배선에 그 옛 이름째 붙는다.
    private static String key(String toolName) {
        return toolName == null ? null : toolName.trim().toLowerCase(Locale.ROOT);
    }
}
