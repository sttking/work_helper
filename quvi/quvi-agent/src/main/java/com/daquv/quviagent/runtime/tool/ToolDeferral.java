package com.daquv.quviagent.runtime.tool;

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
import java.util.stream.Stream;

import com.daquv.quviagent.areas.SettingBundle;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.ops.GetDesktopAppLogTool;
import com.daquv.quviagent.pccall.CheckPcFolderHoldTool;
import com.daquv.quviagent.pccall.ControlPcTool;
import com.daquv.quviagent.pccall.EditPcFilesTool;
import com.daquv.quviagent.pccall.PcCameraTool;
import com.daquv.quviagent.pccall.LookAtPcTool;
import com.daquv.quviagent.pccall.PcShellTool;
import com.daquv.quviagent.pccall.ReadPcFilesTool;
import com.daquv.quviagent.ops.OperationTools;
import com.daquv.quviagent.runtime.compaction.ContextCompactor;
import com.daquv.quviagent.runtime.tool.audit.ReadAgentAuditLogTool;
import com.daquv.quviagent.runtime.tool.canvas.ControlCanvasTool;
import com.daquv.quviagent.runtime.tool.context.AddContextTool;
import com.daquv.quviagent.runtime.tool.context.DeleteContextTool;
import com.daquv.quviagent.runtime.tool.context.EditContextTool;
import com.daquv.quviagent.runtime.tool.context.GetContextTool;
import com.daquv.quviagent.runtime.tool.context.ListContextsTool;
import com.daquv.quviagent.runtime.tool.canvas.LoadFromCanvasTool;
import com.daquv.quviagent.runtime.tool.canvas.LookAtCanvasTool;
import com.daquv.quviagent.runtime.tool.canvas.OpenInCanvasTool;
import com.daquv.quviagent.runtime.tool.canvas.SaveAsAppTool;
import com.daquv.quviagent.runtime.tool.apps.DeleteMovedReportTool;
import com.daquv.quviagent.runtime.tool.apps.ExportAppTool;
import com.daquv.quviagent.runtime.tool.apps.ImportAppTool;
import com.daquv.quviagent.runtime.tool.apps.ListAppReportVersionsTool;
import com.daquv.quviagent.runtime.tool.apps.LoadAppReportVersionTool;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.usage.report.ReadUsageTool;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.extern.slf4j.Slf4j;

/**
 * 한 루프의 도구 싣기 — Resident 만 정의째 싣고 나머지(Deferred)는 이름만 system prompt 에 세운다. 모델이 {@link #LOAD_TOOLS} 로
 * 펼친 것만 다음 호출부터 실린다. 루프 하나에 하나, 만든 뒤 바뀌지 않는다. quvi-data 의 {@code ToolDeferral} 을 옮긴 것이다.
 *
 * <p><b>펼친 상태를 따로 들지 않고 대화에서 읽는다.</b> 대화에 남은 {@code LoadTools} 성공 결과가 곧 펼친
 * 증거다 — 절단으로 그 결과가 사라지면 스키마도 모델 눈앞에서 사라진 것이라 다시 미루는 것이 맞다.
 * 집합으로 들면 session 복원·취소·압축·물리기마다 그 집합을 대화와 맞춰야 한다. 압축이 접은 결과 가운데 쓰고 있던 도구는
 * 압축이 요약 head 에 {@link #carriedLine} 으로 적어, 그것도 대화에 남은 증거다.
 */
@Slf4j
public final class ToolDeferral {

    public static final String LOAD_TOOLS = "LoadTools";
    static final String ARG_NAMES = "names";
    // 요약 head 의 한 줄 — 모델이 읽고, 다음 호출의 도구 목록을 짓는 code 도 읽는다. 저장된 대화에 남아 바꾸지 않는다.
    private static final String CARRIED_HEAD = "Tools still expanded, call them without LoadTools: ";

    // MCP 도구의 이름 칸막이(서버 이름과 도구 이름 사이) — quvi-data 의 McpToolRegistry.NAMESPACE_SEPARATOR 와 같다.
    private static final String NAMESPACE_SEPARATOR = "__";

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

    public static ToolDeferral of(List<ToolDefinition> linked) {
        return of(linked, List.of());
    }

    /**
     * @param alsoResident 기본값이 미루는 도구라도 정의째 싣는 이름 — 부모가 이름으로 골라 준 서브에이전트의 도구. {@link #isPinnedResident}
     *                     인 도구는 이 값과 무관하게 Resident 다
     */
    public static ToolDeferral of(List<ToolDefinition> linked, Collection<String> alsoResident) {
        return of(linked, alsoResident, ServerGroups.NONE);
    }

    /**
     * @param servers 붙은 MCP 서버의 도구 — 어느 서버의 도구든 모두 Deferred 이고, 그 서버의 묶음으로 선다
     */
    public static ToolDeferral of(List<ToolDefinition> linked, Collection<String> alsoResident, ServerGroups servers) {
        Set<String> resident = new LinkedHashSet<>(alsoResident);
        if (linked != null) {
            linked.stream().filter(d -> d != null && d.getName() != null && !Manifest.defersByDefault(d.getName())
                            && !servers.groupOf().containsKey(d.getName()))
                    .forEach(d -> resident.add(d.getName()));
        }
        Map<String, String> groups = new LinkedHashMap<>(Manifest.GROUPS);
        servers.groupOf().forEach(groups::putIfAbsent);
        Map<String, String> whens = new LinkedHashMap<>(Manifest.GROUP_WHENS);
        servers.whens().forEach(whens::putIfAbsent);
        return of(linked, resident, groups, whens);
    }

    /**
     * 붙은 MCP 서버마다 한 묶음 — 묶음의 머리는 서버 이름, "언제" 는 그 서버의 {@code instructions} 첫 문장이다. 도구 이름으로
     * 서버의 도구를 가르지 않는다: 모든 MCP 도구가 같은 규칙이다.
     *
     * @param groupOf 도구 이름 → 서버 이름
     * @param whens   서버 이름 → 그 묶음을 펼칠 때(instructions 첫 문장). 없으면 묶음에 "언제" 가 없다
     */
    public record ServerGroups(Map<String, String> groupOf, Map<String, String> whens) {

        public static final ServerGroups NONE = new ServerGroups(Map.of(), Map.of());

        public ServerGroups {
            groupOf = Map.copyOf(groupOf);
            whens = Map.copyOf(whens);
        }

        /**
         * 서버가 여럿일 때 — 도구마다 그것을 낸 서버의 묶음이고, 묶음의 "언제" 는 그 서버의 {@code instructions} 첫 문장이다.
         *
         * @param toolServers  도구 이름 → 서버 이름
         * @param instructions 서버 이름 → 그 서버의 {@code instructions}
         */
        public static ServerGroups of(Map<String, String> toolServers, Collection<String> tools,
                                      Map<String, String> instructions) {
            Map<String, String> groupOf = new LinkedHashMap<>();
            tools.forEach(t -> {
                if (toolServers.containsKey(t)) {
                    groupOf.put(t, toolServers.get(t));
                }
            });
            Map<String, String> whens = new LinkedHashMap<>();
            instructions.forEach((server, text) -> {
                String when = firstSentence(text);
                if (when != null) {
                    whens.put(server, when);
                }
            });
            return new ServerGroups(groupOf, whens);
        }

        /** 서버 하나의 도구 — {@code instructions} 가 비었으면 "언제" 없이 이름만 선다. */
        public static ServerGroups of(String server, Collection<String> tools, String instructions) {
            Map<String, String> groupOf = new LinkedHashMap<>();
            tools.forEach(t -> groupOf.put(t, server));
            String when = firstSentence(instructions);
            return new ServerGroups(groupOf, when == null ? Map.of() : Map.of(server, when));
        }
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

    // Skill 은 어느 루프에서나 Resident — custom skill 목록이 system prompt 에 서는데 부를 도구가
    // 이름만 실려 있으면 그 목록이 거짓말이 된다. AskUserQuestion 도 어디서든 Resident — 되물음은
    // 작업 종류와 무관하게 언제든 필요하고, 펼치는 한 번을 치러야 하면 모델은 묻지 않고 추측한다.
    private static boolean isResident(String name, Set<String> residentNames) {
        return residentNames.contains(name) || isPinnedResident(name);
    }

    /** 어느 루프에서도 Deferred 가 되지 않는 tool. */
    public static boolean isPinnedResident(String name) {
        return SkillTool.NAME.equalsIgnoreCase(name) || AskUserQuestionTool.NAME.equalsIgnoreCase(name);
    }

    private static boolean trails(String name) {
        return isPinnedResident(name);
    }

    public boolean active() {
        return !deferred.isEmpty();
    }

    public boolean isDeferred(String toolName) {
        return toolName != null && deferred.containsKey(key(toolName));
    }

    public boolean isLoadTools(String toolName) {
        return active() && LOAD_TOOLS.equalsIgnoreCase(toolName);
    }

    /** 미루는 도구의 이름 — link 순서. */
    public List<String> deferredNames() {
        return deferred.values().stream().map(ToolDefinition::getName).toList();
    }

    /** system prompt 말미에 붙일 Deferred 이름 목록. 미루지 않는 루프는 빈 문자열. */
    public String catalog() {
        return catalog;
    }

    /** 루프가 보내는 system prompt — {@code prompt}(nullable) 말미에 {@link #catalog()} 를 붙인다. */
    public String withCatalog(String prompt) {
        if (catalog.isEmpty()) {
            return prompt;
        }
        return (prompt == null || prompt.isBlank()) ? catalog : prompt + "\n\n" + catalog;
    }

    /**
     * 이번 호출에 실을 정의. 순서: Resident(Skill·AskUserQuestion 제외) → LoadTools → AskUserQuestion·Skill
     * → 펼친 Deferred. 같은 대화면 같은 목록이다 — 도구 배열은 prompt 의 맨 앞이라 순서가 바뀌면 prompt cache 가 통째로 떨어진다.
     */
    public List<ToolDefinition> activeTools(List<LlmMessage> conversation) {
        if (!active()) {
            return linked;
        }
        Set<String> loaded = loadedIn(conversation);
        List<ToolDefinition> out = new ArrayList<>();
        List<ToolDefinition> trailing = new ArrayList<>();
        for (ToolDefinition d : linked) {
            if (isDeferred(d.getName())) {
                continue;
            }
            (trails(d.getName()) ? trailing : out).add(d);
        }
        out.add(loadTools);
        out.addAll(trailing);
        for (Map.Entry<String, ToolDefinition> e : deferred.entrySet()) {
            if (loaded.contains(e.getKey())) {
                out.add(e.getValue());
            }
        }
        return out;
    }

    /**
     * {@code LoadTools} 실행. 모르는 이름이 하나라도 있으면 아무것도 펼치지 않는다 — 일부만 펼치면 모델은
     * 무엇이 실렸는지 응답을 다시 맞춰 봐야 하고, 대개는 맞춰 보지 않는다.
     */
    public String load(Map<String, Object> arguments, List<LlmMessage> conversation) {
        List<String> names = names(arguments == null ? null : arguments.get(ARG_NAMES));
        if (names.isEmpty()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                    ARG_NAMES + " is required. Deferred tools: " + deferredNames());
        }
        List<String> unknown = new ArrayList<>();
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
            } else {
                unknown.add(name);
            }
        }
        if (!unknown.isEmpty()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "Unknown tool " + unknown
                    + ". Nothing was loaded. Deferred tools: " + deferredNames());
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

    /** 대화에 남은 LoadTools 성공 결과의 {@code loaded} 와 요약 head 가 적은 것을 모은다. */
    Set<String> loadedIn(List<LlmMessage> conversation) {
        Set<String> loaded = new LinkedHashSet<>();
        if (conversation != null) {
            collectCarried(conversation, loaded);
        }
        ToolResults.forEachPair(conversation, (call, content) -> {
            if (LOAD_TOOLS.equalsIgnoreCase(call.getName())) {
                collectLoaded(content, loaded);
            }
        });
        return loaded;
    }

    /**
     * 압축이 접는 구간에서 펼친 도구 가운데 이 대화가 실제로 부른 것을 적은 줄. 없으면 빈 글 — 펼치고 쓰지 않은 것까지 나르면 긴 대화의
     * 도구 정의가 줄지 않는다.
     */
    String carriedLine(List<LlmMessage> folded, List<LlmMessage> kept) {
        Set<String> called = new LinkedHashSet<>();
        // 앞 압축이 적은 도구는 부른 것이다 — 그 호출은 이미 접혀 대화에 없다.
        collectCarried(folded, called);
        for (List<LlmMessage> part : List.of(folded, kept)) {
            for (LlmMessage m : part) {
                if (m.getToolCalls() != null) {
                    m.getToolCalls().stream().filter(c -> c != null && c.getName() != null)
                            .forEach(c -> called.add(key(c.getName())));
                }
            }
        }
        Set<String> loaded = loadedIn(folded);
        List<String> names = deferred.entrySet().stream()
                .filter(e -> loaded.contains(e.getKey()) && called.contains(e.getKey()))
                .map(e -> e.getValue().getName()).toList();
        return names.isEmpty() ? "" : CARRIED_HEAD + String.join(", ", names);
    }

    private void collectCarried(List<LlmMessage> conversation, Set<String> into) {
        for (LlmMessage m : conversation) {
            if (!"user".equals(m.getRole())) {
                continue;
            }
            ContextCompactor.carriedOf(m.getContent()).lines().filter(l -> l.startsWith(CARRIED_HEAD))
                    .flatMap(l -> Stream.of(l.substring(CARRIED_HEAD.length()).split(", ")))
                    .map(ToolDeferral::key).filter(deferred::containsKey).forEach(into::add);
        }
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
    // 두 MCP 도구 중 뒤의 것이 앞의 것을 덮어 앞의 것은 펼칠 수도 부를 수도 없다.
    private static String key(String toolName) {
        return toolName.contains(NAMESPACE_SEPARATOR) ? toolName : toolName.toLowerCase(Locale.ROOT);
    }

    // 스키마가 루프마다 다르다(enum 이 그 루프의 Deferred 이름) — 그래서 고정 정의가 아니라 여기서 만든다.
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
        // when 은 묶음 전체가 답하는 질문이라, 묶음의 일부만 선 루프에서 세우면 모델은 없는 도구의 일을 선 도구로 하려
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

    // 도구 설명의 첫 문장은 펼치기 전에 읽히도록 쓴다(동작과 대상, 부작용) — 문장 끝은 ". " 로 가른다.
    static String firstSentence(String description) {
        if (description == null || description.isBlank()) {
            return null;
        }
        String d = description.strip();
        int end = d.indexOf(". ");
        return end < 0 ? d : d.substring(0, end + 1);
    }

    static Map<String, String> groups() {
        return Manifest.GROUPS;
    }

    static Map<String, String> groupWhens() {
        return Manifest.GROUP_WHENS;
    }

    static boolean defersByDefault(String name) {
        return Manifest.defersByDefault(name);
    }

    /**
     * 이 agent 의 내장 도구에 매기는 Deferred 와 묶음. 여기 없는 내장 도구({@code delegate} 등)는 Resident 이고, MCP 서버의 도구는
     * {@link ServerGroups} 가 정한다.
     */
    private static final class Manifest {
        static final Map<String, String> GROUPS;
        static final Map<String, String> GROUP_WHENS;

        static {
            Map<String, String> groups = new LinkedHashMap<>();
            for (String tool : List.of(BashTool.NAME, WriteFileTool.NAME, SaveResultToFileTool.NAME)) {
                groups.put(tool, "Files");
            }
            // MCP Server 를 등록할 수 있는 사람의 턴에만 선다 — Files 에 넣으면 그 묶음이 늘 일부만 선 묶음이 된다.
            groups.put(SaveToolResultTool.NAME, "Tool Screens");
            groups.put(UpdatePlanTool.NAME, "Planning");
            for (String tool : List.of(OpenInCanvasTool.NAME, LoadFromCanvasTool.NAME, LookAtCanvasTool.NAME,
                    ControlCanvasTool.NAME)) {
                groups.put(tool, "Canvas");
            }
            // 따로 선 묶음이다 — Canvas 묶음에 넣으면 이 도구가 서지 않는 턴마다 Canvas 묶음이 일부만 선 것으로 보여 도구마다 풀어 쓴다.
            for (String tool : List.of(SaveAsAppTool.NAME, ListAppReportVersionsTool.NAME,
                    LoadAppReportVersionTool.NAME)) {
                groups.put(tool, "Saved apps");
            }
            // 옮긴 보고서의 원본 지우기는 작업 공간 없이도 서고 SaveAsApp 은 작업 공간이 있어야 선다 — 한 묶음이면 늘 일부만 선 묶음이 된다.
            groups.put(DeleteMovedReportTool.NAME, "Moved reports");
            // SaveAsApp 과 서는 조건이 다르다 — 한 묶음이면 한쪽만 서는 턴마다 일부만 선 묶음이 된다.
            for (String tool : List.of(ExportAppTool.NAME, ImportAppTool.NAME)) {
                groups.put(tool, "App files");
            }
            groups.put(SearchWebTool.NAME, "Web search");
            groups.put(FetchWebTool.NAME, "Web search");
            for (String tool : List.of(ListContextsTool.NAME, GetContextTool.NAME, AddContextTool.NAME,
                    EditContextTool.NAME, DeleteContextTool.NAME)) {
                groups.put(tool, "Context editing");
            }
            // 서는 조건이 다르다(System Admin 의 턴, 작업 공간이 있는 턴) — Context editing 에 넣으면 늘 일부만 선 묶음이 된다.
            groups.put(ReadAgentAuditLogTool.NAME, "Audit Log");
            // quring 자신을 운영하는 도구 — System Admin 의 턴에만 서고, 운영을 묻는 턴에서만 필요하다.
            for (String tool : OperationTools.NAMES) {
                groups.put(tool, "Operations");
            }
            // 자기 PC 의 앱 로그 — 누구의 턴에나 선다. Operations 는 System Admin 의 턴에만 서서 따로 둔다.
            groups.put(GetDesktopAppLogTool.NAME, "Desktop app log");
            groups.put(CheckPcFolderHoldTool.NAME, "Desktop app check");
            // 서는 조건이 다르다 — 막기는 읽기가 꺼진 배포에서도 선다.
            groups.put(ReadPcFilesTool.NAME, "PC files");
            groups.put(EditPcFilesTool.NAME, "Saving to the PC, and PC folders to block or withdraw");
            groups.put(PcCameraTool.NAME, "PC camera");
            groups.put(PcShellTool.NAME, "PC commands");
            groups.put(LookAtPcTool.NAME, "PC screen, mouse and keyboard");
            groups.put(ControlPcTool.NAME, "PC screen, mouse and keyboard");
            groups.put(ReadUsageTool.NAME, "Usage");
            // 화면의 설정·운영 영역 도구 — 묶음마다 읽기·쓰기 한 쌍이 한 묶음이다.
            for (SettingBundle bundle : SettingBundle.values()) {
                if (bundle.hosted()) {
                    continue;
                }
                groups.put(bundle.readTool(), bundle.group());
                groups.put(bundle.editTool(), bundle.group());
            }
            GROUPS = Map.copyOf(groups);

            Map<String, String> whens = new LinkedHashMap<>();
            whens.put("Files", "When reading, searching or changing a file the user uploaded to this conversation or "
                    + "one you wrote, filling a form, or giving results as a file the user can download");
            whens.put("Tool Screens", "When making or changing the screen that draws one MCP tool's result for everyone "
                    + "(Tool Screen), which needs that tool's whole result as a file");
            whens.put("Planning", "When laying out the list of steps for work that will span multiple steps, or "
                    + "updating its progress");
            whens.put("Canvas", "When opening an HTML view you built as an unsaved draft in the Canvas on the user's "
                    + "screen (where reports open), when saving it as a report yourself because no one is there to save "
                    + "it (an unattended run that will send its link), when bringing a report or draft the user has open "
                    + "in the Canvas into the workspace to read or change it, or when checking how a page you wrote or "
                    + "the open report actually looks and behaves on the user's screen before showing or changing it");
            whens.put("Saved apps", "When the user asks to save or keep the draft open in the Canvas as their own app "
                    + "— new, or over one of theirs they rebuilt — so it stands in their list of apps; or to see how one "
                    + "of their apps was before, or go back to an earlier saved definition of it (Report Version)");
            whens.put("Moved reports", "When the user asks to delete the original of a report they already moved "
                    + "to an app");
            whens.put("App files", "When the user asks to export one of their own apps to a file, or to import "
                    + "an app — or a report exported as JSON from the old report screen — from a file attached to this "
                    + "conversation");
            whens.put("Web search", "When the question needs facts from outside the organization that its data cannot "
                    + "answer — public standards and specifications, market prices, industry news, public company "
                    + "information — or when reading the page at a web address the user gave or a search returned");
            whens.put("Context editing", "When viewing or changing the Memory and Skills that load into this person's "
                    + "turns — the organization's, which change through an Approval Request, and the person's own — or "
                    + "turning one on or off, taking or restoring a commit of them, deciding an Approval Request, "
                    + "changing another person's, or importing a version export");
            whens.put("Usage", "When asking how much of their usage the Claude and Codex accounts of this deployment have "
                    + "left, when they free up, how it went over time, or how many tokens each model used, or when making "
                    + "a page or an app that shows it");
            whens.put("Audit Log", "When asking who signed in or was refused, who changed accounts, roles, Groups, "
                    + "apps or Memory and Skills, how write confirmations ended, which tools a conversation "
                    + "called, and what was blocked");
            whens.put("PC files", "When the user speaks of a file on their own computer - its desktop, documents or downloads - "
                    + "that is not attached to this conversation");
            whens.put("Saving to the PC, and PC folders to block or withdraw", "When a file on the user's own computer is to be changed, made, "
                    + "brought back or opened there, or the user says which folders or files on it agents must not "
                    + "reach, or wants to see or change that list");
            whens.put("PC camera", "When the user asks to look at something with the camera connected to their own computer, "
                    + "or to turn or zoom it");
            whens.put("PC commands", "When something is to be done on the user's own computer that a command or a script can do there: "
                    + "looking at it, tidying or converting files, starting or installing programs, changing its settings, or using a program that is only there");
            whens.put("PC screen, mouse and keyboard", "When the user wants something looked at or done in a program or window on "
                    + "their own computer - seeing their screen, clicking, typing, scrolling or dragging there");
            whens.put("Desktop app check", "When asking to check whether their own PC can keep a program out of a folder");
            whens.put("Desktop app log", "When a command or connection through the person's PC expired or failed, or "
                    + "their desktop app quit, disconnected or misbehaved");
            whens.put("Operations", "When asked how this agent itself is doing — its server log, turns that failed or "
                    + "died and why, whether a model or an MCP Server is registered and reachable, the License — "
                    + "rather than the data it serves");
            for (SettingBundle bundle : SettingBundle.values()) {
                if (bundle.hosted()) {
                    continue;
                }
                whens.put(bundle.group(), bundle.when());
            }
            GROUP_WHENS = Map.copyOf(whens);
        }

        static boolean defersByDefault(String name) {
            if (isPinnedResident(name)) {
                return false;
            }
            return GROUPS.keySet().stream().anyMatch(name::equalsIgnoreCase);
        }
    }
}
