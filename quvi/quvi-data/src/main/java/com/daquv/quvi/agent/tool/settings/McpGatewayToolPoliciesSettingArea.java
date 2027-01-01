package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.toolpolicy.McpGatewayService;
import com.daquv.quvi.service.toolpolicy.McpGatewayService.ToolPolicies;
import com.daquv.quvi.service.toolpolicy.McpGatewayService.ToolRow;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService.Policy;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * MCP Gateway 화면의 Tool Policy — 기본 허용, tool 마다의 정책(조건·표면에서 숨김)과 그 삭제. 배포 전체에 한 벌이고 화면과 같은
 * {@link McpGatewayService} 를 부른다.
 */
@Component
@RequiredArgsConstructor
public class McpGatewayToolPoliciesSettingArea implements SettingArea {

    static final String DEFAULT_ALLOW = "defaultAllow";
    static final String ROLES = "roles";
    static final String UNIVERSE_IDS = "universeIds";
    static final String USERS = "users";
    static final String DENY_MESSAGE = "denyMessage";
    static final String HIDDEN = "hidden";
    // 역할 값의 말은 value.role.<역할> 에 있다.
    private static final String ROLE = "role";

    private static final List<String> ROLE_NAMES = Arrays.stream(QuviRole.values()).map(Enum::name).toList();

    private final McpGatewayService gatewayService;

    @Override
    public String name() {
        return "mcpGatewayToolPolicies";
    }

    @Override
    public String summary() {
        return "Tool Policies of the MCP Gateway, for the whole deployment: whether a tool with no policy may be "
                + "called (set defaultAllow), and per tool who may call it — roles, Universes, named users — or that "
                + "an MCP surface does not offer it (update with the tool's name as id; delete removes its policy). "
                + "A <surface>:<tool> row with no policy follows the policy of <tool> (inheritedFrom, inherited), "
                + "and the default only when that has none. A quvi:<tool> row with unwired true is carried by no "
                + "Universe's main agent node, so no one is offered it even while shown — it is turned on for "
                + "the agent on the Agent screen; it can still be hidden.";
    }

    @Override
    public String screen() {
        return "MCP Gateway screen (Tool Policies)";
    }

    @Override
    public Set<String> ops() {
        return Set.of(SettingEdit.SET, SettingEdit.UPDATE, SettingEdit.DELETE);
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of(DEFAULT_ALLOW, "boolean").note("set only: whether a tool with no policy may be called "
                        + "by anyone (true) or by no one (false)"),
                SettingField.of(ROLES, "array").oneOf(ROLE_NAMES).note("update: a caller holding one of these passes; "
                        + "[] = any role, or none"),
                SettingField.of(UNIVERSE_IDS, "array").note("update: a caller standing in one of these Universes "
                        + "passes; [] = every Universe"),
                SettingField.of(USERS, "array").note("update: user ids that pass whatever their roles and Universe"),
                SettingField.of(DENY_MESSAGE, "string").note("update: what a refused caller's agent is told; empty = "
                        + "the product's words"),
                SettingField.of(HIDDEN, "boolean").note("update, only on a row with exposable true: true = that MCP "
                        + "surface does not offer the tool to anyone; the conditions stay and return when shown"));
    }

    @Override
    public Object read(SettingScope scope) {
        ToolPolicies policies = gatewayService.toolPolicies();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(DEFAULT_ALLOW, policies.defaultAllow());
        out.put("tools", policies.tools().stream().map(McpGatewayToolPoliciesSettingArea::row).toList());
        return out;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        ToolPolicies now = gatewayService.toolPolicies();
        if (SettingEdit.SET.equals(edit.op())) {
            boolean next = defaultAllow(edit);
            List<ConfirmRequiredData.Change> changes = next == now.defaultAllow() ? List.of()
                    : List.of(ConfirmRequiredData.Change.of(DEFAULT_ALLOW, allowed(now.defaultAllow()), allowed(next)));
            SettingPlan plan = SettingPlan.of(Said.of("target.mcpGatewayToolPolicies.default"), changes);
            return next
                    ? plan.effect(Said.all(Said.of("effect.mcpGatewayToolPolicies.allow"), effect()))
                    : plan.effect(effect()).warning(Said.of("warn.mcpGatewayToolPolicies.deny"));
        }
        ToolRow row = find(now, edit);
        if (SettingEdit.DELETE.equals(edit.op())) {
            if (row.policy() == null) {
                throw new SettingRefusal(ToolResponse.NO_OP_EDIT, row.name() + " has no Tool Policy — it already "
                        + "follows " + followed(row, now.defaultAllow()) + ".");
            }
            return SettingPlan.of(row.name(), List.of(ConfirmRequiredData.Change.of("policy", who(row.policy()),
                    follows(row, now.defaultAllow())))).effect(effect());
        }
        Next next = next(row, edit);
        Policy before = row.policy();
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        Policy after = next.policy;
        change(changes, ROLES, before, after, p -> NotificationAreaValues.codes(ROLE, p.roles()), "value.roles.any");
        change(changes, UNIVERSE_IDS, before, after, Policy::universeIds, "value.universeIds.all");
        change(changes, USERS, before, after, Policy::users, null);
        change(changes, DENY_MESSAGE, before, after, Policy::denyMessage, "value.denyMessage.product");
        boolean hiddenBefore = before != null && before.hidden();
        boolean hiddenAfter = next.policy != null && next.policy.hidden();
        if (hiddenBefore != hiddenAfter) {
            changes.add(ConfirmRequiredData.Change.of(HIDDEN, offered(hiddenBefore), offered(hiddenAfter)));
        }
        if (before == null && next.policy != null && changes.isEmpty()) {
            changes.add(ConfirmRequiredData.Change.of("policy", follows(row, now.defaultAllow()), who(next.policy)));
        }
        return SettingPlan.of(row.name(), changes).effect(next.policy != null ? effect()
                : Said.all(Said.of("effect.mcpGatewayToolPolicies.shownAgain", "fallback",
                fallback(row, now.defaultAllow())), effect()));
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        ToolPolicies now = gatewayService.toolPolicies();
        ToolPolicies saved;
        if (SettingEdit.SET.equals(edit.op())) {
            saved = gatewayService.setDefaultAllow(defaultAllow(edit));
            return Map.of(DEFAULT_ALLOW, saved.defaultAllow());
        }
        ToolRow row = find(now, edit);
        if (SettingEdit.DELETE.equals(edit.op())) {
            saved = gatewayService.remove(row.name());
        } else {
            Next next = next(row, edit);
            saved = next.policy == null ? gatewayService.remove(row.name()) : gatewayService.put(row.name(), next.policy);
        }
        return saved.tools().stream().filter(t -> t.name().equalsIgnoreCase(row.name())).findFirst()
                .map(McpGatewayToolPoliciesSettingArea::row).orElse(null);
    }

    /** @param policy null 이면 정책을 걷는다 — 숨기느라 생긴 정책을 조건 없이 다시 낼 때다 */
    private record Next(Policy policy) {
    }

    // 화면과 같은 규칙: 조건 고치기는 숨김과 그 표식을 그대로 두고, 다시 낼 때 숨기느라 생긴 정책이 조건 없이 남으면 걷는다.
    private static Next next(ToolRow row, SettingEdit edit) {
        if (edit.has(DEFAULT_ALLOW)) {
            throw SettingRefusal.invalid("defaultAllow is changed with op set and no id. Nothing was changed.");
        }
        Policy current = row.policy();
        List<String> roles = edit.has(ROLES) ? roles(edit) : current == null ? List.of() : orEmpty(current.roles());
        List<Long> universeIds = edit.has(UNIVERSE_IDS) ? universeIds(edit)
                : current == null ? List.of() : orEmpty(current.universeIds());
        List<String> users = edit.has(USERS) ? strings(edit, USERS) : current == null ? List.of() : orEmpty(current.users());
        String deny = edit.has(DENY_MESSAGE) ? blankToNull(text(edit, DENY_MESSAGE))
                : current == null ? null : blankToNull(current.denyMessage());
        boolean hiddenNow = current != null && current.hidden();
        boolean hidden = edit.has(HIDDEN) ? bool(edit, HIDDEN) : hiddenNow;
        if (hidden != hiddenNow && !row.exposable()) {
            throw SettingRefusal.invalid(row.name() + " is not a tool this server offers on an MCP surface (exposable is "
                    + "false), so it cannot be hidden; only rows named <surface>:<tool> can. Nothing was changed.");
        }
        boolean keepOnShow = current != null && current.keepOnShow();
        if (hidden && !hiddenNow) {
            keepOnShow = current != null;
        }
        boolean conditions = !roles.isEmpty() || !universeIds.isEmpty() || !users.isEmpty() || deny != null;
        if (!hidden && hiddenNow && !conditions && !keepOnShow) {
            return new Next(null);
        }
        return new Next(new Policy(roles, universeIds, users, deny, hidden, hidden && keepOnShow));
    }

    private static ToolRow find(ToolPolicies policies, SettingEdit edit) {
        String id = edit.id();
        if (id == null || id.isBlank()) {
            throw SettingRefusal.missing(edit.op() + " takes the tool's name as id: a name from ReadResources value.tools. "
                    + "Nothing was changed.");
        }
        return policies.tools().stream().filter(t -> t.name().equals(id)).findFirst()
                .or(() -> policies.tools().stream().filter(t -> t.name().equalsIgnoreCase(id)).findFirst())
                .orElseThrow(() -> SettingRefusal.notFound("tool", id));
    }

    private static boolean defaultAllow(SettingEdit edit) {
        if (edit.id() != null || !edit.has(DEFAULT_ALLOW)) {
            throw SettingRefusal.invalid("set takes only defaultAllow and no id; a tool's policy is changed with op "
                    + "update. Nothing was changed.");
        }
        return bool(edit, DEFAULT_ALLOW);
    }

    private static List<String> roles(SettingEdit edit) {
        List<String> out = new ArrayList<>();
        for (String name : strings(edit, ROLES)) {
            String role = QuviRole.parse(name).map(Enum::name).orElseThrow(() -> SettingRefusal.invalid(
                    "roles takes " + ROLE_NAMES + ", not " + name + ". Nothing was changed."));
            if (!out.contains(role)) {
                out.add(role);
            }
        }
        return out;
    }

    private static List<Long> universeIds(SettingEdit edit) {
        if (!(edit.value(UNIVERSE_IDS) instanceof List<?> list)) {
            throw SettingRefusal.invalid("universeIds is an array of Universe ids. Nothing was changed.");
        }
        List<Long> out = new ArrayList<>();
        for (Object o : list) {
            if (!(o instanceof Number n) || n.doubleValue() != Math.rint(n.doubleValue())) {
                throw SettingRefusal.invalid("universeIds holds Universe ids (integers), not " + o
                        + ". Nothing was changed.");
            }
            if (!out.contains(n.longValue())) {
                out.add(n.longValue());
            }
        }
        return out;
    }

    private static List<String> strings(SettingEdit edit, String field) {
        if (!(edit.value(field) instanceof List<?> list) || list.stream().anyMatch(o -> !(o instanceof String))) {
            throw SettingRefusal.invalid(field + " is an array of strings. Nothing was changed.");
        }
        List<String> out = new ArrayList<>();
        for (Object o : list) {
            String s = ((String) o).strip();
            if (!s.isEmpty() && !out.contains(s)) {
                out.add(s);
            }
        }
        return out;
    }

    private static String text(SettingEdit edit, String field) {
        Object v = edit.value(field);
        if (v != null && !(v instanceof String)) {
            throw SettingRefusal.invalid(field + " is a string. Nothing was changed.");
        }
        return (String) v;
    }

    private static boolean bool(SettingEdit edit, String field) {
        if (!(edit.value(field) instanceof Boolean b)) {
            throw SettingRefusal.invalid(field + " is true or false. Nothing was changed.");
        }
        return b;
    }

    // 정책이 없는 것과 정책이 그 칸을 비운 것은 같은 값으로 견주되, 바뀌는 줄에서는 비운 칸의 뜻(empty)을 말한다.
    private static void change(List<ConfirmRequiredData.Change> out, String field, Policy before, Policy after,
                               Function<Policy, Object> cell, String empty) {
        Object from = before == null ? null : cell.apply(before);
        Object to = after == null ? null : cell.apply(after);
        if (!NotificationAreaValues.same(from, to)) {
            out.add(ConfirmRequiredData.Change.of(field,
                    before == null || empty == null ? from : NotificationAreaValues.orWord(from, empty),
                    after == null || empty == null ? to : NotificationAreaValues.orWord(to, empty)));
        }
    }

    private static Said effect() {
        return Said.of("effect.mcpGatewayToolPolicies");
    }

    private static CardValue offered(boolean hidden) {
        return CardValue.word(hidden ? "value.hidden.hidden" : "value.hidden.offered");
    }

    // 역할과 Universe 는 둘 다 맞아야 하고, 이름을 올린 사람은 그와 무관하게 지난다 — 둘 다 비면 누구나다(ToolPolicyService).
    private static Said who(Policy p) {
        if (p.hidden()) {
            return Said.of("value.toolPolicy.hidden");
        }
        List<Said> parts = new ArrayList<>();
        if (!orEmpty(p.roles()).isEmpty()) {
            parts.add(Said.of("value.toolPolicy.roles", "names",
                    CardValue.of(NotificationAreaValues.codes(ROLE, p.roles())).said()));
        }
        if (!orEmpty(p.universeIds()).isEmpty()) {
            parts.add(Said.of("value.toolPolicy.universes", "ids", CardValue.of(p.universeIds()).said()));
        }
        if (parts.isEmpty()) {
            parts.add(Said.of("value.toolPolicy.anyone"));
        }
        if (!orEmpty(p.users()).isEmpty()) {
            parts.add(Said.of("value.toolPolicy.users", "ids", CardValue.of(p.users()).said()));
        }
        return Said.list(parts);
    }

    // 정책 없는 표면 줄의 호출은 tool 이름의 정책으로 잰다(ToolPolicyService#forSurface) — 기본값은 그것도 없을 때뿐이다.
    private static Said fallback(ToolRow row, boolean defaultAllow) {
        return row.inherited() != null
                ? Said.of("value.toolPolicy.inherited", "tool", row.inheritedFrom(), "who", who(row.inherited()))
                : Said.of("value.toolPolicy.default", "who", allowed(defaultAllow));
    }

    // 거절이 agent 에게 하는 말 — 저장된 역할 코드 그대로다.
    private static String followed(ToolRow row, boolean defaultAllow) {
        return row.inherited() != null
                ? "the Tool Policy of " + row.inheritedFrom() + " (" + codes(row.inherited()) + ")"
                : "the default (" + allowed(defaultAllow).english() + ")";
    }

    private static String codes(Policy p) {
        if (p.hidden()) {
            return "not offered on its MCP surface";
        }
        List<String> parts = new ArrayList<>();
        if (!orEmpty(p.roles()).isEmpty()) {
            parts.add("roles " + String.join(", ", p.roles()));
        }
        if (!orEmpty(p.universeIds()).isEmpty()) {
            parts.add("Universes " + CardValue.of(p.universeIds()).raw());
        }
        if (!orEmpty(p.users()).isEmpty()) {
            parts.add("users " + String.join(", ", p.users()));
        }
        return parts.isEmpty() ? "anyone" : String.join("; ", parts);
    }

    private static CardValue follows(ToolRow row, boolean defaultAllow) {
        return CardValue.word("value.toolPolicy.follows", "fallback", fallback(row, defaultAllow));
    }

    private static Said allowed(boolean allow) {
        return Said.of(allow ? "value.toolPolicy.anyone" : "value.toolPolicy.noOne");
    }

    private static Map<String, Object> row(ToolRow t) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", t.name());
        row.put("source", t.source());
        row.put("known", t.known());
        row.put("operation", t.operation());
        row.put("exposable", t.exposable());
        row.put("unwired", t.unwired());
        row.put("policy", t.policy());
        if (t.inherited() != null) {
            // policy 가 없으면 이 정책이 그 줄을 잰다 — 없는 줄을 기본값으로 읽지 않게 싣는다.
            row.put("inheritedFrom", t.inheritedFrom());
            row.put("inherited", t.inherited());
        }
        return row;
    }

    private static <T> List<T> orEmpty(List<T> list) {
        return list == null ? List.of() : list;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
