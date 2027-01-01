package com.daquv.quvi.agent.tool;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.CardSpeech;
import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.agent.tool.dto.EditSettingAreasArgs;
import com.daquv.quvi.agent.tool.dto.QueryGuardRuleArgs;
import com.daquv.quvi.agent.tool.settings.QueryGuardSettingArea;
import com.daquv.quvi.agent.tool.settings.SettingAction;
import com.daquv.quvi.agent.tool.settings.SettingField;
import com.daquv.quvi.controller.QueryGuardRuleController;
import com.daquv.quvi.dto.common.BaseResponse;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.sql.guardrule.GuardRule;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import org.springframework.http.ResponseEntity;

/**
 * 영역 queryGuard 의 Guard Rule — view rules·ruleTry 와 op addRule·updateRule·deleteRule. Rules 탭과 같은 컨트롤러를 부르고, 범위는
 * 컨트롤러가 부른 사람(카드를 누른 사람)의 신원으로 다시 잰다. 쓰기는 카드로 세우고 누름이 저장한다. 규칙은 DB Source 의 행이라 Branch 밖이다.
 */
public class QueryGuardRules implements SettingAreaPart {

    static final String RULES = "rules";
    static final String RULE_TRY = "ruleTry";
    static final String ADD = "addRule";
    static final String UPDATE = "updateRule";
    static final String DELETE = "deleteRule";

    private static final String GRAMMAR = "One line of the Guard Rule grammar: `<assertion> <target> [names] "
            + "[without <clause>] [<comparison> <N>]`. Assertions: forbid (none may be there), require (at least one), "
            + "count (how many in one statement), arg (each numeric argument of a hint or function; needs names), depth "
            + "(how deep nodes of the same condition nest); count, arg and depth take <=, <, =, >= or > and a whole "
            + "number. Targets with names (comma list, case-insensitive, * matches any run, any letters such as Korean; "
            + "a table name may carry its schema, SCOTT.ORDERS, and then matches only that schema): hint, function, table, "
            + "column. Targets without names: join, subquery, select, with, cte, union, intersect, except, where, group, "
            + "having, order, limit, distinct, window, connect, star, lateral, pivot, exists, case. `without <clause>` "
            + "(where, on, group, having, order, limit) keeps nodes whose own node and query block lack that clause. "
            + "Examples: `count hint PARALLEL <= 2`, `arg hint PARALLEL <= 2`, `forbid hint FULL`, "
            + "`forbid table ORDERS without where`, `forbid join without on`, `depth subquery <= 3`";

    private final QueryGuardRuleController rules;
    private final UniverseScopeGuard scopeGuard;
    private final DbSourceService dbSources;

    public QueryGuardRules(QueryGuardRuleController rules, UniverseScopeGuard scopeGuard, DbSourceService dbSources) {
        this.rules = rules;
        this.scopeGuard = scopeGuard;
        this.dbSources = dbSources;
    }

    @Override
    public String area() {
        return QueryGuardButtons.AREA;
    }

    private static SettingField connection() {
        return SettingField.of("dbConnectionId", "integer").note("A DB Source bound to this person's Universe — "
                + QueryGuardButtons.CONNECTION_FROM + ". Omitted: the Universe's DB Source when it holds only one; when "
                + "it holds several, the refusal lists their ids");
    }

    @Override
    public List<SettingAction> views() {
        return List.of(
                new SettingAction(RULES, "The Guard Rules of dbConnectionId: id, name, condition (one line of the rule "
                        + "grammar, as stored), guidance (what a block tells the agent to do; null means the default "
                        + "sentence), enabled, readable (false when the stored condition no longer reads in the current "
                        + "grammar; readError says why). Enabled rules are judged on every SQL sent to that DB Source "
                        + "before similarity, also while its similarity gate is off; a SQL that breaks one is blocked, "
                        + "and while an enabled rule is not readable every SQL to that DB Source is blocked until its "
                        + "condition is rewritten or it is turned off.",
                        List.of(connection())),
                new SettingAction(RULE_TRY, "Judge sql with the Guard Rules without saving or running anything on the "
                        + "customer DB: with condition (and guidance) that one unsaved rule, without it every enabled rule "
                        + "of dbConnectionId. Returns the rules judged, whether the SQL could be read, whether it would be "
                        + "blocked, and each violation with the message the agent would receive.",
                        List.of(connection(),
                                SettingField.of("sql", "string").requiredOnAdd().note("The SQL as it would be sent to "
                                        + "the customer DB"),
                                SettingField.of("condition", "string").note(GRAMMAR),
                                SettingField.of("guidance", "string").note("Guidance to try with condition"))));
    }

    @Override
    public List<SettingAction> buttons() {
        SettingField ruleId = SettingField.required("id", "string").note("id of a rule from view rules");
        SettingField name = SettingField.of("name", "string").note("Unique within the DB Source, at most 100 bytes in "
                + "UTF-8 (about 33 Korean characters) — a short label people read, e.g. parallel-cap");
        SettingField condition = SettingField.of("condition", "string").note(GRAMMAR);
        SettingField guidance = SettingField.of("guidance", "string").note("What a block tells the agent to do so it "
                + "can rewrite the SQL, at most 1000 bytes in UTF-8 (about 333 Korean characters); empty uses the default "
                + "sentence for the assertion");
        SettingField enabled = SettingField.of("enabled", "boolean").note("Default true on addRule");
        return List.of(
                new SettingAction(ADD, "Add a Guard Rule to dbConnectionId. From the next SQL on, a SQL that breaks it "
                        + "is blocked before it reaches the customer DB, with this rule's name and guidance as the "
                        + "grounds. Try it first with view ruleTry on a SQL, or read the condition alone with op test "
                        + "test parseRule. The card shows the condition as it will be stored.",
                        List.of(connection(), name.requiredOnAdd(), condition.requiredOnAdd(),
                                guidance, enabled)),
                new SettingAction(UPDATE, "Change a Guard Rule: only the values given change; enabled false turns it off "
                        + "without deleting it; guidance \"\" goes back to the default sentence.",
                        List.of(ruleId, name, condition, guidance, enabled)),
                new SettingAction(DELETE, "Delete a Guard Rule (to stop it for a while, updateRule enabled false "
                        + "instead).", List.of(ruleId)));
    }

    @Override
    public String view(ToolState state, Long universeId, String view, Map<String, Object> filters,
                       Integer offset) {
        QueryGuardRuleArgs a = QueryGuardButtons.bind(filters, QueryGuardRuleArgs.class);
        Long connId = connectionOrOnly(a.dbConnectionId());
        if (RULES.equals(view)) {
            return ReadToolResponse.read(view, offset, () -> dataOf(rules.list(connId)));
        }
        Map<String, Object> body = new HashMap<>();
        body.put("dbConnectionId", connId);
        body.put("sql", ReadToolResponse.require(view, "sql", text(a.sql())));
        body.put("condition", text(a.condition()));
        body.put("guidance", text(a.guidance()));
        return ReadToolResponse.read(view, offset, () -> dataOf(rules.tryOn(body)));
    }

    @Override
    public String press(ToolState state, String toolName, EditSettingAreasArgs args, Long universeId) {
        QueryGuardRuleArgs a = QueryGuardButtons.bind(args.values(), QueryGuardRuleArgs.class);
        boolean apply = state.confirms(args.confirm());
        return switch (args.op()) {
            case ADD -> add(state, toolName, a, apply);
            case UPDATE -> update(state, toolName, ruleId(args), a, apply);
            default -> delete(state, toolName, ruleId(args), apply);
        };
    }

    private String add(ToolState state, String toolName, QueryGuardRuleArgs a, boolean apply) {
        String name = text(a.name());
        if (name == null || text(a.condition()) == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "values.name and values.condition are required");
        }
        Long connId = connectionOrOnly(a.dbConnectionId());
        Map<String, Object> body = new HashMap<>();
        body.put("dbConnectionId", connId);
        body.put("name", name);
        body.put("condition", a.condition());
        body.put("guidance", a.guidance());
        body.put("enabled", a.enabled());
        if (apply) {
            return applied("Guard Rule `" + name + "` added to DB Source " + connId + "; it applies from the next SQL.",
                    dataOf(rules.create(body)));
        }
        String stored = canonical(name, a.condition());
        if (stored.startsWith("!")) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, stored.substring(1));
        }
        List<Map<String, Object>> existing = dataOf(rules.list(connId));
        if (existing != null && existing.stream().anyMatch(r -> name.equals(r.get("name")))) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "DB Source " + connId + " already has a Guard Rule "
                    + "named `" + name + "`; pick another name or updateRule it.");
        }
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        changes.add(ConfirmRequiredData.Change.named("condition", Said.of("item.queryGuard.condition"),
                    null, stored));
        changes.add(ConfirmRequiredData.Change.named("guidance", Said.of("item.queryGuard.guidance"),
                    null, guidanceShown(a.guidance())));
        changes.add(ConfirmRequiredData.Change.of("enabled", null, a.enabled() == null || a.enabled()));
        String source = QueryGuardSettingArea.dbSourceName(dbSources, connId);
        return card(state, toolName, ADD, null, values("dbConnectionId", connId, "name", name, "condition", stored,
                        "guidance", text(a.guidance()), "enabled", a.enabled()),
                List.of("Guard Rule `" + name + "` on DB Source " + source), changes,
                CardSpeech.of(Said.of("lead.queryGuard.addRule", "name", name, "id", source),
                        Said.of(Boolean.FALSE.equals(a.enabled()) ? "effect.queryGuard.addRule.off"
                                : "effect.queryGuard.addRule")));
    }

    private String update(ToolState state, String toolName, Long ruleId, QueryGuardRuleArgs a, boolean apply) {
        if (ruleId == null) {
            return noRule();
        }
        Map<String, Object> body = new HashMap<>();
        if (a.name() != null) body.put("name", a.name());
        if (a.condition() != null) body.put("condition", a.condition());
        if (a.guidance() != null) body.put("guidance", a.guidance());
        if (a.enabled() != null) body.put("enabled", a.enabled());
        if (body.isEmpty()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "values: give at least one of name, condition, "
                    + "guidance, enabled");
        }
        if (apply) {
            return applied("Guard Rule " + ruleId + " changed; it applies from the next SQL.",
                    dataOf(rules.update(ruleId, body)));
        }
        Map<String, Object> now = current(ruleId);
        if (now == null) {
            return noRule();
        }
        String ruleName = String.valueOf(now.get("name"));
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        Map<String, Object> carried = new LinkedHashMap<>();
        if (a.name() != null) {
            changes.add(ConfirmRequiredData.Change.of("name", ruleName, a.name().strip()));
            carried.put("name", a.name().strip());
        }
        if (a.condition() != null) {
            String stored = canonical(ruleName, a.condition());
            if (stored.startsWith("!")) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, stored.substring(1));
            }
            changes.add(ConfirmRequiredData.Change.named("condition", Said.of("item.queryGuard.condition"),
                    now.get("condition"), stored));
            carried.put("condition", stored);
        }
        if (a.guidance() != null) {
            changes.add(ConfirmRequiredData.Change.named("guidance", Said.of("item.queryGuard.guidance"),
                    guidanceShown((String) now.get("guidance")),
                    guidanceShown(a.guidance())));
            carried.put("guidance", a.guidance());
        }
        if (a.enabled() != null) {
            changes.add(ConfirmRequiredData.Change.of("enabled", now.get("enabled"), a.enabled()));
            carried.put("enabled", a.enabled());
        }
        if (changes.stream().allMatch(c -> Objects.equals(c.from(), c.to()))) {
            return ToolResponse.error(ToolResponse.NO_OP_EDIT, "Guard Rule " + ruleId + " already has these values.");
        }
        String source = sourceOf(now);
        return card(state, toolName, UPDATE, ruleId, carried,
                List.of("Guard Rule `" + ruleName + "` on DB Source " + source),
                changes.stream().map(c -> Objects.equals(c.from(), c.to()) ? c.unchanged() : c).toList(),
                CardSpeech.of(Said.of("lead.queryGuard.updateRule", "name", ruleName, "id", source),
                        Said.of("effect.queryGuard.updateRule")));
    }

    private String delete(ToolState state, String toolName, Long ruleId, boolean apply) {
        if (ruleId == null) {
            return noRule();
        }
        if (apply) {
            return applied("Guard Rule " + ruleId + " deleted.", dataOf(rules.delete(ruleId)));
        }
        Map<String, Object> now = current(ruleId);
        if (now == null) {
            return noRule();
        }
        String source = sourceOf(now);
        return card(state, toolName, DELETE, ruleId, Map.of(),
                List.of("Guard Rule `" + now.get("name") + "` on DB Source " + source),
                List.of(ConfirmRequiredData.Change.named(Said.data(now.get("name")), now.get("condition"),
                        CardValue.word("value.deleted"))),
                CardSpeech.of(Said.of("lead.queryGuard.deleteRule", "name", now.get("name"), "id", source),
                        Said.of("effect.queryGuard.deleteRule")));
    }

    // 비운 dbConnectionId 는 이 Universe 가 묶은 DB Source 가 하나일 때 그것이다. 여럿이면 그 id 만 들어 거절한다 — 후보를
    // 대지 않으면 agent 가 다른 Universe 의 DB Source 를 찾아와 고르게 하고, 그것은 컨트롤러가 거절한다.
    private Long connectionOrOnly(Long given) {
        if (given != null) {
            return given;
        }
        List<Long> bound = scopeGuard.requireCallerConnectionIds();
        if (bound.size() == 1) {
            return bound.get(0);
        }
        throw new ReadToolResponse.Rejected(ToolResponse.MISSING_ARGUMENT, bound.isEmpty()
                ? "This Universe holds no DB Source, so it has no Guard Rules."
                : "dbConnectionId is required: this Universe holds DB Sources " + bound + " (each "
                        + QueryGuardButtons.CONNECTION_FROM + "). Only these take Guard Rules here.");
    }

    // 범위는 컨트롤러가 그 규칙의 DB Source 로 잰다 — 남의 Universe 의 규칙이면 BusinessException 이 응답이 된다.
    private Map<String, Object> current(Long ruleId) {
        return dataOf(rules.get(ruleId));
    }

    private String sourceOf(Map<String, Object> rule) {
        return QueryGuardSettingArea.dbSourceName(dbSources, ((Number) rule.get("dbConnectionId")).longValue());
    }

    // 저장될 글 — 읽지 못하면 '!' 뒤에 까닭.
    private static String canonical(String name, String condition) {
        try {
            return GuardRule.of(name, condition, null).condition().text();
        } catch (IllegalArgumentException e) {
            return "!" + e.getMessage();
        }
    }

    private static CardValue guidanceShown(String guidance) {
        return guidance == null || guidance.isBlank() ? CardValue.word("value.guidance.default")
                : CardValue.of(guidance.strip());
    }

    private static Long ruleId(EditSettingAreasArgs args) {
        if (args.id() == null || args.id().isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(args.id().strip());
        } catch (NumberFormatException e) {
            throw new ReadToolResponse.Rejected(ToolResponse.INVALID_ARGUMENT, "id `" + args.id() + "` is not a Guard "
                    + "Rule id — ids from ReadResources area queryGuard, view rules");
        }
    }

    private static String noRule() {
        return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "id is required — a Guard Rule id from ReadResources "
                + "area queryGuard, view rules");
    }

    private String card(ToolState state, String toolName, String op, Long ruleId, Map<String, Object> values,
                        List<String> targets, List<ConfirmRequiredData.Change> changes, CardSpeech speech) {
        EditSettingAreasArgs args = new EditSettingAreasArgs(null, QueryGuardButtons.AREA, op,
                ruleId == null ? null : String.valueOf(ruleId), values == null || values.isEmpty() ? null : values, null);
        return ToolResponse.success(ConfirmRequiredData.forQueryGuard(targets, changes, speech, state, toolName, args));
    }

    private static Map<String, Object> values(Object... pairs) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            if (pairs[i + 1] != null) {
                out.put((String) pairs[i], pairs[i + 1]);
            }
        }
        return out;
    }

    private static String applied(String message, Object result) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("message", message);
        if (result != null) {
            data.put("result", result);
        }
        return ToolResponse.success(data);
    }

    private static String text(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static <T> T dataOf(ResponseEntity<? extends BaseResponse<T>> response) {
        return response.getBody() == null ? null : response.getBody().getData();
    }
}
