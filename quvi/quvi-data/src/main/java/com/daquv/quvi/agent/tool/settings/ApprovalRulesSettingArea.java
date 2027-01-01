package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData.Change;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.dto.approval.ApprovalRulesView;
import com.daquv.quvi.dto.approval.CustomRoleView;
import com.daquv.quvi.entity.ApprovalSource;
import com.daquv.quvi.entity.ApproverKind;
import com.daquv.quvi.service.approval.ApprovalRuleService;
import com.daquv.quvi.service.approval.CustomRoleService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Universes 화면의 Approval Rule 창 — 승인이 필요한 동작마다 승인 방식·승인할 사람·Permit 의 최장 일수. 화면처럼 이 Universe 의
 * Universe Admin·System Admin 이 읽고 고친다. 값의 판정(External 이 열렸는가, Custom Role 이 있는가, 일수 범위)과 Universe
 * 범위 게이트는 {@link ApprovalRuleService} 가 하고 이 영역은 값의 모양만 본다.
 */
@Component
@RequiredArgsConstructor
public class ApprovalRulesSettingArea implements SettingArea {

    static final String SOURCE = "source";
    static final String APPROVER_KIND = "approverKind";
    static final String CUSTOM_ROLE_ID = "customRoleId";
    static final String MAX_DAYS = "maxDays";

    private static final List<String> SOURCES = Arrays.stream(ApprovalSource.values()).map(Enum::name).toList();
    private static final List<String> APPROVER_KINDS = Arrays.stream(ApproverKind.values()).map(Enum::name).toList();

    private final ApprovalRuleService service;
    private final CustomRoleService customRoles;

    @Override
    public String name() {
        return "approvalRules";
    }

    @Override
    public String summary() {
        return "Approval Rules of this Universe: for each action that needs approval (Masking Release), how it is "
                + "approved (Built-in or External), who decides (Universe Admin or the holders of a Custom Role) and the "
                + "longest Permit in days. An action with no rule cannot be requested here. update sets the rule of one "
                + "action, delete removes it.";
    }

    @Override
    public String screen() {
        return "Universes screen (Approval Rule)";
    }

    @Override
    public Set<String> ops() {
        return Set.of(SettingEdit.UPDATE, SettingEdit.DELETE);
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of(SOURCE, "string").oneOf(SOURCES).note("Required for an action with no rule yet. "
                        + "EXTERNAL only where ReadResources value.externalAvailable is true; it needs no approverKind"),
                SettingField.of(APPROVER_KIND, "string").oneOf(APPROVER_KINDS).note("Who decides under BUILT_IN; "
                        + "required for an action with no rule yet"),
                SettingField.of(CUSTOM_ROLE_ID, "integer").note("With approverKind CUSTOM_ROLE: the id of a Custom Role "
                        + "from ReadResources value.customRoles"),
                SettingField.of(MAX_DAYS, "integer").note("The longest Permit, in days; required for an action with no "
                        + "rule yet. Whatever fields you leave out keep the rule's current values"));
    }

    @Override
    public Object read(SettingScope scope) {
        return shape(service.rulesOf(scope.universeId()), customRoles.list());
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        ApprovalRulesView now = service.rulesOf(scope.universeId());
        String action = action(now, edit.id());
        ApprovalRulesView.Rule stored = ruleOf(now, action);
        Said named = CardValue.code("approvalAction", action).said();
        if (SettingEdit.DELETE.equals(edit.op())) {
            if (stored == null) {
                throw new SettingRefusal(ToolResponse.NO_OP_EDIT, action + " has no Approval Rule here — nothing to "
                        + "delete.");
            }
            return SettingPlan.of(named, List.of(Change.named(Said.of("item.approvalRule"),
                            CardValue.word("value.exists"), CardValue.word("value.deleted"))))
                    .effect(Said.of("effect.approvalRules.delete", "action", named));
        }
        Draft draft = draft(edit, stored);
        List<CustomRoleView> roles = customRoles.list();
        List<Change> changes = new ArrayList<>();
        change(changes, SOURCE, Said.of("item.approvalRules.source"),
                CardValue.code("approvalSource", stored == null ? null : stored.source()),
                CardValue.code("approvalSource", draft.source));
        change(changes, "decider", Said.of("item.approvalRules.decider"), stored == null ? CardValue.NONE
                        : decider(stored.source(), stored.approverKind(), stored.customRoleId(), roles),
                decider(draft.source, draft.approverKind, draft.customRoleId, roles));
        change(changes, MAX_DAYS, Said.of("item.approvalRules.maxDays"), stored == null ? CardValue.NONE
                : days(stored.maxDays()), days(draft.maxDays));
        return SettingPlan.of(named, changes).effect(Said.all(Said.of("effect.universeNow"),
                Said.of("effect.approvalRules.update", "action", named)));
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        Long universeId = scope.universeId();
        ApprovalRulesView now = service.rulesOf(universeId);
        String action = action(now, edit.id());
        if (SettingEdit.DELETE.equals(edit.op())) {
            return shape(service.delete(universeId, action), customRoles.list());
        }
        Draft draft = draft(edit, ruleOf(now, action));
        return shape(service.upsert(universeId, action, draft.source, draft.approverKind, draft.customRoleId,
                draft.maxDays), customRoles.list());
    }

    // 주지 않은 칸은 지금 규칙의 값 — 규칙이 없으면 승인 방식과 기간은 꼭 있어야 한다. 값이 맞는지는 service 가 잰다.
    private record Draft(String source, String approverKind, Long customRoleId, Integer maxDays) {
    }

    private static Draft draft(SettingEdit edit, ApprovalRulesView.Rule stored) {
        String source = edit.has(SOURCE) ? upper(edit.text(SOURCE)) : stored == null ? null : stored.source();
        Integer maxDays = edit.has(MAX_DAYS) ? integer(edit.value(MAX_DAYS), MAX_DAYS)
                : stored == null ? null : stored.maxDays();
        if (source == null || maxDays == null) {
            throw SettingRefusal.missing("An action with no rule yet takes source and maxDays"
                    + " (and approverKind with source BUILT_IN). Nothing was changed.");
        }
        String kind = edit.has(APPROVER_KIND) ? upper(edit.text(APPROVER_KIND))
                : stored == null ? null : stored.approverKind();
        Long roleId = edit.has(CUSTOM_ROLE_ID) ? longValue(edit.value(CUSTOM_ROLE_ID))
                : stored == null ? null : stored.customRoleId();
        return new Draft(source, kind, roleId, maxDays);
    }

    private static String action(ApprovalRulesView view, String id) {
        if (id == null || id.isBlank()) {
            throw SettingRefusal.missing("id is required: the action ReadResources returned for area approvalRules.");
        }
        String action = id.strip().toUpperCase(Locale.ROOT);
        if (!view.actions().contains(action)) {
            throw SettingRefusal.invalid("No action " + id + " needs approval; the actions are " + view.actions()
                    + ". Nothing was changed.");
        }
        return action;
    }

    private static ApprovalRulesView.Rule ruleOf(ApprovalRulesView view, String action) {
        return view.rules().stream().filter(r -> r.action().equals(action)).findFirst().orElse(null);
    }

    private static Map<String, Object> shape(ApprovalRulesView view, List<CustomRoleView> roles) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("externalAvailable", view.externalAvailable());
        List<Map<String, Object>> rows = new ArrayList<>();
        for (String action : view.actions()) {
            ApprovalRulesView.Rule rule = ruleOf(view, action);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", action);
            row.put("set", rule != null);
            if (rule != null) {
                row.put(SOURCE, rule.source());
                row.put(APPROVER_KIND, rule.approverKind());
                row.put(CUSTOM_ROLE_ID, rule.customRoleId());
                row.put("customRoleName", rule.customRoleName());
                row.put(MAX_DAYS, rule.maxDays());
            }
            rows.add(row);
        }
        out.put("rules", rows);
        out.put("customRoles", roles.stream().map(r -> Map.of("id", r.id(), "name", r.name())).toList());
        return out;
    }

    private static CardValue days(Integer n) {
        return new CardValue(String.valueOf(n), Said.of("value.days", "n", n), false);
    }

    private static CardValue decider(String source, String kind, Long roleId, List<CustomRoleView> roles) {
        if (ApprovalSource.EXTERNAL.name().equals(source)) {
            return CardValue.word("value.externalApprover");
        }
        if (ApproverKind.CUSTOM_ROLE.name().equals(kind)) {
            String name = roles.stream().filter(r -> Objects.equals(r.id(), roleId)).map(CustomRoleView::name)
                    .findFirst().orElse("#" + roleId);
            return CardValue.word("value.customRoleHolders", "name", name);
        }
        return CardValue.code(APPROVER_KIND, String.valueOf(kind));
    }

    private static void change(List<Change> changes, String target, Said name, CardValue from,
                               CardValue to) {
        if (!Objects.equals(from.raw(), to.raw())) {
            changes.add(Change.named(target, name, from, to));
        }
    }

    private static String upper(String value) {
        return value == null || value.isBlank() ? null : value.strip().toUpperCase(Locale.ROOT);
    }

    private static Integer integer(Object value, String field) {
        Long parsed = longValue(value);
        if (parsed == null || parsed > Integer.MAX_VALUE || parsed < Integer.MIN_VALUE) {
            throw SettingRefusal.invalid(field + " is a whole number. Nothing was changed.");
        }
        return parsed.intValue();
    }

    private static Long longValue(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number n && n.doubleValue() == n.longValue()) {
            return n.longValue();
        }
        if (value instanceof String s && s.strip().matches("-?\\d{1,18}")) {
            return Long.valueOf(s.strip());
        }
        throw SettingRefusal.invalid("A whole number is expected, not " + value + ". Nothing was changed.");
    }
}
