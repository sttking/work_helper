package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.guardrail.GuardrailPolicyService;
import com.daquv.quvi.service.guardrail.GuardrailRule;
import com.daquv.quvi.service.guardrail.GuardrailScope;
import com.daquv.quvi.service.guardrail.GuardrailService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * MCP Gateway 화면 Guardrail 탭의 정책 — 배포 층과 이 사람이 선 Universe 층마다의 모드와 규칙. 배포 층은 System Admin 만 쓰고,
 * Universe 층은 그 Universe 의 Universe Admin 이상이 쓴다(GuardrailScope 가 화면과 같이 잰다).
 *
 * <p>규칙 행의 id 는 {@code <layer>:<ruleId>} 다 — 같은 규칙 id 가 두 층에 따로 있을 수 있다.
 */
@Component
@RequiredArgsConstructor
public class McpGuardrailSettingArea implements SettingArea {

    static final String NAME = "mcpGuardrail";
    static final String LAYER = "layer";
    static final String MODE = "mode";
    static final String RULE_ID = "ruleId";
    static final String STARTER = "starterRules";
    static final String SENTENCE = "sentence";
    // 이름이 Audit Log 요약에서 가려진다(AuditLogService) — 시험 문장은 실데이터일 수 있고 어디에도 남지 않는다.
    static final String TEST_SENTENCE = "testSentence";
    private static final Set<String> SENTENCE_VALUES = Set.of("direction", "tool", "field", TEST_SENTENCE);
    private static final List<String> LAYERS = List.of(GuardrailScope.DEPLOYMENT, GuardrailScope.UNIVERSE);
    private static final List<String> RULE_FIELDS = List.of("direction", "detector", "action", "enabled", "tools",
            "fields", "limit", "windowSeconds", "patterns", "label", "kinds");

    private final GuardrailPolicyService policy;
    private final GuardrailService guardrails;
    private final GuardrailScope scope;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public String summary() {
        return "The MCP Gateway's Guardrail: the mode and rules of the deployment layer and of this Universe's layer, "
                + "with each rule's recent Events. Rule rows are <layer>:<ruleId>; the deployment layer takes a System "
                + "Admin. test sentence tries a sentence on the rules without saving.";
    }

    @Override
    public String screen() {
        return "MCP Gateway screen's Guardrail tab";
    }

    @Override
    public Set<String> ops() {
        return Set.of(SettingEdit.SET, SettingEdit.ADD, SettingEdit.UPDATE, SettingEdit.DELETE);
    }

    @Override
    public Map<String, String> tests() {
        return Map.of(SENTENCE, "Tries one sentence on the rules this person's calls meet — the deployment layer and this "
                + "Universe's layer, each in its own mode — as the Guardrail tab's Test does. Saves nothing and leaves no "
                + "Event. values: direction (INBOUND or OUTBOUND, required), testSentence (required, at most "
                + GuardrailService.MAX_TEST_TEXT + " characters), tool and field (optional: skip the rules that do not "
                + "watch that tool or that argument or result key); no id. Returns verdict (the strongest catch, Monitor "
                + "layers included), effective (what happens in the Enforce layers only), passed (what would go through, "
                + "null when refused) and rules: each rule's layer (universeId, null for the deployment layer), enforced, "
                + "skipped with note (tool, field, rate, judge: why it was not tried; budget: the pattern did not "
                + "finish; no-cut), hits (kind and span in the sentence) and for SIZE the measured length. RATE and "
                + "PREFILL_JUDGE rules are skipped.");
    }

    @Override
    public Object test(SettingScope settingScope, String test, String id, Map<String, Object> values) {
        if (!SENTENCE.equals(test)) {
            return SettingArea.super.test(settingScope, test, id, values);
        }
        if (id != null) {
            throw SettingRefusal.invalid(SENTENCE + " takes values, not id.");
        }
        List<String> extra = values.keySet().stream().filter(k -> !SENTENCE_VALUES.contains(k)).sorted().toList();
        if (!extra.isEmpty()) {
            throw SettingRefusal.invalid(extra + " do not apply to test " + SENTENCE + ". It takes "
                    + SENTENCE_VALUES.stream().sorted().toList() + ".");
        }
        Object direction = values.get("direction");
        if (direction == null) {
            throw SettingRefusal.missing("direction is required: one of " + names(GuardrailRule.Direction.values()) + ".");
        }
        Object sentence = values.get(TEST_SENTENCE);
        if (!(sentence instanceof String text) || text.isBlank()) {
            throw SettingRefusal.missing(TEST_SENTENCE + " is required: the sentence to try, as a non-empty string.");
        }
        if (text.length() > GuardrailService.MAX_TEST_TEXT) {
            throw SettingRefusal.invalid(TEST_SENTENCE + " is " + text.length() + " characters; at most "
                    + GuardrailService.MAX_TEST_TEXT + ".");
        }
        GuardrailRule.Direction parsed;
        try {
            parsed = GuardrailRule.Direction.valueOf(String.valueOf(direction).strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw SettingRefusal.invalid("direction is one of " + names(GuardrailRule.Direction.values()) + ", not `"
                    + direction + "`.");
        }
        return guardrails.test(scope.viewer(), new GuardrailService.TestRequest(parsed,
                NotificationAreaValues.blankToNull(values.get("tool") == null ? null : String.valueOf(values.get("tool"))),
                NotificationAreaValues.blankToNull(values.get("field") == null ? null : String.valueOf(values.get("field"))),
                text));
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                SettingField.of(LAYER, "string").oneOf(LAYERS).note("set and add: the layer written; deployment applies "
                        + "to every call, universe adds to the calls of this Universe's people. update and delete take "
                        + "it from the id"),
                SettingField.of(MODE, "string").oneOf(names(GuardrailPolicyService.Mode.values()))
                        .note("set only: MONITOR only leaves Events, ENFORCE applies Block and Mask"),
                SettingField.of(STARTER, "boolean").note("add only, with layer and nothing else: adds the starter "
                        + "rules the layer lacks, all Flag, leaving the rules it has as they are"),
                SettingField.of(RULE_ID, "string").note("add only: the new rule's id, lowercase letters, digits and "
                        + "hyphens, at most 40"),
                SettingField.of("direction", "string").oneOf(names(GuardrailRule.Direction.values()))
                        .note("required on add"),
                SettingField.of("detector", "string").oneOf(names(GuardrailRule.Detector.values()))
                        .note("required on add. Prompt injection is judged only by PREFILL_JUDGE; there is no text "
                                + "detector for it. An INBOUND PII rule that does not MASK runs only on calls whose agent's model "
                                + "PREFILL_JUDGE does not refuse PII for (any call here: no PREFILL_JUDGE rule acts on this server); MASK and OUTBOUND PII rules always run"),
                SettingField.of("action", "string").oneOf(names(GuardrailRule.Action.values()))
                        .note("required on add; OUTBOUND SIZE, RATE, SQL_STATEMENT and PREFILL_JUDGE cannot MASK; RATE, "
                                + "SQL_STATEMENT and PREFILL_JUDGE are INBOUND only. PREFILL_JUDGE is judged by a model server on "
                                + "the prompt of a self-served model's call; this server calls no model, so a PREFILL_JUDGE rule is kept "
                                + "as stored and does not act here"),
                SettingField.of("enabled", "boolean").note("true when left out on add"),
                SettingField.of("tools", "array").note("tool names (prefix* and surface:tool too); empty is every "
                        + "tool. SQL_STATEMENT requires it, and only UserInput; PREFILL_JUDGE takes none"),
                SettingField.of("fields", "array").note("argument or result keys to look under; empty is every "
                        + "string value; PREFILL_JUDGE takes none"),
                SettingField.of("limit", "integer").note("SIZE: the character cap; RATE: calls within windowSeconds; "
                        + "PREFILL_JUDGE: the threshold in percent, 1-99. Left out, it is the detector's default (SIZE "
                        + GuardrailRule.Detector.SIZE.defaultLimit() + ", RATE " + GuardrailRule.Detector.RATE.defaultLimit()
                        + ", PREFILL_JUDGE " + GuardrailRule.Detector.PREFILL_JUDGE.defaultLimit() + "); an update that changes the "
                        + "detector moves a limit still at the old detector's default to the new one's"),
                SettingField.of("windowSeconds", "integer").note("RATE only, at most "
                        + GuardrailPolicyService.MAX_WINDOW_SECONDS),
                SettingField.of("patterns", "array").note("DENY_PATTERN only: regular expressions"),
                SettingField.of("label", "string").note("DENY_PATTERN only: a match shows as [masked:label]"),
                SettingField.of("kinds", "array").note("PII: " + GuardrailRule.PII_KINDS + "; PREFILL_JUDGE: "
                        + GuardrailRule.JUDGE_KINDS + "; empty is every kind"));
    }

    @Override
    public Object read(SettingScope settingScope) {
        GuardrailService.Overview o = guardrails.overview(scope.viewer());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(GuardrailScope.DEPLOYMENT, layer(GuardrailScope.DEPLOYMENT, o.deployment()));
        if (o.universe() != null) {
            out.put(GuardrailScope.UNIVERSE, layer(GuardrailScope.UNIVERSE, o.universe()));
        }
        out.put("alwaysOn", o.alwaysOn());
        out.put("countDays", o.countDays());
        return out;
    }

    @Override
    public SettingPlan plan(SettingScope settingScope, SettingEdit edit) {
        Target t = target(edit);
        GuardrailPolicyService.Document doc = policy.read(t.scope);
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        Said target = CardValue.code(LAYER, t.layer).said();
        Said lead = null;
        String rowId = null;
        Said effect = effect(t.layer, doc.mode(), false);
        switch (edit.op()) {
            case SettingEdit.SET -> {
                only(edit, LAYER, MODE);
                GuardrailPolicyService.Mode mode = mode(edit);
                NotificationAreaValues.change(changes, MODE, CardValue.code(MODE, doc.mode()),
                        CardValue.code(MODE, mode));
                effect = effect(t.layer, mode, mode != doc.mode());
            }
            case SettingEdit.ADD -> {
                if (Boolean.TRUE.equals(NotificationAreaValues.bool(edit, STARTER))) {
                    only(edit, LAYER, STARTER);
                    Map<String, GuardrailRule> missing = GuardrailPolicyService.missingStarterRules(doc.rules());
                    if (missing.isEmpty()) {
                        throw new SettingRefusal(ToolResponse.NO_OP_EDIT, "The " + t.layer + " layer already has "
                                + "every starter rule — nothing to add.");
                    }
                    if (GuardrailPolicyService.exceedsMaxRules(doc.rules(), missing)) {
                        throw SettingRefusal.invalid("A layer holds at most " + GuardrailPolicyService.MAX_RULES
                                + " rules; the " + t.layer + " layer has " + doc.rules().size() + " and the starter "
                                + "set would add " + missing.size() + ". Nothing was changed.");
                    }
                    missing.forEach((id, rule) -> changes.add(
                            ConfirmRequiredData.Change.named(Said.data(id), null, whole(rule))));
                    lead = Said.of("lead.mcpGuardrail.addStarter", "target", target);
                } else {
                    String given = NotificationAreaValues.text(edit, RULE_ID);
                    if (given == null) {
                        throw SettingRefusal.missing(RULE_ID + " is required on add: the new rule's id. Nothing was "
                                + "changed.");
                    }
                    String id = GuardrailPolicyService.checkId(given);
                    if (doc.rules().containsKey(id)) {
                        throw SettingRefusal.invalid("The " + t.layer + " layer already has rule " + id + " — use "
                                + "op update with id " + t.layer + ":" + id + ". Nothing was changed.");
                    }
                    if (doc.rules().size() >= GuardrailPolicyService.MAX_RULES) {
                        throw SettingRefusal.invalid("A layer holds at most " + GuardrailPolicyService.MAX_RULES
                                + " rules. Nothing was changed.");
                    }
                    GuardrailRule rule = GuardrailPolicyService.normalize(rule(null, edit));
                    diff(changes, null, rule);
                    rowId = t.layer + ":" + id;
                }
            }
            case SettingEdit.UPDATE -> {
                GuardrailRule before = stored(doc, t);
                GuardrailRule after = GuardrailPolicyService.normalize(rule(before, edit));
                diff(changes, before, after);
                rowId = edit.id();
            }
            default -> {
                diff(changes, stored(doc, t), null);
                rowId = edit.id();
            }
        }
        if (rowId != null) {
            target = Said.of("target.mcpGuardrail.rule", "rule", rowId.substring(rowId.indexOf(':') + 1),
                    "layer", target);
        }
        return SettingPlan.of(target, changes).lead(lead).effect(effect)
                .forAgent(rowId == null ? null : "The rule's row id is " + rowId + ".");
    }

    @Override
    public Object apply(SettingScope settingScope, SettingEdit edit, Map<String, String> secrets) {
        Target t = target(edit);
        Long layerScope = t.scope;
        switch (edit.op()) {
            case SettingEdit.SET -> policy.setMode(layerScope, mode(edit));
            case SettingEdit.ADD -> {
                if (Boolean.TRUE.equals(NotificationAreaValues.bool(edit, STARTER))) {
                    policy.addStarterRules(layerScope);
                } else {
                    policy.put(layerScope, NotificationAreaValues.text(edit, RULE_ID), rule(null, edit));
                }
            }
            case SettingEdit.UPDATE -> policy.put(layerScope, t.ruleId,
                    rule(stored(policy.read(layerScope), t), edit));
            default -> policy.remove(layerScope, t.ruleId);
        }
        return read(settingScope);
    }

    private record Target(String layer, String ruleId, Long scope) {
    }

    // 층과 규칙을 고르고, 그 층을 이 사람이 쓸 수 있는지 화면의 저장과 같이 잰다.
    private Target target(SettingEdit edit) {
        String layer;
        String ruleId = null;
        if (SettingEdit.SET.equals(edit.op()) || SettingEdit.ADD.equals(edit.op())) {
            layer = NotificationAreaValues.text(edit, LAYER);
            if (layer == null || !LAYERS.contains(layer)) {
                throw SettingRefusal.missing(LAYER + " is required: one of " + LAYERS + ". Nothing was changed.");
            }
        } else {
            String id = edit.id();
            int colon = id == null ? -1 : id.indexOf(':');
            layer = colon < 0 ? null : id.substring(0, colon);
            if (layer == null || !LAYERS.contains(layer)) {
                throw SettingRefusal.missing("id is required: a rule row id <layer>:<ruleId> from ReadResources area "
                        + NAME + ". Nothing was changed.");
            }
            if (edit.has(LAYER) || edit.has(MODE) || edit.has(RULE_ID) || edit.has(STARTER)) {
                throw SettingRefusal.invalid(edit.op() + " takes only rule fields; the layer and rule come from the "
                        + "id. Nothing was changed.");
            }
            ruleId = id.substring(colon + 1);
        }
        if (GuardrailScope.DEPLOYMENT.equals(layer) && !AuthContext.hasRole(QuviRole.SYSTEM_ADMIN)) {
            throw new SettingRefusal(ToolResponse.NOT_AUTHORIZED, "The deployment layer is changed by a System Admin, "
                    + "as on the " + screen() + "; use layer universe. Nothing was changed.");
        }
        return new Target(layer, ruleId, scope.writable(layer));
    }

    private static GuardrailRule stored(GuardrailPolicyService.Document doc, Target t) {
        GuardrailRule rule = doc.rules().get(t.ruleId);
        if (rule == null) {
            throw SettingRefusal.notFound("Guardrail rule", t.layer + ":" + t.ruleId);
        }
        return rule;
    }

    private static void only(SettingEdit edit, String... allowed) {
        List<String> ok = List.of(allowed);
        List<String> extra = edit.values().keySet().stream().filter(k -> !ok.contains(k)).toList();
        if (!extra.isEmpty()) {
            throw SettingRefusal.invalid("This op takes only " + ok + ", not " + extra + ". Nothing was changed.");
        }
    }

    private static GuardrailPolicyService.Mode mode(SettingEdit edit) {
        return option(edit, MODE, GuardrailPolicyService.Mode.class, null, true);
    }

    // 주지 않은 칸은 저장된 규칙의 값을 잇는다 — 새 규칙이면 비운다(상한만은 limit 이 정한다). 저장은 그 탐지기가 쓰지 않는 칸을
    // 비운다.
    private static GuardrailRule rule(GuardrailRule before, SettingEdit edit) {
        if (before == null) {
            only(edit, LAYER, RULE_ID, "direction", "detector", "action", "enabled", "tools", "fields", "limit",
                    "windowSeconds", "patterns", "label", "kinds");
        } else {
            only(edit, RULE_FIELDS.toArray(String[]::new));
        }
        GuardrailRule.Direction direction = option(edit, "direction", GuardrailRule.Direction.class,
                before == null ? null : before.direction(), before == null);
        GuardrailRule.Detector detector = option(edit, "detector", GuardrailRule.Detector.class,
                before == null ? null : before.detector(), before == null);
        return new GuardrailRule(
                direction,
                detector,
                option(edit, "action", GuardrailRule.Action.class, before == null ? null : before.action(),
                        before == null),
                edit.has("enabled") ? Boolean.TRUE.equals(NotificationAreaValues.bool(edit, "enabled"))
                        : before == null || before.enabled(),
                list(edit, "tools", before == null ? null : before.tools()),
                list(edit, "fields", before == null ? null : before.fields()),
                integer(edit, "limit", limit(before, detector)),
                integer(edit, "windowSeconds", before == null ? null : before.windowSeconds()),
                list(edit, "patterns", before == null ? null : before.patterns()),
                edit.has("label") ? NotificationAreaValues.blankToNull(NotificationAreaValues.text(edit, "label"))
                        : before == null ? null : before.label(),
                list(edit, "kinds", before == null ? null : before.kinds()));
    }

    // 화면의 상한 칸과 같이 — 사람이 정하지 않은 상한(비었거나 옛 탐지기의 기본값)은 새 탐지기의 기본값을 따른다. 안 그러면 호출 수
    // 60 이 글자 수 60 으로 남아, Enforce 의 Block 에서 60자 넘는 입력이 모두 거절되는데 카드의 diff 에는 상한 줄이 서지 않는다.
    private static Integer limit(GuardrailRule before, GuardrailRule.Detector detector) {
        if (before == null) {
            return detector.defaultLimit();
        }
        if (before.detector() != detector
                && (before.limit() == null || before.limit().equals(before.detector().defaultLimit()))) {
            return detector.defaultLimit();
        }
        return before.limit();
    }

    private static <E extends Enum<E>> E option(SettingEdit edit, String field, Class<E> type, E current,
                                                boolean required) {
        String v = NotificationAreaValues.blankToNull(NotificationAreaValues.text(edit, field));
        if (v == null) {
            if (required && current == null) {
                throw SettingRefusal.missing(field + " is required: one of " + names(type.getEnumConstants())
                        + ". Nothing was changed.");
            }
            return current;
        }
        try {
            return Enum.valueOf(type, v.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw SettingRefusal.invalid(field + " is one of " + names(type.getEnumConstants()) + ", not `" + v
                    + "`. Nothing was changed.");
        }
    }

    private static List<String> list(SettingEdit edit, String field, List<String> current) {
        if (edit.has(field)) {
            return NotificationAreaValues.strings(edit, field);
        }
        return current == null ? List.of() : current;
    }

    private static Integer integer(SettingEdit edit, String field, Integer current) {
        if (!edit.has(field)) {
            return current;
        }
        Long v = NotificationAreaValues.number(edit, field);
        if (v != null && (v < Integer.MIN_VALUE || v > Integer.MAX_VALUE)) {
            throw SettingRefusal.invalid(field + " is out of range. Nothing was changed.");
        }
        return v == null ? null : v.intValue();
    }

    private static void diff(List<ConfirmRequiredData.Change> out, GuardrailRule before, GuardrailRule after) {
        for (String field : RULE_FIELDS) {
            NotificationAreaValues.change(out, field, cell(before, field), cell(after, field));
        }
    }

    // 비운 칸에 뜻이 있으면(모든 tool 등) 그 뜻으로 선다 — 그 탐지기가 쓰지 않는 칸은 빈 채다.
    private static Object cell(GuardrailRule r, String field) {
        if (r == null) {
            return null;
        }
        Object value = shape(r).get(field);
        boolean judge = r.detector() == GuardrailRule.Detector.PREFILL_JUDGE;
        return switch (field) {
            case "direction", "detector", "action" -> CardValue.code(field, value);
            case "tools" -> judge ? value : NotificationAreaValues.orWord(value, "value.tools.all");
            case "fields" -> judge ? value : NotificationAreaValues.orWord(value, "value.fields.all");
            case "kinds" -> judge || r.detector() == GuardrailRule.Detector.PII
                    ? NotificationAreaValues.orWord(NotificationAreaValues.codes(field, r.kinds()), "value.kinds.all")
                    : value;
            case "limit" -> switch (r.detector()) {
                case SIZE -> NotificationAreaValues.counted(value, "value.limit.characters");
                case RATE -> NotificationAreaValues.counted(value, "value.limit.calls");
                case PREFILL_JUDGE -> NotificationAreaValues.counted(value, "value.limit.percent");
                default -> value;
            };
            default -> value;
        };
    }

    private static Map<String, Object> shape(GuardrailRule r) {
        Map<String, Object> m = new TreeMap<>();
        if (r == null) {
            return m;
        }
        m.put("direction", r.direction());
        m.put("detector", r.detector());
        m.put("action", r.action());
        m.put("enabled", r.enabled());
        m.put("tools", r.tools());
        m.put("fields", r.fields());
        m.put("limit", r.limit());
        m.put("windowSeconds", r.windowSeconds());
        m.put("patterns", r.patterns());
        m.put("label", r.label());
        m.put("kinds", r.kinds());
        return m;
    }

    // 한 줄에 선 규칙 하나 — 채워진 칸을 모두 말한다.
    private static CardValue whole(GuardrailRule r) {
        List<Said> parts = new ArrayList<>();
        for (String field : RULE_FIELDS) {
            Said value = CardValue.of(cell(r, field)).said();
            if (value != null) {
                parts.add(Said.of("value.pair", "name", NotificationAreaValues.item(field), "value", value));
            }
        }
        return CardValue.said(Said.list(parts));
    }

    private static Map<String, Object> layer(String layer, GuardrailService.LayerView v) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (v.universeName() != null) {
            out.put("universeName", v.universeName());
        }
        out.put(MODE, v.mode());
        out.put("editable", v.editable());
        List<Map<String, Object>> rules = new ArrayList<>();
        for (GuardrailService.RuleRow row : v.rules()) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("id", layer + ":" + row.id());
            r.putAll(shape(row.rule()));
            r.put("detections", row.detections());
            r.put("falsePositives", row.falsePositives());
            rules.add(r);
        }
        out.put("rules", rules);
        return out;
    }

    // switching: the edit moves the layer to this mode — the card names what the rules start or stop doing, not the
    // mode the layer leaves.
    private static Said effect(String layer, GuardrailPolicyService.Mode mode, boolean switching) {
        Said who = Said.of(GuardrailScope.DEPLOYMENT.equals(layer) ? "effect.mcpGuardrail.deployment"
                : "effect.mcpGuardrail.universe");
        if (mode == GuardrailPolicyService.Mode.MONITOR) {
            return Said.all(who, Said.of(switching ? "effect.mcpGuardrail.toMonitor"
                    : "effect.mcpGuardrail.inMonitor"));
        }
        return switching ? Said.all(who, Said.of("effect.mcpGuardrail.toEnforce")) : who;
    }

    private static List<String> names(Enum<?>[] values) {
        return Arrays.stream(values).map(Enum::name).toList();
    }
}
