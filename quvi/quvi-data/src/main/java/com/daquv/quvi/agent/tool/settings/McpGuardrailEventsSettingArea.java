package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.guardrail.GuardrailScope;
import com.daquv.quvi.service.guardrail.GuardrailService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * MCP Gateway 화면 Guardrail 탭의 Event 와 오탐 표시 — 이 사람이 보는 Event 만(System Admin 은 전부, 그 밖에는 자기 Universe
 * 사람의 호출). 표시는 규칙마다의 오탐 수로 정책 표에 서고, 규칙을 Flag 에서 올릴지 가리는 근거가 된다.
 */
@Component
@RequiredArgsConstructor
public class McpGuardrailEventsSettingArea implements SettingArea {

    static final String NAME = "mcpGuardrailEvents";
    static final String FALSE_POSITIVE = "falsePositive";
    static final int RECENT = 50;

    private final GuardrailService guardrails;
    private final GuardrailScope scope;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public String summary() {
        return "The newest " + RECENT + " Events of the MCP Gateway's Guardrail this person sees, each a rule catching "
                + "something on one call, and whether it is marked a false positive; view events reads one rule's "
                + "Events and the older pages.";
    }

    @Override
    public String screen() {
        return "MCP Gateway screen's Guardrail tab";
    }

    @Override
    public Set<String> ops() {
        return Set.of(SettingEdit.UPDATE);
    }

    @Override
    public List<SettingField> fields() {
        return List.of(SettingField.required(FALSE_POSITIVE, "boolean").note("true marks the Event a false positive; "
                + "false takes the mark off"));
    }

    @Override
    public Object read(SettingScope settingScope) {
        return guardrails.events(scope.viewer(), null, null, 0, RECENT);
    }

    @Override
    public SettingPlan plan(SettingScope settingScope, SettingEdit edit) {
        GuardrailService.EventView event = event(edit.id());
        boolean next = mark(edit);
        List<ConfirmRequiredData.Change> changes = event.falsePositive() == next ? List.of()
                : List.of(ConfirmRequiredData.Change.of(FALSE_POSITIVE, shown(event.falsePositive()), shown(next)));
        return SettingPlan.of(Said.of("target.mcpGuardrailEvents", "id", event.id(), "rule", event.ruleId()), changes)
                .effect(Said.of("effect.mcpGuardrailEvents", "rule", event.ruleId()));
    }

    @Override
    public Object apply(SettingScope settingScope, SettingEdit edit, Map<String, String> secrets) {
        return guardrails.markFalsePositive(scope.viewer(), event(edit.id()).id(), mark(edit));
    }

    private GuardrailService.EventView event(String raw) {
        if (raw == null || raw.isBlank()) {
            throw SettingRefusal.missing("id is required: an Event id from ReadResources area " + NAME + ".");
        }
        GuardrailScope.Viewer viewer = scope.viewer();
        try {
            return guardrails.event(viewer, Long.valueOf(raw.strip()));
        } catch (NumberFormatException | BusinessException e) {
            throw SettingRefusal.notFound("Event", raw);
        }
    }

    private static CardValue shown(boolean falsePositive) {
        return CardValue.word(falsePositive ? "value.falsePositive.marked" : "value.falsePositive.unmarked");
    }

    private static boolean mark(SettingEdit edit) {
        Boolean v = NotificationAreaValues.bool(edit, FALSE_POSITIVE);
        if (v == null) {
            throw SettingRefusal.missing(FALSE_POSITIVE + " is required: true or false. Nothing was changed.");
        }
        return v;
    }
}
