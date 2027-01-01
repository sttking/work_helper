package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.agent.NodeOverrideChoices;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Function;

import com.daquv.quvi.agent.nl2sql.tool.dto.SuggestAddEvalCaseArgs;
import com.daquv.quvi.agent.nl2sql.tool.dto.SuggestAddEvalCaseArgs.AltGoldSqlArg;
import com.daquv.quvi.agent.nl2sql.tool.dto.SuggestAddEvalCaseArgs.FollowUpTurnArg;
import com.daquv.quvi.agent.nl2sql.tool.dto.SuggestAddEvalCaseArgs.ToolLimitArg;
import com.daquv.quvi.agent.tool.dto.SuggestEditEvalCaseArgs;
import com.daquv.quvi.dto.eval.AltGoldSql;
import com.daquv.quvi.dto.eval.FollowUpTurn;
import com.daquv.quvi.dto.eval.OutcomeType;
import com.daquv.quvi.dto.eval.EvalCaseRequest;
import com.daquv.quvi.dto.eval.EvalCaseCurrent;
import com.daquv.quvi.dto.eval.EvalCasePatch;
import com.daquv.quvi.dto.eval.EvalComparisonSettings;
import com.daquv.quvi.entity.EvalSplit;
import com.daquv.quvi.service.eval.EvalCrudService;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Strings;

/**
 * Eval Case Suggestion 카드의 칸 — 이름·화면 표기·값 모양을 한 곳에 둔다. 카드의 {@code changes[]} 와 [Apply] 가 보내는 본문이
 * 같은 이름을 쓴다(Eval 의 JSON 반입 형식과 같다). 배열 칸의 값은 카드가 그대로 보이는 맵 목록이다.
 */
public final class EvalCaseCardFields {

    private EvalCaseCardFields() {}

    /**
     * 「전역 채점 설정 따름」으로 되돌릴 칸 이름의 목록 — 칸 값이 아니라 칸 이름이라 다른 칸과 따로 둔다. 카드 줄로는 그 칸마다
     * 지금 값 → null 로 펼쳐지고, 그 줄에 {@link #RESET} 표시가 붙는다(null 은 다른 자리에서 "그대로" 라 표시 없이는 되돌리기가 사라진다).
     */
    public static final String RESET = "resetToGlobal";

    // 결과 비교 설정의 단일 값 칸 — 한 줄이 화면 표기·두 인자 record·지금 값·등록 요청을 함께 잇는다. 비교 설정을 새로 두면
    // 여기 한 줄만 더한다. 네 곳에 따로 적으면 하나를 빠뜨려도 컴파일되고, 카드에서 칸이 사라지거나 [Apply] 가 값을 버린다.
    private record Comparison(String key, String label,
                              Function<SuggestAddEvalCaseArgs, Object> fromAdd,
                              Function<SuggestEditEvalCaseArgs, Object> fromEdit,
                              Function<EvalComparisonSettings, Object> current,
                              BiConsumer<EvalCaseRequest, Object> apply) {}

    private static final List<Comparison> COMPARISONS = List.of(
            new Comparison("ignoreRowOrder", "Ignore Row Order",
                    SuggestAddEvalCaseArgs::ignoreRowOrder, SuggestEditEvalCaseArgs::ignoreRowOrder,
                    EvalComparisonSettings::getIgnoreRowOrder, (r, v) -> r.setIgnoreRowOrder((Boolean) v)),
            new Comparison("ignoreColumnOrder", "Ignore Col Order",
                    SuggestAddEvalCaseArgs::ignoreColumnOrder, SuggestEditEvalCaseArgs::ignoreColumnOrder,
                    EvalComparisonSettings::getIgnoreColumnOrder, (r, v) -> r.setIgnoreColumnOrder((Boolean) v)),
            new Comparison("allowExtraColumn", "Allow Extra Col",
                    SuggestAddEvalCaseArgs::allowExtraColumn, SuggestEditEvalCaseArgs::allowExtraColumn,
                    EvalComparisonSettings::getAllowExtraColumn, (r, v) -> r.setAllowExtraColumn((Boolean) v)),
            new Comparison("allowWiderRange", "Allow Wider Range",
                    SuggestAddEvalCaseArgs::allowWiderRange, SuggestEditEvalCaseArgs::allowWiderRange,
                    EvalComparisonSettings::getAllowWiderRange, (r, v) -> r.setAllowWiderRange((Boolean) v)),
            new Comparison("codeLabelEquivalent", "Code Label Equivalent",
                    SuggestAddEvalCaseArgs::codeLabelEquivalent, SuggestEditEvalCaseArgs::codeLabelEquivalent,
                    EvalComparisonSettings::getCodeLabelEquivalent, (r, v) -> r.setCodeLabelEquivalent((Boolean) v)),
            new Comparison("tolerance", "Tolerance",
                    SuggestAddEvalCaseArgs::tolerance, SuggestEditEvalCaseArgs::tolerance,
                    EvalComparisonSettings::getTolerance,
                    (r, v) -> r.setTolerance(v instanceof Number n ? n.doubleValue() : null)));

    // 화면(Eval 편집 창)의 칸 이름 그대로 — MCP 가이드가 이 이름으로 칸을 가리킨다.
    private static final Map<String, String> LABELS = new LinkedHashMap<>();

    static {
        LABELS.put("question", "Question");
        LABELS.put("goldSql", "Gold SQL");
        LABELS.put("altGoldSqls", "Alternate Gold SQL");
        LABELS.put("followUpTurns", "Follow-up Turns");
        LABELS.put("conditionCols", "Answer columns");
        COMPARISONS.forEach(f -> LABELS.put(f.key(), f.label()));
        LABELS.put("description", "Description");
        LABELS.put("maxNl2sqlTimeMs", "Max NL2SQL Time (ms)");
        LABELS.put("maxSqlExecTimeMs", "Max SQL Exec Time, sum (ms)");
        LABELS.put("maxTotalToolCalls", "Max Total Tool Calls");
        LABELS.put("toolLimits", "Tool Call Limits");
        LABELS.put("passLevel", "Pass Level");
        LABELS.put("evalSplit", "Train / Held-out");
    }

    /** 새 케이스의 칸 값 — 준 칸만, {@link #LABELS} 순서로. */
    public static Map<String, Object> values(SuggestAddEvalCaseArgs a) {
        Map<String, Object> v = new LinkedHashMap<>();
        put(v, "question", Strings.stripToNull(a.question()));
        put(v, "goldSql", Strings.stripToNull(a.goldSql()));
        put(v, "altGoldSqls", alts(a.altGoldSqls()));
        put(v, "followUpTurns", turns(a.followUpTurns()));
        put(v, "conditionCols", a.conditionCols());
        COMPARISONS.forEach(f -> put(v, f.key(), f.fromAdd().apply(a)));
        put(v, "description", Strings.stripToNull(a.description()));
        put(v, "maxNl2sqlTimeMs", a.maxNl2sqlTimeMs());
        put(v, "maxSqlExecTimeMs", a.maxSqlExecTimeMs());
        put(v, "maxTotalToolCalls", a.maxTotalToolCalls());
        put(v, "toolLimits", limits(a.toolLimits()));
        put(v, "passLevel", Strings.stripToNull(a.passLevel()));
        String split = evalSplit(a.evalSplit());
        put(v, "evalSplit", split == null || split.isEmpty() ? null : split);
        return v;
    }

    /** 바꾸자는 칸 값 — 준 칸만. 배열은 빈 배열도 값이다(비우자는 것). */
    public static Map<String, Object> values(SuggestEditEvalCaseArgs a) {
        Map<String, Object> v = new LinkedHashMap<>();
        put(v, "question", Strings.stripToNull(a.question()));
        put(v, "goldSql", Strings.stripToNull(a.goldSql()));
        if (a.altGoldSqls() != null) v.put("altGoldSqls", alts(a.altGoldSqls()));
        if (a.followUpTurns() != null) v.put("followUpTurns", turns(a.followUpTurns()));
        if (a.conditionCols() != null) v.put("conditionCols", a.conditionCols());
        COMPARISONS.forEach(f -> put(v, f.key(), f.fromEdit().apply(a)));
        if (a.description() != null) v.put("description", a.description().trim());
        put(v, "maxNl2sqlTimeMs", a.maxNl2sqlTimeMs());
        put(v, "maxSqlExecTimeMs", a.maxSqlExecTimeMs());
        put(v, "maxTotalToolCalls", a.maxTotalToolCalls());
        if (a.toolLimits() != null) v.put("toolLimits", limits(a.toolLimits()));
        // 빈 문자열은 단계를 지우자는 것이다.
        if (a.passLevel() != null) v.put("passLevel", a.passLevel().strip());
        // 빈 문자열은 자동으로 되돌리자는 것이다.
        if (a.evalSplit() != null) v.put("evalSplit", evalSplit(a.evalSplit()));
        if (a.resetToGlobal() != null && !a.resetToGlobal().isEmpty()) {
            v.put(RESET, a.resetToGlobal().stream().filter(Objects::nonNull).map(String::strip).distinct().toList());
        }
        return v;
    }

    /** 지금 값 — 카드가 비교하고 보이는 모양으로. 후속 turn 은 Suggestion 이 다루는 칸(질문·Gold SQL·기대 종류)만. */
    public static Map<String, Object> current(String question, EvalCaseCurrent cur) {
        EvalComparisonSettings c = cur.getComparison();
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("question", question);
        v.put("goldSql", cur.getGoldSql());
        v.put("altGoldSqls", cur.getAltGoldSqls() == null ? List.of() : cur.getAltGoldSqls().stream()
                .map(x -> alt(x.getSql(), x.getReason())).toList());
        v.put("followUpTurns", cur.getFollowUpTurns() == null ? List.of() : cur.getFollowUpTurns().stream()
                .map(t -> turn(t.getQuestion(), t.getGoldSql(),
                        t.getOutcomeType() == null ? null : t.getOutcomeType().name())).toList());
        v.put("conditionCols", c == null || c.getConditionCols() == null ? List.of() : c.getConditionCols());
        COMPARISONS.forEach(f -> v.put(f.key(), c == null ? null : f.current().apply(c)));
        v.put("description", cur.getDescription());
        v.put("maxNl2sqlTimeMs", cur.getMaxNl2sqlTimeMs());
        v.put("maxSqlExecTimeMs", cur.getMaxSqlExecTimeMs());
        v.put("maxTotalToolCalls", cur.getMaxTotalToolCalls());
        v.put("toolLimits", cur.getToolLimits() == null ? List.of() : cur.getToolLimits().stream()
                .map(l -> limit(l.getToolName(), l.getMaxCount())).toList());
        v.put("passLevel", cur.getPassLevel() == null ? "" : cur.getPassLevel());
        v.put("evalSplit", cur.getEvalSplit() == null ? "" : cur.getEvalSplit());
        return v;
    }

    /** 새 케이스의 카드 줄 — 칸마다 지금 값 없음. */
    public static List<Map<String, Object>> addChanges(Map<String, Object> values) {
        List<Map<String, Object>> changes = new ArrayList<>();
        values.forEach((field, value) -> changes.add(change(field, null, value)));
        return changes;
    }

    /** 바뀌는 칸만의 카드 줄. 빈 배열과 없음은 같은 값으로 본다. 이미 전역을 따르는 칸의 되돌리기는 줄이 없다. */
    public static List<Map<String, Object>> editChanges(Map<String, Object> current, Map<String, Object> values) {
        List<Map<String, Object>> changes = new ArrayList<>();
        for (Map.Entry<String, Object> e : values.entrySet()) {
            if (RESET.equals(e.getKey())) {
                if (e.getValue() instanceof List<?> fields) {
                    for (Object field : fields) {
                        Object now = current.get(String.valueOf(field));
                        if (now != null) {
                            Map<String, Object> c = change(String.valueOf(field), now, null);
                            c.put(RESET, true);
                            changes.add(c);
                        }
                    }
                }
                continue;
            }
            Object now = current.get(e.getKey());
            if (!Objects.equals(emptyToNull(now), emptyToNull(e.getValue()))) {
                changes.add(change(e.getKey(), now, e.getValue()));
            }
        }
        return changes;
    }

    /** 받을 수 없는 칸이면 그 까닭, 아니면 null. 등록 때 다시 검사되지만 agent 가 카드 전에 고치게 한다. */
    public static String invalid(Map<String, Object> values) {
        // 큐의 Suggestion 인자는 모델이 보낸 맵 그대로라 칸 값의 타입이 보장되지 않는다 — 캐스트하지 말고 까닭으로 거절한다.
        for (String key : List.of("question", "goldSql", "description", "passLevel", "evalSplit")) {
            if (values.get(key) != null && !(values.get(key) instanceof String)) {
                return key + " must be text";
            }
        }
        if (values.get("passLevel") instanceof String level && !level.isEmpty()
                && !NodeOverrideChoices.EFFORT_PRESETS.contains(level)) {
            return "passLevel must be one of " + String.join(", ", NodeOverrideChoices.EFFORT_PRESETS) + ", or \"\" to clear it";
        }
        if (values.get("evalSplit") instanceof String split && !EvalCrudService.meansAutomaticEvalSplit(split)
                && EvalSplit.parse(split) == null) {
            return "evalSplit must be train or heldOut, or \"\" for automatic";
        }
        if (values.get("tolerance") instanceof Number n && (Double.isNaN(n.doubleValue()) || n.doubleValue() < 0)) {
            return "tolerance must be 0 or more";
        }
        if (values.get("conditionCols") instanceof List<?> cols && cols.stream().anyMatch(c -> !(c instanceof Integer i) || i < 0)) {
            return "conditionCols are 0-based column positions";
        }
        for (String key : List.of("maxNl2sqlTimeMs", "maxSqlExecTimeMs", "maxTotalToolCalls")) {
            if (values.get(key) instanceof Number n && n.longValue() <= 0) {
                return key + " must be more than 0";
            }
        }
        if (values.get("altGoldSqls") instanceof List<?> alts) {
            for (Object o : alts) {
                if (o instanceof Map<?, ?> m && text(m.get("sql")) == null) {
                    return "every altGoldSqls item needs sql";
                }
            }
        }
        if (values.get("followUpTurns") instanceof List<?> turns) {
            for (Object o : turns) {
                if (!(o instanceof Map<?, ?> m)) continue;
                if (text(m.get("question")) == null) {
                    return "every followUpTurns item needs question";
                }
                OutcomeType kind;
                try {
                    kind = m.get("outcomeType") == null ? OutcomeType.PRODUCES_SQL
                            : OutcomeType.valueOf(String.valueOf(m.get("outcomeType")).trim());
                } catch (IllegalArgumentException e) {
                    return "unknown outcomeType: " + m.get("outcomeType");
                }
                if (!kind.declarable()) {
                    return "outcomeType " + kind + " cannot be declared";
                }
                boolean needsGold = kind == OutcomeType.PRODUCES_SQL;
                if (needsGold && text(m.get("goldSql")) == null) {
                    return "a follow-up turn expecting " + kind + " needs goldSql";
                }
            }
        }
        if (values.get("toolLimits") instanceof List<?> limits) {
            for (Object o : limits) {
                if (o instanceof Map<?, ?> m && (text(m.get("toolName")) == null
                        || !(m.get("maxCount") instanceof Integer n) || n < 0)) {
                    return "every toolLimits item needs toolName and a maxCount of 0 or more";
                }
            }
        }
        if (values.containsKey(RESET)) {
            if (!(values.get(RESET) instanceof List<?> fields)) {
                return RESET + " must be a list of field names";
            }
            for (Object field : fields) {
                if (!(field instanceof String name) || !EvalCrudService.GLOBAL_SCORING_FIELDS.contains(name)) {
                    return RESET + " takes only " + String.join(", ", EvalCrudService.GLOBAL_SCORING_FIELDS)
                            + "; got " + field;
                }
                if (values.get(name) != null) {
                    return name + " is both given a value and named in " + RESET + " — send one of them";
                }
            }
        }
        return null;
    }

    /**
     * 카드 줄 → 부분 변경 한 건. {@link #RESET} 표시가 붙은 줄은 그 칸을 「전역 따름」으로 되돌리는 것이고, 나머지 줄은 바꿀 값이다.
     */
    public static EvalCasePatch patch(List<Map<String, Object>> changes) {
        Map<String, Object> values = new LinkedHashMap<>();
        List<String> reset = new ArrayList<>();
        for (Map<String, Object> change : changes) {
            String field = (String) change.get("field");
            if (Boolean.TRUE.equals(change.get(RESET))) {
                reset.add(field);
            } else {
                values.put(field, change.get("suggested"));
            }
        }
        EvalCasePatch patch = JsonMappers.DEFAULT.convertValue(values, EvalCasePatch.class);
        if (!reset.isEmpty()) {
            patch.setResetToGlobal(reset);
        }
        return patch;
    }

    /** 칸 값 → Eval Case 등록 요청 한 건. 카드가 보낸 값도 같은 이름이라 같은 길로 읽는다. */
    public static EvalCaseRequest toRequest(Map<String, Object> values) {
        EvalCaseRequest r = new EvalCaseRequest();
        r.setInputQuestion((String) values.get("question"));
        r.setGoldSql((String) values.get("goldSql"));
        if (values.get("altGoldSqls") instanceof List<?> alts) {
            r.setAltGoldSqls(alts.stream().filter(Map.class::isInstance).map(o -> (Map<?, ?>) o)
                    .map(m -> new AltGoldSql((String) m.get("sql"), (String) m.get("reason"))).toList());
        }
        if (values.get("followUpTurns") instanceof List<?> turns) {
            r.setFollowUpTurns(turns.stream().filter(Map.class::isInstance).map(o -> (Map<?, ?>) o)
                    .map(m -> new FollowUpTurn((String) m.get("question"), (String) m.get("goldSql"),
                            m.get("outcomeType") == null ? null
                                    : OutcomeType.valueOf(String.valueOf(m.get("outcomeType")).trim())))
                    .toList());
        }
        if (values.get("conditionCols") instanceof List<?> cols) {
            r.setConditionCols(cols.stream().map(c -> ((Number) c).intValue()).toList());
        }
        COMPARISONS.forEach(f -> f.apply().accept(r, values.get(f.key())));
        r.setDescription((String) values.get("description"));
        r.setMaxNl2sqlTimeMs(values.get("maxNl2sqlTimeMs") instanceof Number n ? n.longValue() : null);
        r.setMaxSqlExecTimeMs(values.get("maxSqlExecTimeMs") instanceof Number n ? n.longValue() : null);
        r.setMaxTotalToolCalls(values.get("maxTotalToolCalls") instanceof Number n ? n.intValue() : null);
        r.setPassLevel((String) values.get("passLevel"));
        r.setEvalSplit((String) values.get("evalSplit"));
        if (values.get("toolLimits") instanceof List<?> limits) {
            r.setToolLimits(limits.stream().filter(Map.class::isInstance).map(o -> (Map<?, ?>) o)
                    .map(m -> new EvalCaseRequest.ToolLimit((String) m.get("toolName"),
                            ((Number) m.get("maxCount")).intValue()))
                    .toList());
        }
        return r;
    }

    private static Map<String, Object> change(String field, Object current, Object suggested) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("field", field);
        c.put("label", LABELS.getOrDefault(field, field));
        c.put("current", current);
        c.put("suggested", suggested);
        return c;
    }

    private static List<Map<String, Object>> alts(List<AltGoldSqlArg> alts) {
        if (alts == null) return null;
        return alts.stream().filter(Objects::nonNull).map(a -> alt(a.sql(), a.reason())).toList();
    }

    private static List<Map<String, Object>> turns(List<FollowUpTurnArg> turns) {
        if (turns == null) return null;
        return turns.stream().filter(Objects::nonNull).map(t -> turn(t.question(), t.goldSql(), t.outcomeType())).toList();
    }

    private static List<Map<String, Object>> limits(List<ToolLimitArg> limits) {
        if (limits == null) return null;
        return limits.stream().filter(Objects::nonNull).map(l -> limit(l.toolName(), l.maxCount())).toList();
    }

    private static Map<String, Object> alt(String sql, String reason) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("sql", Strings.stripToNull(sql));
        if (Strings.stripToNull(reason) != null) m.put("reason", reason.trim());
        return m;
    }

    private static Map<String, Object> turn(String question, String goldSql, String outcomeType) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("question", Strings.stripToNull(question));
        if (Strings.stripToNull(goldSql) != null) m.put("goldSql", goldSql.trim());
        if (Strings.stripToNull(outcomeType) != null) m.put("outcomeType", outcomeType.trim());
        return m;
    }

    private static Map<String, Object> limit(String toolName, Integer maxCount) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("toolName", Strings.stripToNull(toolName));
        m.put("maxCount", maxCount);
        return m;
    }

    // 철자를 하나로 — 카드가 지금 값과 견주고 [Apply] 가 그대로 보낸다. 자동은 "", 모르는 값은 그대로 두어 invalid 가 거절한다.
    private static String evalSplit(String raw) {
        if (raw == null) return null;
        EvalSplit split = EvalSplit.parse(raw);
        if (split != null) return split.wire();
        return EvalCrudService.meansAutomaticEvalSplit(raw) ? "" : raw.strip();
    }

    private static String text(Object v) {
        return v instanceof String s ? Strings.stripToNull(s) : null;
    }

    private static void put(Map<String, Object> v, String field, Object value) {
        if (value == null) return;
        if (value instanceof List<?> list && list.isEmpty()) return;
        v.put(field, value);
    }

    private static Object emptyToNull(Object v) {
        if (v instanceof List<?> list && list.isEmpty()) return null;
        if (v instanceof String s && s.isBlank()) return null;
        return v;
    }
}
