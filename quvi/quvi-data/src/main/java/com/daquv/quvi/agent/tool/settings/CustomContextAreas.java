package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData.Change;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.agentcustomcontext.CustomContextAgentTypes;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScope;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/** custom context 영역들이 함께 쓰는 칸·행·판정 — 판정은 service 의 것을 카드 앞에서 영어로 미리 말할 뿐, 저장은 service 가 다시 잰다. */
final class CustomContextAreas {

    static final String AGENT_TYPES = "agentTypes";
    static final String NODES = "nodes";
    static final String BODY = "body";

    private CustomContextAreas() {
    }

    static SettingField agentTypesField(String note) {
        return SettingField.of(AGENT_TYPES, "array").oneOf(loadableAgentTypes())
                .note("The agents it loads for; replaces the whole set, and [] is refused (turn it off instead). "
                        + note);
    }

    static SettingField nodesField(String note) {
        List<String> pull = AgentCustomContextService.nodeOptions().stream()
                .filter(AgentCustomContextService.NodeOption::skillPull)
                .map(o -> o.nodeType().name()).distinct().toList();
        return SettingField.of(NODES, "array").oneOf(nodeNames())
                .note("The Nodes it loads at; replaces the whole set, [] is refused. Each must be a Node of one of "
                        + "its agentTypes; a skill needs one that can pull skills: " + pull + ". " + note);
    }

    static List<String> loadableAgentTypes() {
        return Arrays.stream(AgentType.values()).filter(CustomContextAgentTypes::loadable).map(Enum::name)
                .toList();
    }

    static List<String> nodeNames() {
        return AgentCustomContextService.nodeOptions().stream().map(o -> o.nodeType().name()).distinct().toList();
    }

    /** @return 주지 않았으면 null — 지금 값 그대로 */
    static Set<AgentType> agentTypes(SettingEdit edit) {
        return edit.has(AGENT_TYPES)
                ? names(edit.value(AGENT_TYPES), AGENT_TYPES, AgentType.class, loadableAgentTypes())
                : null;
    }

    /** @return 주지 않았으면 null — 지금 값 그대로 */
    static Set<NodeType> nodes(SettingEdit edit) {
        return edit.has(NODES) ? names(edit.value(NODES), NODES, NodeType.class, nodeNames()) : null;
    }

    private static <E extends Enum<E>> Set<E> names(Object value, String field, Class<E> type, List<String> allowed) {
        if (!(value instanceof Collection<?> list) || list.isEmpty()) {
            throw SettingRefusal.invalid(field + " is a non-empty array of " + allowed + ". To stop it loading, "
                    + "use disable.");
        }
        Set<E> out = EnumSet.noneOf(type);
        for (Object o : list) {
            String name = o == null ? null : String.valueOf(o).strip();
            if (name == null || !allowed.contains(name)) {
                throw SettingRefusal.invalid(field + " takes " + allowed + ", not `" + o + "`.");
            }
            out.add(Enum.valueOf(type, name));
        }
        return out;
    }

    static CustomContextScope scopeOf(AgentCustomContext item) {
        return new CustomContextScope(item.getAgentTypes(), item.getNodes());
    }

    // service 의 requireScopeFits 와 같은 규칙 — 누를 때 한국어 거절을 받기 전에 카드 앞에서 영어로 말한다.
    static void requireFits(AgentCustomContextKind kind, CustomContextScope next) {
        List<String> misplaced = next.nodes().stream().filter(n -> !next.effectiveNodes().contains(n))
                .map(Enum::name).toList();
        if (!misplaced.isEmpty()) {
            throw SettingRefusal.invalid("nodes " + misplaced + " take no custom context for agentTypes "
                    + names(next.agentTypes()) + ": each Node must belong to one of them.");
        }
        if (kind == AgentCustomContextKind.SKILL && !next.canPull()) {
            throw SettingRefusal.invalid("None of these nodes can pull a skill, so it would never load; include one "
                    + "that calls tools.");
        }
    }

    /** 이 항목을 켜면(또는 켜진 채 자리를 옮기면) 꺼지는 같은 소유자의 켜진 memory — node 마다 하나다(ACC-I7c). */
    static List<AgentCustomContext> rivals(AgentCustomContext item, CustomContextScope at,
                                           List<AgentCustomContext> peers) {
        if (item.getKind() != AgentCustomContextKind.MEMORY) {
            return List.of();
        }
        return peers.stream()
                .filter(p -> !p.getId().equals(item.getId()))
                .filter(p -> p.getKind() == AgentCustomContextKind.MEMORY && p.isActive())
                .filter(p -> scopeOf(p).overlaps(at))
                .toList();
    }

    static String titles(List<AgentCustomContext> items) {
        return items.stream().map(AgentCustomContext::getTitle).collect(Collectors.joining(", "));
    }

    static Change onOff(AgentCustomContext item, boolean on) {
        return Change.named("on", Said.of("item.enabled"), item.isActive(), on);
    }

    static String onOff(boolean on) {
        return on ? "on" : "off";
    }

    static void requireNoValues(SettingEdit edit, String... allowed) {
        List<String> extra = edit.values().keySet().stream().filter(k -> !List.of(allowed).contains(k)).toList();
        if (!extra.isEmpty()) {
            throw SettingRefusal.invalid(edit.op() + " takes only the id" + (allowed.length == 0 ? ""
                    : " and " + List.of(allowed)) + "; " + extra + " are changed with update.");
        }
    }

    static void requireNotAlready(AgentCustomContext item, boolean on) {
        if (item.isActive() == on) {
            throw new SettingRefusal(ToolResponse.NO_OP_EDIT, "It is already " + onOff(on) + " — nothing to change.");
        }
    }

    /** 자리 바꿈의 카드 칸 — 바뀌는 쪽만. */
    static List<Change> placementChanges(CustomContextScope current, Set<AgentType> types,
                                                            Set<NodeType> nodes) {
        List<Change> changes = new ArrayList<>();
        if (types != null && !types.equals(current.agentTypes())) {
            changes.add(Change.of(AGENT_TYPES, sorted(current.agentTypes()), sorted(types)));
        }
        if (nodes != null && !nodes.equals(current.nodes())) {
            changes.add(Change.of(NODES, sorted(current.nodes()), sorted(nodes)));
        }
        return changes;
    }

    static CustomContextScope next(CustomContextScope current, Set<AgentType> types, Set<NodeType> nodes) {
        return new CustomContextScope(types != null ? types : current.agentTypes(),
                nodes != null ? nodes : current.nodes());
    }

    static String names(Collection<? extends Enum<?>> values) {
        return String.join(", ", sorted(values));
    }

    private static List<String> sorted(Collection<? extends Enum<?>> values) {
        return values.stream().map(Enum::name).sorted().toList();
    }

    /** 이름으로 찾는다 — Version 의 항목은 이름이 키라, Branch 가 fork 되어 행 id 가 바뀌어도 같은 항목을 가리킨다(ACC-C3). */
    static AgentCustomContext byName(List<AgentCustomContext> items, String id, String what) {
        if (id == null || id.isBlank()) {
            throw SettingRefusal.missing("id is required: the name of the " + what + " from ListContexts.");
        }
        String key = AgentCustomContextService.titleKey(id);
        return items.stream().filter(i -> AgentCustomContextService.titleKey(i.getTitle()).equals(key)).findFirst()
                .orElseThrow(() -> SettingRefusal.invalid("No " + what + " is named `" + id.strip() + "`. Names: "
                        + listed(items, AgentCustomContext::getTitle) + "."));
    }

    private static String listed(List<AgentCustomContext> items, Function<AgentCustomContext, String> label) {
        if (items.isEmpty()) {
            return "(none)";
        }
        String shown = items.stream().limit(40).map(label).collect(Collectors.joining(", "));
        return items.size() > 40 ? shown + " and " + (items.size() - 40) + " more" : shown;
    }

    /**
     * 목록의 한 행.
     *
     * @param id   카드가 받는 id — Version 의 항목은 이름, 개인 항목은 행 id
     * @param body 본문까지 싣는가 — Version 의 꺼진 항목 본문은 agent 의 context 도구에도 보이지 않는다(ACC-C4)
     */
    static Map<String, Object> row(AgentCustomContext item, String id, boolean body) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", id);
        if (!id.equals(item.getTitle())) {
            row.put("name", item.getTitle());
        }
        row.put("kind", item.getKind().name());
        row.put("on", item.isActive());
        CustomContextScope scope = scopeOf(item);
        row.put(AGENT_TYPES, scope.agentTypes().stream().map(Enum::name).sorted().toList());
        row.put(NODES, scope.nodes().stream().map(Enum::name).sorted().toList());
        if (item.getKind() == AgentCustomContextKind.SKILL && item.getDescription() != null) {
            row.put("when", item.getDescription());
        }
        if (body) {
            row.put(BODY, item.getBody());
        }
        return row;
    }
}
