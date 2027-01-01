package com.daquv.quvi.agent.common.tool;

import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import com.daquv.quvi.config.bootstrap.SeedManifest;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.dto.tool.ConversationMessage;
import com.daquv.quvi.dto.tool.ToolDefinition;
import com.daquv.quvi.service.mcp.McpToolRegistry;
import com.daquv.quvi.service.mcp.server.McpVocCatalog;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.extern.slf4j.Slf4j;

/**
 * 한 node 의 도구 싣기 — Resident 만 정의째 싣고 나머지(Deferred)는 이름만 system prompt 에
 * 세운다. 모델이 {@link #LOAD_TOOLS} 로 펼친 것만 다음 호출부터 실린다. node 하나에 하나, 만든 뒤 바뀌지 않는다.
 *
 * <p><b>펼친 상태를 따로 들지 않고 대화에서 읽는다.</b> 대화에 남은 {@code LoadTools} 성공 결과가 곧 펼친
 * 증거다 — 압축·절단으로 그 결과가 사라지면 스키마도 모델 눈앞에서 사라진 것이라 다시 미루는 것이 맞다.
 * 집합으로 들면 session 복원·취소·압축마다 그 집합을 대화와 맞춰야 한다.
 */
@Slf4j
public final class ToolDeferral {

    public static final String LOAD_TOOLS = "LoadTools";
    static final String ARG_NAMES = "names";

    private static final ToolDeferral NONE = new ToolDeferral(List.of(), Set.of(), Map.of(), Map.of());

    private final List<ToolDefinition> linked;
    /** {@link #key} → 정의. link 순서를 지킨다. */
    private final Map<String, ToolDefinition> deferred;
    private final ToolDefinition loadTools;
    private final String catalog;

    private ToolDeferral(List<ToolDefinition> linked, Set<String> residentNames, Map<String, String> groups,
            Map<String, String> groupWhens) {
        this.linked = linked;
        Map<String, ToolDefinition> byName = new LinkedHashMap<>();
        for (ToolDefinition d : linked) {
            if (!isResident(d.getName(), residentNames)) {
                byName.put(key(d.getName()), d);
            }
        }
        this.deferred = byName;
        this.loadTools = byName.isEmpty() ? null : loadToolsDefinition(byName.values());
        this.catalog = byName.isEmpty() ? "" : catalogBlock(byName.values(), linked, groups, groupWhens);
    }

    public static ToolDeferral of(NodeType nodeType, List<ToolDefinition> linked) {
        return of(nodeType, linked, null);
    }

    /**
     * @param residentOverride nullable. node override 의 {@code residentTools} — 있으면 seed 기본값을 <b>대신한다</b>
     *                         (빈 목록은 "전부 Deferred"). {@link #isPinnedResident} 인 tool 은 이 값과 무관하게 Resident 다
     */
    public static ToolDeferral of(NodeType nodeType, List<ToolDefinition> linked,
            List<String> residentOverride) {
        Set<String> resident = residentOverride != null ? new LinkedHashSet<>(residentOverride)
                : defaultResident(nodeType);
        return of(linked, resident, Manifest.GROUPS, Manifest.GROUP_WHENS);
    }

    /** override 가 없을 때 이 node 종류에서 Resident 인 이름 — seed manifest 의 {@code residentIn} 과 코드가 정한 것. */
    public static Set<String> defaultResident(NodeType nodeType) {
        Set<String> resident = new LinkedHashSet<>();
        if (nodeType != null) {
            Manifest.RESIDENCY.forEach((tool, nodeTypes) -> {
                if (nodeTypes.stream().anyMatch(nodeType.name()::equalsIgnoreCase)) {
                    resident.add(tool);
                }
            });
        }
        return resident;
    }

    static ToolDeferral of(List<ToolDefinition> linked, Set<String> residentNames, Map<String, String> groups) {
        return of(linked, residentNames, groups, Map.of());
    }

    static ToolDeferral of(List<ToolDefinition> linked, Set<String> residentNames, Map<String, String> groups,
            Map<String, String> groupWhens) {
        if (linked == null || linked.isEmpty()) {
            return NONE;
        }
        Set<String> resident = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        resident.addAll(residentNames);
        Map<String, String> byName = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        byName.putAll(groups);
        return new ToolDeferral(linked.stream().filter(d -> d != null && d.getName() != null).toList(),
                resident, byName, groupWhens);
    }

    // Skill 은 manifest 와 무관하게 Resident — custom skill 목록이 system prompt 에 서는데 부를 도구가
    // 이름만 실려 있으면 그 목록이 거짓말이 된다. AskUserQuestion 도 어느 node 에서든 Resident — 되물음은
    // 작업 종류와 무관하게 언제든 필요하고, 펼치는 한 번을 치러야 하면 모델은 묻지 않고 추측한다.
    private static boolean isResident(String name, Set<String> residentNames) {
        return residentNames.contains(name) || isPinnedResident(name);
    }

    /** 어느 node 에서도, override 로도 Deferred 가 되지 않는 tool. */
    public static boolean isPinnedResident(String name) {
        return ToolName.SKILL.matches(name) || ToolName.ASK_USER_QUESTION.matches(name);
    }

    private static boolean trails(String name) {
        return ToolName.SKILL.matches(name) || ToolName.ASK_USER_QUESTION.matches(name);
    }

    public boolean active() {
        return !deferred.isEmpty();
    }

    public boolean isDeferred(String toolName) {
        return toolName != null && deferred.containsKey(key(toolName));
    }

    /** system prompt 말미에 붙일 Deferred 이름 목록. 미루지 않는 node 는 빈 문자열. */
    public String catalog() {
        return catalog;
    }

    /** node 가 보내는 system prompt — {@code prompt}(nullable) 말미에 {@link #catalog()} 를 붙인다. */
    public String withCatalog(String prompt) {
        if (catalog.isEmpty()) {
            return prompt;
        }
        return (prompt == null || prompt.isBlank()) ? catalog : prompt + "\n\n" + catalog;
    }

    public String load(Map<String, Object> arguments, List<ConversationMessage> conversation) {
        return load(arguments, conversation, Set.of(), Map.of());
    }

    /**
     * {@code LoadTools} 실행. 모르는 이름이 하나라도 있으면 아무것도 펼치지 않는다 — 일부만 펼치면 모델은
     * 무엇이 실렸는지 응답을 다시 맞춰 봐야 하고, 대개는 맞춰 보지 않는다.
     *
     * @param notAttached 이 사람이 쓸 수 있는데 이 node 에 붙지 않은 도구 이름(표기 무관) — 이 이름은 "모른다" 가 아니라
     *                    {@link #notAttachedNote} 로 답한다
     * @param withheld    이 사람의 역할이 싣지 않는 도구 이름(표기 무관) → {@link #roleWithheldNote} — 그 이름도 "모른다" 가
     *                    아니라 그 글로 답한다
     */
    public String load(Map<String, Object> arguments, List<ConversationMessage> conversation,
            Collection<String> notAttached, Map<String, String> withheld) {
        List<String> names = names(arguments == null ? null : arguments.get(ARG_NAMES));
        if (names.isEmpty()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                    ARG_NAMES + " is required. Deferred tools: " + deferredNames());
        }
        List<String> unknown = new ArrayList<>();
        List<String> turnedOff = new ArrayList<>();
        List<String> withheldNotes = new ArrayList<>();
        List<String> alreadyAvailable = new ArrayList<>();
        List<ToolDefinition> toLoad = new ArrayList<>();
        Set<String> loaded = loadedIn(conversation);
        for (String name : new LinkedHashSet<>(names)) {
            ToolDefinition d = deferred.get(key(name));
            if (d != null) {
                if (loaded.contains(key(name))) {
                    alreadyAvailable.add(d.getName());
                } else {
                    toLoad.add(d);
                }
            } else if (linked.stream().anyMatch(t -> key(t.getName()).equals(key(name)))) {
                alreadyAvailable.add(name);
            } else if (notAttached.stream().anyMatch(n -> key(n).equals(key(name)))) {
                turnedOff.add(name);
            } else {
                String note = withheldNote(withheld, name);
                if (note != null) {
                    withheldNotes.add(note);
                } else {
                    unknown.add(name);
                }
            }
        }
        if (!unknown.isEmpty() || !turnedOff.isEmpty() || !withheldNotes.isEmpty()) {
            // 붙지 않은 도구를 "Unknown" 이라 하면 모델은 제품에 없거나 권한이 없다고 답한다 — 붙이면 되는 것인데. 역할이 싣지
            // 않는 도구도 같다: 다른 도구의 설명이 그 이름을 부르면 모델은 펼치려 들고, "Unknown" 이면 누구에게 부탁할지 말하지 못한다.
            StringBuilder message = new StringBuilder();
            if (!unknown.isEmpty()) {
                message.append("Unknown tool ").append(unknown).append(". ");
            }
            if (!turnedOff.isEmpty()) {
                message.append(notAttachedNote(turnedOff)).append(' ');
            }
            withheldNotes.forEach(note -> message.append(note).append(' '));
            message.append("Nothing was loaded. Deferred tools: ").append(deferredNames());
            return ToolResponse.error(unknown.isEmpty() ? ToolResponse.TOOL_NOT_AVAILABLE : ToolResponse.INVALID_ARGUMENT,
                    message.toString());
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("loaded", toLoad.stream().map(ToolDefinition::getName).toList());
        if (!alreadyAvailable.isEmpty()) {
            data.put("alreadyAvailable", alreadyAvailable);
        }
        // 스키마를 결과에도 싣는다 — 다음 호출의 tool 배열에 실리기 전, 이 결과를 읽는 지금 인자를 짤 수 있게.
        data.put("tools", toLoad.stream().map(d -> {
            Map<String, Object> tool = new LinkedHashMap<>();
            tool.put("name", d.getName());
            tool.put("description", d.getDescription());
            tool.put("parameters", d.getParameters());
            return tool;
        }).toList());
        return ToolResponse.success(data);
    }

    /**
     * 이 사람이 쓸 수 있는데 node 에 붙지 않은 도구를 부르거나 펼치려 할 때의 답 — 꺼져 있을 뿐 제품에 없는 것이 아니라는 것과
     * 붙이는 곳. 붙이는 길이 agent 의 설정 카드라, 붙지 않은 도구 목록을 받는 node(agent)에서만 쓴다.
     */
    public static String notAttachedNote(List<String> toolNames) {
        boolean one = toolNames.size() == 1;
        String quoted = String.join(", ", toolNames.stream().map(n -> "'" + n + "'").toList());
        return (one ? "Tool " : "Tools ") + quoted + (one ? " is" : " are")
                + " not attached to this Node, so this conversation does not have " + (one ? "it — it is" : "them — they are")
                + " turned off here, not missing from the product. A person attaches " + (one ? "it" : "them")
                + " on the Agent screen, on a Branch (main has " + (one ? "it" : "them") + " after merge): read this "
                + "Node's current toolNames with ListContexts area agentNodes, then put up an EditContext area "
                + "agentNodes card with that list plus " + String.join(", ", toolNames)
                + ". Tell the person this and offer the card.";
    }

    private static String withheldNote(Map<String, String> withheld, String name) {
        for (Map.Entry<String, String> e : withheld.entrySet()) {
            if (key(e.getKey()).equals(key(name))) {
                return e.getValue();
            }
        }
        return null;
    }

    /** 대화에 남은 LoadTools 성공 결과의 {@code loaded} 를 모은다. */
    Set<String> loadedIn(List<ConversationMessage> conversation) {
        Set<String> loaded = new LinkedHashSet<>();
        ToolResults.forEachPair(conversation, (call, content) -> {
            if (LOAD_TOOLS.equalsIgnoreCase(call.getName())) {
                collectLoaded(content, loaded);
            }
        });
        return loaded;
    }

    private void collectLoaded(String toolResult, Set<String> into) {
        if (toolResult == null || toolResult.isBlank()) {
            return;
        }
        try {
            JsonNode root = JsonMappers.DEFAULT.readTree(toolResult);
            if (!root.path("success").asBoolean(false)) {
                return;
            }
            for (JsonNode name : root.path("data").path("loaded")) {
                String key = key(name.asText());
                if (deferred.containsKey(key)) {
                    into.add(key);
                }
            }
        } catch (Exception e) {
            // 압축이 결과 본문을 요약으로 바꿨으면 여기 온다 — 펼친 증거가 없으니 다시 미룬다.
            log.debug("LoadTools 결과 해석 실패 — 펼치지 않은 것으로 본다: {}", e.toString());
        }
    }

    private List<String> deferredNames() {
        return deferred.values().stream().map(ToolDefinition::getName).toList();
    }

    private static List<String> names(Object raw) {
        List<String> out = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object o : list) {
                if (o != null && !o.toString().isBlank()) {
                    out.add(o.toString().trim());
                }
            }
        } else if (raw instanceof String s && !s.isBlank()) {
            out.add(s.trim());
        }
        return out;
    }

    // 내장 도구 이름은 표기를 가리지 않지만 MCP 도구는 namespaced 이름 그대로가 식별자다 — 접으면 대소문자만 다른
    // 두 MCP 도구 중 뒤의 것이 앞의 것을 덮어 앞의 것은 펼칠 수도 부를 수도 없다(도구 경계 검사와 같은 규칙).
    private static String key(String toolName) {
        return toolName.contains(McpToolRegistry.NAMESPACE_SEPARATOR) ? toolName : toolName.toLowerCase(Locale.ROOT);
    }

    // 스키마가 node 마다 다르다(enum 이 그 node 의 Deferred 이름) — 그래서 seed 행이 아니라 여기서 만든다.
    private static ToolDefinition loadToolsDefinition(Iterable<ToolDefinition> deferredTools) {
        List<String> names = new ArrayList<>();
        deferredTools.forEach(d -> names.add(d.getName()));
        Map<String, Object> items = new LinkedHashMap<>();
        items.put("type", "string");
        items.put("enum", names);
        Map<String, Object> namesProp = new LinkedHashMap<>();
        namesProp.put("type", "array");
        namesProp.put("items", items);
        namesProp.put("minItems", 1);
        namesProp.put("description", "Names of the tools to expand, exactly as listed under Deferred tools in the system prompt");
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("type", "object");
        parameters.put("required", List.of(ARG_NAMES));
        parameters.put("properties", Map.of(ARG_NAMES, namesProp));
        return ToolDefinition.builder()
                .name(LOAD_TOOLS)
                .description("Expands the definitions of tools listed by name only (Deferred tools in the system "
                        + "prompt). An expanded tool can be called from the next call on and stays expanded while "
                        + "this result remains in the conversation. Expand the tools a task needs together in one call")
                .parameters(parameters)
                .build();
    }

    private static String catalogBlock(Iterable<ToolDefinition> deferredTools, List<ToolDefinition> standing,
            Map<String, String> groups, Map<String, String> groupWhens) {
        Map<String, List<ToolDefinition>> byGroup = new LinkedHashMap<>();
        List<String> ungrouped = new ArrayList<>();
        for (ToolDefinition d : deferredTools) {
            String group = groups.get(d.getName());
            if (group == null) {
                ungrouped.add(d.getName());
            } else {
                byGroup.computeIfAbsent(group, g -> new ArrayList<>()).add(d);
            }
        }
        Set<String> stands = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        standing.forEach(d -> stands.add(d.getName()));
        StringBuilder sb = new StringBuilder("# Deferred tools\n")
                .append("The tools below are listed by name only. Expand them with ").append(LOAD_TOOLS)
                .append(" before calling — an expanded tool can be called from the next call on. ")
                .append("Expand the tools a task needs together in one call.\n");
        // 머리만으로는 어떤 질문이 이 묶음으로 오는지 모른다 — skill 은 적용 조건을 문장으로 광고하는데 도구가
        // 이름만 내놓으면 모델은 단서가 많은 skill 쪽으로 쏠린다. 그래서 묶음이 답하는 질문을 함께 세운다.
        // when 은 묶음 전체가 답하는 질문이라, 묶음의 일부만 선 node 에서 세우면 모델은 없는 도구의 일을 선 도구로 하려
        // 든다. 그때는 선 도구마다 제 설명의 첫 문장을 세운다.
        byGroup.forEach((group, tools) -> {
            String when = groupWhens.get(group);
            if (when == null || wholeGroupStands(group, groups, stands)) {
                sb.append("- ").append(group).append(": ")
                        .append(String.join(", ", tools.stream().map(ToolDefinition::getName).toList()));
                if (when != null) {
                    sb.append(" — ").append(when);
                }
                sb.append('\n');
                return;
            }
            sb.append("- ").append(group).append(":\n");
            for (ToolDefinition d : tools) {
                sb.append("  - ").append(d.getName());
                String first = firstSentence(d.getDescription());
                if (first != null) {
                    sb.append(" — ").append(first);
                }
                sb.append('\n');
            }
        });
        if (!ungrouped.isEmpty()) {
            sb.append("- ").append(byGroup.isEmpty() ? "" : "Other: ")
                    .append(String.join(", ", ungrouped)).append('\n');
        }
        return sb.toString();
    }

    private static boolean wholeGroupStands(String group, Map<String, String> groups, Set<String> stands) {
        return groups.entrySet().stream()
                .filter(e -> group.equals(e.getValue()))
                .allMatch(e -> stands.contains(e.getKey()));
    }

    // seed 설명의 첫 문장은 펼치기 전에 읽히도록 쓴다(동작과 대상, 부작용) — 문장 끝은 ". " 로 가른다.
    static String firstSentence(String description) {
        if (description == null || description.isBlank()) {
            return null;
        }
        String d = description.strip();
        int end = d.indexOf(". ");
        return end < 0 ? d : d.substring(0, end + 1);
    }

    /** manifest 는 jar 안의 배포 산출물이라 런타임에 바뀌지 않는다 — 클래스 로드 시 한 번만 읽는다. */
    private static final class Manifest {
        static final Map<String, List<String>> RESIDENCY;
        static final Map<String, String> GROUPS;
        static final Map<String, String> GROUP_WHENS;

        static {
            Map<String, List<String>> residency = Map.of();
            Map<String, String> groups = Map.of();
            Map<String, String> groupWhens = Map.of();
            try {
                residency = SeedManifest.readSeededToolResidency();
                groups = SeedManifest.readSeededToolGroups();
                groupWhens = SeedManifest.readSeededToolGroupWhens();
            } catch (RuntimeException e) {
                // 못 읽으면 Resident 가 없는 것으로 본다 — 도구가 많은 node 는 전부 이름만 싣지만 LoadTools 로
                // 모두 펼칠 수 있어 잠기는 도구는 없다.
                log.error("tool manifest 의 residentIn/group 읽기 실패: {}", e.toString());
            }
            RESIDENCY = residency;
            // 데이터 표면에서 오는 도구는 manifest 밖이라 묶음이 없다 — RegisterVoc 를 이름만 세우면 "틀렸어" 같은 말에는 열리지
            // 않고 이름과 맞는 "VOC" 라는 말에만 열린다. 그래서 권유 시점을 묶음 문장으로 세운다.
            Map<String, String> allGroups = new LinkedHashMap<>(groups);
            allGroups.put(McpVocCatalog.TOOL_REGISTER_VOC, McpVocCatalog.GROUP);
            Map<String, String> allWhens = new LinkedHashMap<>(groupWhens);
            allWhens.put(McpVocCatalog.GROUP, McpVocCatalog.WHEN);
            GROUPS = allGroups;
            GROUP_WHENS = allWhens;
        }
    }
}
