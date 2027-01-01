package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData.Change;
import com.daquv.quvi.i18n.CardWords;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.service.agent.NodeConfigEditService;
import com.daquv.quvi.service.agent.NodeConfigPatch;
import com.daquv.quvi.service.agent.NodeEditorService;
import com.daquv.quvi.service.agent.NodeEditorView;
import com.daquv.quvi.service.agent.NodeOverride;
import com.daquv.quvi.service.agent.NodeAgentGroup;
import com.daquv.quvi.service.agent.NodeRowView;
import com.daquv.quvi.service.agent.ToolChoiceView;
import com.daquv.quvi.service.agent.ToolRefView;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.type.TypeReference;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Agent 화면의 node 배선 — node 가 쓰는 tool·prompt, node 의 LLM override 와 루프 조정, 선택 node 의 켬/끔. 그 화면의 node
 * 편집기와 같은 {@link NodeEditorService} 저장을 대화의 Branch 위에서 부른다.
 *
 * <p>함정: agent 의 node 에 tool 을 다는 카드는 이 대화가 닿는 곳을 넓힌다 — 그래서 agent 가 스스로 쓰는 길은 없고 누른 사람의
 * 역할로만 쓴다(PL-I11). 효과 문장이 그 점을 카드에 적는다.
 */
@Component
@RequiredArgsConstructor
public class AgentNodesSettingArea implements SettingArea {

    public static final String NAME = "agentNodes";
    private static final String RESIDENT_TOOLS = "residentTools";
    private static final String PRESET_EFFORTS = "presetEfforts";

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {};

    private final NodeEditorService editor;
    private final NodeConfigEditService configs;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.CONTEXT;
    }

    @Override
    public Set<String> formerNames() {
        return Set.of("pipelineNodes");
    }

    @Override
    public String summary() {
        return "Agent node wiring on this Branch: which tools and prompts a node uses, its LLM override and loop "
                + "controls, and turning an optional node on or off.";
    }

    @Override
    public String screen() {
        return "Agent screen's node editor";
    }

    // 목록은 Agent 화면을 여는 누구나 읽는다 — 고치는 것은 Universe Admin·System Admin 이다(화면의 저장과 같다).
    @Override
    public Set<QuviRole> readers() {
        return QuviRole.CURATION_READERS;
    }

    @Override
    public boolean onBranch() {
        return true;
    }

    @Override
    public Set<String> ops() {
        return Set.of(SettingEdit.UPDATE, SettingEdit.ENABLE, SettingEdit.DISABLE);
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("toolNames", "array").note("Replaces the node's whole tool list, in order. Only a "
                        + "tool-calling node has one; a name outside the node's choices is refused with the choices, "
                        + "and so is a list without a tool the node requires (it stays on and cannot be removed)."),
                SettingField.of("systemPromptDescription", "string").note("The description of a prompt under the "
                        + "node's contextName; \"\" clears it."),
                SettingField.of("userPromptDescription", "string").note("As systemPromptDescription, for a node "
                        + "that assembles a user prompt."),
                SettingField.of("override", "object").note("Only the override keys to change (effort, "
                        + "presetEfforts …; loop: maxIterations, maxLoopSeconds, maxRepeatedFailures …; switches; "
                        + "residentTools). A null value clears that key to the "
                        + "node's default; keys not passed stay."));
    }

    @Override
    public Object read(SettingScope scope) {
        List<Map<String, Object>> nodes = new ArrayList<>();
        for (NodeAgentGroup g : editor.groups(scope.universeId(), scope.versionId())) {
            for (NodeRowView n : g.nodes()) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", n.nodeType().name());
                row.put("agentType", g.agentType().name());
                row.put("optional", n.optional());
                row.put("enabled", n.enabled());
                row.put("contextName", n.contextName());
                row.put("systemPromptDescription", n.systemPrompt());
                row.put("userPromptDescription", n.userPrompt());
                // 꺼진 node 는 저장된 행이 없어 tools 가 null 이다 — enabled=false 가 이미 그 사실을 말한다.
                if (n.toolCalling() && n.enabled()) {
                    row.put("toolNames", n.tools().stream().map(ToolRefView::name).toList());
                    List<String> unresolved = n.tools().stream().filter(t -> !t.tag().isEmpty())
                            .map(t -> t.name() + " (" + t.tag() + ")").toList();
                    if (!unresolved.isEmpty()) {
                        row.put("unresolvedTools", unresolved);
                    }
                }
                row.put("override", n.override());
                nodes.add(row);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("versionId", scope.versionId());
        out.put("nodes", nodes);
        return out;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        NodeType node = node(edit.id());
        NodeEditorView view = editor.editor(scope.universeId(), scope.versionId(), node);
        List<Change> changes = new ArrayList<>();
        switch (edit.op()) {
            case SettingEdit.ENABLE, SettingEdit.DISABLE -> {
                boolean on = SettingEdit.ENABLE.equals(edit.op());
                if (!node.isOptional()) {
                    throw SettingRefusal.invalid(node + " is not an optional node: it is always on. Optional nodes: "
                            + Arrays.stream(NodeType.values()).filter(NodeType::isOptional).toList());
                }
                if (view.enabled() == on) {
                    throw new SettingRefusal(ToolResponse.NO_OP_EDIT,
                            node + " is already " + (on ? "on" : "off") + " on this version.");
                }
                changes.add(Change.of("enabled", !on, on));
            }
            default -> changes.addAll(updateChanges(node, view, edit));
        }
        return SettingPlan.of(node.name(), changes).effect(effect(node, edit));
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        NodeType node = node(edit.id());
        try {
            switch (edit.op()) {
                case SettingEdit.ENABLE -> {
                    // 행의 유무가 곧 켬/끔이다 — 빈 patch 의 저장이 화면의 "켜기" 다.
                    if (!node.isOptional()) {
                        throw SettingRefusal.invalid(node + " is not an optional node.");
                    }
                    editor.apply(scope.universeId(), scope.versionId(), node, new NodeConfigPatch(null, null, null, null));
                }
                case SettingEdit.DISABLE -> {
                    if (!node.isOptional()) {
                        throw SettingRefusal.invalid(node + " is not an optional node.");
                    }
                    configs.delete(scope.universeId(), scope.versionId(), node);
                }
                default -> {
                    NodeEditorView view = editor.editor(scope.universeId(), scope.versionId(), node);
                    editor.apply(scope.universeId(), scope.versionId(), node, new NodeConfigPatch(
                            edit.has("userPromptDescription") ? text(edit, "userPromptDescription") : null,
                            edit.has("systemPromptDescription") ? text(edit, "systemPromptDescription") : null,
                            edit.has("toolNames") ? names(edit.value("toolNames")) : null,
                            edit.has("override") ? merged(view.override(), edit.value("override")) : null));
                }
            }
        } catch (IllegalArgumentException e) {
            // 편집기 저장의 카탈로그·override 거절 — 화면이 보이는 그 문장을 그대로 돌려준다.
            throw SettingRefusal.invalid(e.getMessage() + " Nothing was changed.");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        NodeEditorView after = editor.editor(scope.universeId(), scope.versionId(), node);
        out.put("id", node.name());
        out.put("enabled", after.enabled());
        out.put("systemPromptDescription", after.systemPromptDescription());
        out.put("userPromptDescription", after.userPromptDescription());
        if (after.toolCalling()) {
            out.put("toolNames", after.tools().stream().filter(ToolChoiceView::on).map(ToolChoiceView::name).toList());
        }
        out.put("override", overrideMap(after.override()));
        return out;
    }

    private List<Change> updateChanges(NodeType node, NodeEditorView view, SettingEdit edit) {
        if (edit.values().isEmpty()) {
            throw SettingRefusal.missing("update takes values: toolNames, systemPromptDescription, "
                    + "userPromptDescription or override.");
        }
        List<Change> changes = new ArrayList<>();
        if (edit.has("toolNames")) {
            if (!view.toolCalling()) {
                throw SettingRefusal.invalid(node + " calls no tools, so it has no tool list.");
            }
            List<String> next = names(edit.value("toolNames"));
            List<String> now = view.tools().stream().filter(ToolChoiceView::on).map(ToolChoiceView::name).toList();
            Set<String> choices = new LinkedHashSet<>();
            view.tools().forEach(t -> choices.add(t.name()));
            List<String> unknown = next.stream().filter(n -> !choices.contains(n)).toList();
            if (!unknown.isEmpty()) {
                throw SettingRefusal.invalid("Not a tool " + node + " can use: " + unknown + ". Choices: " + choices);
            }
            List<String> added = next.stream().filter(n -> !now.contains(n)).toList();
            List<String> removed = now.stream().filter(n -> !next.contains(n)).toList();
            // 저장도 거절하지만 누를 수 없는 카드를 세우지 않는다.
            List<String> requiredRemoved = view.tools().stream()
                    .filter(t -> t.required() && removed.contains(t.name())).map(ToolChoiceView::name).toList();
            if (!requiredRemoved.isEmpty()) {
                throw SettingRefusal.invalid(NodeEditorService.requiredRefusal(node, requiredRemoved)
                        + " Nothing was changed.");
            }
            if (!added.isEmpty()) {
                changes.add(Change.named("toolNames added", Said.of("item.toolNames.added"), null, added));
            }
            if (!removed.isEmpty()) {
                changes.add(Change.named("toolNames removed", Said.of("item.toolNames.removed"), removed, null));
            }
            int kept = now.size() - removed.size();
            if ((!added.isEmpty() || !removed.isEmpty()) && kept > 0) {
                CardValue count = CardValue.word("value.toolCount", "n", kept);
                changes.add(Change.named("toolNames kept", Said.of("item.toolNames.kept"), count, count).unchanged());
            }
            if (added.isEmpty() && removed.isEmpty() && !next.equals(now)) {
                changes.add(Change.named("toolNames order", Said.of("item.toolNames.order"), now, next));
            }
        }
        prompt(view, edit, "systemPromptDescription", view.systemPromptDescription(), changes);
        if (edit.has("userPromptDescription") && !view.userPromptSlot()) {
            throw SettingRefusal.invalid(node + " assembles no user prompt, so it has no userPromptDescription.");
        }
        prompt(view, edit, "userPromptDescription", view.userPromptDescription(), changes);
        if (edit.has("override")) {
            Map<String, Object> now = overrideMap(view.override());
            Map<String, Object> next = overrideMap(merged(view.override(), edit.value("override")));
            Set<String> keys = new LinkedHashSet<>(now.keySet());
            keys.addAll(next.keySet());
            for (String k : keys) {
                if (Objects.equals(now.get(k), next.get(k))) {
                    continue;
                }
                if (PRESET_EFFORTS.equals(k)) {
                    presetEfforts(now.get(k), next.get(k), changes);
                } else {
                    changes.add(Change.named("override." + k, overrideName(k), overrideValue(k, now.get(k)),
                            overrideValue(k, next.get(k))));
                }
            }
        }
        return changes;
    }

    // 선택지에는 행에 저장된 값이 태그를 달고 함께 있다 — 어느 칸의 것이든 통과시켜야 편집기 저장과 같은 기준이 된다.
    private static void prompt(NodeEditorView view, SettingEdit edit, String field, String now,
                               List<Change> changes) {
        if (!edit.has(field)) {
            return;
        }
        String next = text(edit, field);
        if (!next.isBlank() && view.promptChoices().stream().noneMatch(c -> c.description().equals(next))) {
            throw SettingRefusal.invalid("No prompt `" + next + "` under " + view.contextName() + " on this version. "
                    + "Choices: " + view.promptChoices().stream()
                    .map(c -> c.tag().isEmpty() ? c.description() : c.description() + " " + c.tag()).toList());
        }
        String to = next.isBlank() ? null : next;
        if (!Objects.equals(now, to)) {
            changes.add(Change.of(field, now, to));
        }
    }

    // Effort Preset 마다 한 줄 — 값이 null 인 키도 저장되는 바뀜이라 키의 유무까지 견준다.
    private static void presetEfforts(Object from, Object to, List<Change> changes) {
        Map<?, ?> was = from instanceof Map<?, ?> m ? m : Map.of();
        Map<?, ?> will = to instanceof Map<?, ?> m ? m : Map.of();
        Set<Object> presets = new LinkedHashSet<>(was.keySet());
        presets.addAll(will.keySet());
        for (Object p : presets) {
            if (was.containsKey(p) != will.containsKey(p) || !Objects.equals(was.get(p), will.get(p))) {
                changes.add(Change.named("override." + PRESET_EFFORTS + "." + p,
                        Said.of("item.override.presetEffort", "preset", CardValue.code("effort", p).said()),
                        presetEffort(was.get(p)), presetEffort(will.get(p))));
            }
        }
    }

    private static CardValue presetEffort(Object effort) {
        return effort == null ? CardValue.word("value.followsEffort") : CardValue.code("effort", effort);
    }

    // 문구 없이 늘어난 override 칸도 카드에서 빠지지 않는다 — 칸 이름 그대로 선다.
    private static Said overrideName(String key) {
        String words = "item.override." + key;
        return CardWords.has(words) ? Said.of(words) : Said.data(key);
    }

    private static CardValue overrideValue(String key, Object value) {
        if (value == null) {
            return CardValue.word("value.nodeDefault");
        }
        return switch (key) {
            case "decisionMode", "effort", "verbosity" -> CardValue.code(key, value);
            case RESIDENT_TOOLS -> value instanceof Collection<?> tools && tools.isEmpty()
                    ? CardValue.word("value.allDeferred") : CardValue.of(value);
            case "decisionHeadId" -> CardValue.word("value.decisionHead", "id", value);
            default -> CardValue.of(value);
        };
    }

    private static Said effect(NodeType node, SettingEdit edit) {
        return Said.all(Said.of("effect.agentNodes.branch"), node == NodeType.QUVI_BOT && edit.has("toolNames")
                ? Said.of("effect.agentNodes.ownTools") : null);
    }

    private static NodeType node(String id) {
        if (id == null || id.isBlank()) {
            throw SettingRefusal.missing("id is the node: one of " + Arrays.toString(NodeType.values()));
        }
        try {
            return NodeType.valueOf(id.trim());
        } catch (IllegalArgumentException e) {
            throw SettingRefusal.invalid("No node `" + id + "`. Nodes: " + Arrays.toString(NodeType.values()));
        }
    }

    // 저장은 override 를 통째로 쓴다 — 주지 않은 키를 지금 값으로 채워야 화면에서 맞춘 다른 조정이 지워지지 않는다.
    private static NodeOverride merged(NodeOverride now, Object patch) {
        if (!(patch instanceof Map<?, ?> given)) {
            throw SettingRefusal.invalid("override is an object of the override keys to change.");
        }
        Map<String, Object> next = new LinkedHashMap<>(overrideMap(now));
        for (Map.Entry<?, ?> e : given.entrySet()) {
            String key = String.valueOf(e.getKey());
            if (e.getValue() == null) {
                next.remove(key);
            } else {
                next.put(key, e.getValue());
            }
        }
        try {
            return JsonMappers.DEFAULT.convertValue(next, NodeOverride.class);
        } catch (IllegalArgumentException e) {
            throw SettingRefusal.invalid("override has a key or value the node editor does not take: "
                    + e.getMessage().lines().findFirst().orElse(""));
        }
    }

    private static Map<String, Object> overrideMap(NodeOverride override) {
        if (override == null) {
            return Map.of();
        }
        Map<String, Object> all = JsonMappers.DEFAULT.convertValue(override, MAP);
        Map<String, Object> out = new LinkedHashMap<>();
        all.forEach((k, v) -> {
            // 빈 residentTools 는 "전부 Deferred" 라는 값이다 — 없는 것으로 치면 카드에 서지 않고, 다른 칸을 고칠 때 지워진다.
            boolean empty = v instanceof Collection<?> c && c.isEmpty() && !RESIDENT_TOOLS.equals(k)
                    || v instanceof Map<?, ?> m && m.isEmpty();
            if (v != null && !empty) {
                out.put(k, v);
            }
        });
        return out;
    }

    private static List<String> names(Object value) {
        if (!(value instanceof Collection<?> list)) {
            throw SettingRefusal.invalid("toolNames is an array of tool names.");
        }
        List<String> out = new ArrayList<>();
        for (Object o : list) {
            if (!(o instanceof String s) || s.isBlank()) {
                throw SettingRefusal.invalid("toolNames holds tool names, not " + o + ".");
            }
            if (!out.contains(s.trim())) {
                out.add(s.trim());
            }
        }
        return out;
    }

    private static String text(SettingEdit edit, String field) {
        if (!(edit.value(field) instanceof String s)) {
            throw SettingRefusal.invalid(field + " is a string (\"\" clears it).");
        }
        return s;
    }
}
