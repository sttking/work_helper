package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.tooltuning.ResponseRule;
import com.daquv.quvi.service.tooltuning.ToolTuning;
import com.daquv.quvi.service.tooltuning.ToolTuningService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.type.TypeReference;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Branch 의 Tool Tuning — tool 마다 바꿔 읽히는 설명과 응답 규칙. Agent 화면의 Tool Tuning 저장과 같은
 * {@link ToolTuningService#replace} 를 대화의 Branch 위에서 부른다. 그 저장은 통째로 바꾸므로 주지 않은 칸은 지금 값으로 채운다.
 */
@Component
@RequiredArgsConstructor
public class ToolTuningSettingArea implements SettingArea {

    private static final TypeReference<List<ResponseRule>> RULES = new TypeReference<>() {};

    private final ToolTuningService service;

    @Override
    public String name() {
        return "toolTuning";
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.CONTEXT;
    }

    @Override
    public String summary() {
        return "Tool Tuning on this Branch: a replacement description per tool, and rules that rewrite a tool's error "
                + "message or append to a response. A trial layer — it never reaches main's answers.";
    }

    @Override
    public String screen() {
        return "Agent screen's Tool Tuning";
    }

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
        return Set.of(SettingEdit.SET);
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of("descriptions", "object").note("Tool name → the description the agent reads instead "
                        + "of the product's. Only the tools to change; null drops a tool's replacement. Tools not "
                        + "passed stay. Only tools on this Branch: an MCP tool keeps its server's description."),
                SettingField.of("responses", "array").note("Replaces the whole rule list. A rule: id (letters, "
                        + "digits, _ or -, up to 40), tool (on this Branch, or an MCP tool), code (an error code, or "
                        + "SUCCESS), contains (optional part of the original message), mode (REPLACE or APPEND; "
                        + "SUCCESS takes APPEND only), text."));
    }

    @Override
    public Object read(SettingScope scope) {
        ToolTuning now = service.current(scope.versionId());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("versionId", scope.versionId());
        out.put("descriptions", now.descriptions());
        out.put("responses", now.responses());
        return out;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        if (edit.id() != null) {
            throw SettingRefusal.invalid("toolTuning is one value per Branch; set takes no id.");
        }
        ToolTuning now = service.current(scope.versionId());
        ToolTuning next = next(now, edit);
        try {
            service.rejectUnreachedTools(scope.versionId(), now, next);
        } catch (BusinessException e) {
            throw SettingRefusal.invalid(e.getMessage());
        }
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        Set<String> tools = new LinkedHashSet<>(now.descriptions().keySet());
        tools.addAll(next.descriptions().keySet());
        for (String tool : tools) {
            String a = now.descriptions().get(tool);
            String b = next.descriptions().get(tool);
            if (!Objects.equals(a, b)) {
                changes.add(ConfirmRequiredData.Change.named("description of " + tool,
                        Said.of("item.toolTuning.description", "tool", tool), a, b));
            }
        }
        Map<String, ResponseRule> before = byId(now.responses());
        Map<String, ResponseRule> after = byId(next.responses());
        Set<String> ids = new LinkedHashSet<>(before.keySet());
        ids.addAll(after.keySet());
        for (String id : ids) {
            ResponseRule a = before.get(id);
            ResponseRule b = after.get(id);
            if (!Objects.equals(a, b)) {
                changes.add(ConfirmRequiredData.Change.named("response rule " + id,
                        Said.of("item.toolTuning.response", "id", id), shown(a), shown(b)));
            }
        }
        // 규칙 순서는 동작이다 — 같은 code 에서 뒤의 REPLACE 가 앞을 덮는다. id 로만 비교하면 순서만 바꾼 set 이 바뀐 것
        // 없음으로 거절되므로, 남는 규칙의 순서가 바뀌거나 새 규칙이 끝이 아닌 자리에 들어가면 순서를 한 줄로 보인다.
        List<String> oldOrder = List.copyOf(before.keySet());
        List<String> newOrder = List.copyOf(after.keySet());
        List<String> expected = new ArrayList<>(oldOrder);
        expected.retainAll(after.keySet());
        newOrder.stream().filter(id -> !before.containsKey(id)).forEach(expected::add);
        if (!expected.equals(newOrder)) {
            changes.add(ConfirmRequiredData.Change.named("response rule order", Said.of("item.toolTuning.order"),
                    oldOrder, newOrder));
        }
        return SettingPlan.of(Said.of("target.toolTuning"), changes).effect(Said.of("effect.toolTuning.branchOnly"));
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        ToolTuning next = next(service.current(scope.versionId()), edit);
        service.replace(scope.versionId(), next);
        return read(scope);
    }

    private static ToolTuning next(ToolTuning now, SettingEdit edit) {
        if (!edit.has("descriptions") && !edit.has("responses")) {
            throw SettingRefusal.missing("set takes descriptions, responses or both.");
        }
        Map<String, String> descriptions = new LinkedHashMap<>(now.descriptions());
        if (edit.has("descriptions")) {
            if (!(edit.value("descriptions") instanceof Map<?, ?> given)) {
                throw SettingRefusal.invalid("descriptions is an object of tool name → description.");
            }
            for (Map.Entry<?, ?> e : given.entrySet()) {
                String tool = String.valueOf(e.getKey());
                // 저장은 tool 을 대소문자 없이 고른다 — 같은 tool 의 옛 키를 지우지 않으면 두 번 덮은 것으로 거절된다.
                descriptions.keySet().removeIf(k -> k.equalsIgnoreCase(tool.trim()));
                if (e.getValue() != null) {
                    descriptions.put(tool, String.valueOf(e.getValue()));
                }
            }
        }
        List<ResponseRule> responses = now.responses();
        if (edit.has("responses")) {
            try {
                responses = JsonMappers.DEFAULT.convertValue(edit.value("responses"), RULES);
            } catch (IllegalArgumentException e) {
                throw SettingRefusal.invalid("responses is an array of rules {id, tool, code, contains, mode, text}: "
                        + e.getMessage().lines().findFirst().orElse(""));
            }
        }
        try {
            return ToolTuningService.validated(new ToolTuning(descriptions, responses));
        } catch (BusinessException e) {
            throw SettingRefusal.invalid(e.getMessage());
        }
    }

    private static Map<String, ResponseRule> byId(List<ResponseRule> rules) {
        Map<String, ResponseRule> out = new LinkedHashMap<>();
        rules.forEach(r -> out.put(r.id(), r));
        return out;
    }

    private static CardValue shown(ResponseRule r) {
        if (r == null) {
            return CardValue.NONE;
        }
        return CardValue.coded(r, Said.of("value.responseRule", "tool", r.tool(),
                "when", r.forSuccess() ? Said.of("value.responseRule.success")
                        : Said.of("value.responseRule.error", "code", r.code()),
                "contains", r.contains() == null || r.contains().isEmpty() ? Said.of("value.responseRule.anyMessage")
                        : Said.of("value.responseRule.contains", "text", r.contains()),
                "mode", CardValue.code("responseRule.mode", r.mode()).said(), "text", r.text()));
    }
}
