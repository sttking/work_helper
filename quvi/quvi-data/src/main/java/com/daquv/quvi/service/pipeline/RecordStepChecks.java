package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.ColumnHandling;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NamedExpression;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.OrderItem;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.RecordStep;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Slicing;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.StepAggregate;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.StepFunction;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Stream;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 저장이 레코드 간 변환의 정의를 거르는 검사(DP-C3 행 27) — 단계의 모양, 읽는 field, 다른 Stream, 고리.
 */
final class RecordStepChecks {

    /** 거절 사유 — 어느 Stream 의 어느 단계인지를 담는다. */
    static final class Refused extends RuntimeException {
        Refused(String reason) {
            super(reason);
        }
    }

    private static final Pattern FIELD_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    private RecordStepChecks() {
    }

    static void check(PipelineDefinition def, boolean db) {
        Map<String, Stream> byTable = new HashMap<>();
        for (Stream s : def.streamsOrEmpty()) byTable.put(s.table(), s);
        for (Stream s : def.streamsOrEmpty()) checkStream(s, byTable, db);
        checkCycles(def);
        // 다른 Stream 의 단계를 따라가며 읽으므로, 단계의 모양이 맞고 고리가 없다고 본 뒤에 본다.
        for (Stream s : def.streamsOrEmpty()) checkJoinReads(s, byTable, db);
    }

    // 조인이 읽는 다른 Stream 의 field 를 그 Stream 의 GROUP 이 남겼는가 — 없는 field 는 모든 레코드에서 null 이라 조인이 조용히 다 뺀다.
    private static void checkJoinReads(Stream s, Map<String, Stream> byTable, boolean db) {
        List<RecordStep> steps = s.recordStepsOrEmpty();
        for (int i = 0; i < steps.size(); i++) {
            RecordStep step = steps.get(i);
            if (step.kind() != PipelineDefinition.StepKind.JOIN) continue;
            Set<String> left = leftBy(byTable.get(step.other()), byTable, db);
            if (left == null) continue;
            Set<String> reads = new LinkedHashSet<>(RecordExpression.parse(step.condition(), db, false).paths());
            step.fieldsOrEmpty().forEach(f -> reads.addAll(RecordExpression.parse(f.expression(), db, false).paths()));
            for (String r : reads) {
                if (!r.startsWith("other.")) continue;
                String path = r.substring("other.".length());
                if (!left.contains(first(path))) {
                    throw new Refused("Stream " + s.table() + " 의 레코드 간 변환 단계 " + (i + 1) + "(" + step.kind()
                            + "): 읽는 field '" + path + "' 은(는) Stream " + step.other()
                            + " 의 GROUP 이 남기지 않아 그 레코드에 없습니다.");
                }
            }
        }
    }

    // 다른 Stream 이 읽는 이 Stream 의 레코드가 가진 field 의 첫 이름들 — GROUP 이 없으면 원천이 주는 것을 알 수 없어 null.
    private static Set<String> leftBy(Stream s, Map<String, Stream> byTable, boolean db) {
        Set<String> left = null;
        for (RecordStep step : s.recordStepsOrEmpty()) {
            if (step.kind() == PipelineDefinition.StepKind.GROUP) {
                left = addedBy(step, db);
            } else if (left != null && step.kind() == PipelineDefinition.StepKind.UNION) {
                // 합친 레코드는 그 Stream 의 field 를 그대로 가진다.
                Set<String> united = leftBy(byTable.get(step.other()), byTable, db);
                if (united == null) left = null;
                else left.addAll(united);
            } else if (left != null) {
                left.addAll(addedBy(step, db));
            }
        }
        // 증분 Stream 은 그 테이블을 읽어(DP-I32) 레코드의 field 가 칸 이름이다.
        if (left != null && StreamRecords.readsTable(s, true)) {
            for (Column c : s.columnsOrEmpty()) {
                if (c.handlingOrLoad() == ColumnHandling.LOAD) left.add(db ? c.name().toLowerCase(Locale.ROOT) : c.name());
            }
        }
        return left;
    }

    private static void checkStream(Stream s, Map<String, Stream> byTable, boolean db) {
        List<RecordStep> steps = s.recordStepsOrEmpty();
        if (steps.isEmpty()) return;
        String who = "Stream " + s.table();
        // 단계가 이 Stream 의 레코드에서 읽는 field 들 — 그 레코드를 받은 그대로 읽는 동안의 것만 모은다.
        Set<String> sourceReads = new LinkedHashSet<>();
        Set<String> added = new HashSet<>();
        // GROUP 뒤의 레코드가 가진 field 의 이름 — 그 앞에는 원천이 주는 것을 알 수 없어 null.
        Set<String> left = null;
        for (int i = 0; i < steps.size(); i++) {
            RecordStep step = steps.get(i);
            String at = who + " 의 레코드 간 변환 단계 " + (i + 1);
            if (step == null || step.kind() == null) throw new Refused(at + ": 종류를 정하세요.");
            at += "(" + step.kind() + ")";
            Set<String> own = new LinkedHashSet<>();
            Set<String> introduced = new LinkedHashSet<>();
            switch (step.kind()) {
                case LATEST_PER_KEY, KEEP_KEYS_WHERE, NUMBER_WITHIN_KEY -> {
                    only(at, step, step.kind() == PipelineDefinition.StepKind.KEEP_KEYS_WHERE ? "key order condition"
                            : step.kind() == PipelineDefinition.StepKind.NUMBER_WITHIN_KEY ? "key order name"
                            : "key order");
                    for (String k : step.keyOrEmpty()) own.addAll(paths(at, "key", k, db));
                    if (step.orderOrEmpty().isEmpty()) throw new Refused(at + ": 순서(order)를 하나 이상 정하세요.");
                    for (OrderItem o : step.orderOrEmpty()) own.addAll(paths(at, "순서", o.expression(), db));
                    if (step.kind() == PipelineDefinition.StepKind.KEEP_KEYS_WHERE) {
                        own.addAll(paths(at, "조건", step.condition(), db));
                    }
                    if (step.kind() == PipelineDefinition.StepKind.NUMBER_WITHIN_KEY) {
                        introduced.add(fieldName(at, step.name(), db));
                    }
                }
                case GROUP -> {
                    only(at, step, "group aggregates");
                    if (step.groupOrEmpty().isEmpty() && step.aggregatesOrEmpty().isEmpty()) {
                        throw new Refused(at + ": 묶을 key(group)나 집계(aggregates)를 하나 이상 정하세요.");
                    }
                    for (NamedExpression g : step.groupOrEmpty()) {
                        own.addAll(paths(at, "key '" + g.name() + "'", g.expression(), db));
                        introduced.add(fieldName(at, g.name(), db));
                    }
                    for (StepAggregate a : step.aggregatesOrEmpty()) {
                        if (a.function() == null) throw new Refused(at + ": 집계 '" + a.name() + "' 의 함수를 정하세요.");
                        if (a.expression() == null || a.expression().isBlank()) {
                            if (a.function() != StepFunction.COUNT) {
                                throw new Refused(at + ": 집계 '" + a.name() + "' 의 식을 정하세요 — 식 없이는 COUNT 만 레코드 수를 셉니다.");
                            }
                        } else {
                            own.addAll(paths(at, "집계 '" + a.name() + "'", a.expression(), db));
                        }
                        introduced.add(fieldName(at, a.name(), db));
                    }
                }
                case JOIN, UNION -> {
                    only(at, step, step.kind() == PipelineDefinition.StepKind.JOIN ? "other join condition fields"
                            : "other");
                    Stream other = otherOf(at, s, step, byTable);
                    if (step.kind() == PipelineDefinition.StepKind.JOIN) {
                        if (step.condition() == null || step.condition().isBlank()) {
                            throw new Refused(at + ": 조건(condition)을 정하세요.");
                        }
                        List<String> reads = new ArrayList<>(paths(at, "조건", step.condition(), db));
                        for (NamedExpression f : step.fieldsOrEmpty()) {
                            reads.addAll(paths(at, "field '" + f.name() + "'", f.expression(), db));
                            introduced.add(fieldName(at, f.name(), db));
                        }
                        for (String r : reads) {
                            if (r.startsWith("this.")) {
                                own.add(r.substring("this.".length()));
                            } else if (r.startsWith("other.")) {
                                hiddenOf(at, other, r.substring("other.".length()), db);
                            } else {
                                throw new Refused(at + ": 조인의 식이 읽는 field '" + r
                                        + "' 은(는) this. 나 other. 로 시작해 이 Stream 의 레코드인지 다른 Stream 의 레코드인지 밝혀야 합니다.");
                            }
                        }
                    }
                }
            }
            for (String name : introduced) {
                if (!added.add(name)) throw new Refused(at + ": field '" + name + "' 을(를) 두 번 더합니다.");
            }
            if (left != null) {
                for (String r : own) {
                    if (!left.contains(first(r))) {
                        throw new Refused(at + ": 읽는 field '" + r + "' 은(는) 앞의 GROUP 이 남기지 않아 이 레코드에 없습니다.");
                    }
                }
            } else {
                sourceReads.addAll(own);
            }
            if (step.kind() == PipelineDefinition.StepKind.GROUP) {
                left = new HashSet<>(introduced);
            } else if (left != null) {
                left.addAll(introduced);
            }
        }
        for (Column c : s.columnsOrEmpty()) {
            for (String read : sourceReads) {
                if (hides(c, read, db)) {
                    throw new Refused(who + ": 레코드 간 변환이 읽는 field '" + read + "' 은(는) 싣지 않거나 암호화해 싣는 칸 '"
                            + c.name() + "' 의 field 라 읽을 수 없습니다.");
                }
            }
        }
        if (left != null) {
            if (!s.childrenOrEmpty().isEmpty()) {
                throw new Refused(who + ": GROUP 은 레코드를 묶은 것으로 바꿔 자식 테이블이 읽을 배열이 남지 않습니다.");
            }
            for (Column c : s.columnsOrEmpty()) {
                List<String> reads = c.computed() ? new ArrayList<>(RecordExpression.parse(c.expression(), db, true).paths())
                        : List.of(c.pathOrName());
                for (String r : reads) {
                    if (c.carriesSliceValue()) continue;
                    if (!left.contains(first(r))) {
                        throw new Refused(who + ": 칸 '" + c.name() + "' 이(가) 읽는 field '" + r + "' 은(는) GROUP 이 남기지 않아 레코드에 없습니다.");
                    }
                }
            }
        }
    }

    /** 단계가 이 Stream 의 레코드에서 읽거나 더하는 field 의 경로들 — 매핑 모양을 잴 때 매핑된 field 로 친다. */
    static Set<String> fieldsOf(Stream s, boolean db) {
        Set<String> out = new LinkedHashSet<>();
        for (RecordStep step : s.recordStepsOrEmpty()) {
            List<String> texts = new ArrayList<>(step.keyOrEmpty());
            step.orderOrEmpty().forEach(o -> texts.add(o.expression()));
            step.groupOrEmpty().forEach(g -> texts.add(g.expression()));
            step.aggregatesOrEmpty().forEach(a -> texts.add(a.expression()));
            step.fieldsOrEmpty().forEach(f -> texts.add(f.expression()));
            texts.add(step.condition());
            for (String text : texts) {
                if (text == null || text.isBlank()) continue;
                for (String path : RecordExpression.parse(text, db, false).paths()) {
                    out.add(path.startsWith("this.") ? path.substring("this.".length()) : path);
                }
            }
        }
        out.addAll(addedBy(s, db));
        return out;
    }

    /** 단계가 이 Stream 의 레코드에 더하는 field 의 이름들 — 받은 그대로의 레코드에는 없다. */
    static Set<String> addedBy(Stream s, boolean db) {
        Set<String> out = new LinkedHashSet<>();
        for (RecordStep step : s.recordStepsOrEmpty()) out.addAll(addedBy(step, db));
        return out;
    }

    private static Set<String> addedBy(RecordStep step, boolean db) {
        Set<String> out = new LinkedHashSet<>();
        step.groupOrEmpty().forEach(g -> out.add(db ? g.name().toLowerCase(Locale.ROOT) : g.name()));
        step.aggregatesOrEmpty().forEach(a -> out.add(db ? a.name().toLowerCase(Locale.ROOT) : a.name()));
        step.fieldsOrEmpty().forEach(f -> out.add(db ? f.name().toLowerCase(Locale.ROOT) : f.name()));
        if (step.name() != null) out.add(db ? step.name().toLowerCase(Locale.ROOT) : step.name());
        return out;
    }

    // 단계가 쓰는 칸만 채웠는가 — 다른 종류의 칸은 조용히 무시되지 않게 거절한다.
    private static void only(String at, RecordStep step, String allowed) {
        Set<String> ok = Set.of(allowed.split(" "));
        Map<String, Boolean> set = new LinkedHashMap<>();
        set.put("key", !step.keyOrEmpty().isEmpty());
        set.put("order", !step.orderOrEmpty().isEmpty());
        set.put("name", step.name() != null && !step.name().isBlank() && !ok.contains("name"));
        set.put("group", !step.groupOrEmpty().isEmpty());
        set.put("aggregates", !step.aggregatesOrEmpty().isEmpty());
        set.put("condition", step.condition() != null && !step.condition().isBlank());
        set.put("other", step.other() != null && !step.other().isBlank());
        set.put("join", step.join() != null);
        set.put("fields", !step.fieldsOrEmpty().isEmpty());
        for (Map.Entry<String, Boolean> e : set.entrySet()) {
            if (e.getValue() && !ok.contains(e.getKey())) {
                throw new Refused(at + ": '" + e.getKey() + "' 은(는) 이 종류의 단계가 쓰지 않습니다.");
            }
        }
        if (ok.contains("name") && (step.name() == null || step.name().isBlank())) {
            throw new Refused(at + ": 더할 field 의 이름(name)을 정하세요.");
        }
    }

    private static Stream otherOf(String at, Stream s, RecordStep step, Map<String, Stream> byTable) {
        if (step.other() == null || step.other().isBlank()) throw new Refused(at + ": 읽을 Stream(other)을 정하세요.");
        Stream other = byTable.get(step.other());
        if (other == null) throw new Refused(at + ": 읽을 Stream '" + step.other() + "' 이(가) 이 Pipeline 에 없습니다.");
        if (other == s) throw new Refused(at + ": 자기 Stream 의 레코드를 읽을 수 없습니다.");
        return other;
    }

    private static String fieldName(String at, String name, boolean db) {
        if (name == null || !FIELD_NAME.matcher(name).matches()) {
            throw new Refused(at + ": 더하는 field 의 이름 '" + name + "' 은(는) 영문자·숫자·밑줄이고 영문자나 밑줄로 시작해야 합니다.");
        }
        return db ? name.toLowerCase(Locale.ROOT) : name;
    }

    private static Set<String> paths(String at, String what, String expression, boolean db) {
        if (expression == null || expression.isBlank()) throw new Refused(at + ": " + what + " 의 식이 비었습니다.");
        try {
            return RecordExpression.parse(expression, db, false).paths();
        } catch (RecordExpression.Invalid e) {
            throw new Refused(at + ": " + what + " — " + e.getMessage());
        }
    }

    // 다른 Stream 의 레코드를 읽는 식은 그 Stream 이 싣지 않거나 암호화해 싣는 칸의 field 를 읽지 않는다(DP-I16).
    private static void hiddenOf(String at, Stream other, String path, boolean db) {
        for (Column c : other.columnsOrEmpty()) {
            if (hides(c, path, db)) {
                throw new Refused(at + ": 읽는 field '" + path + "' 은(는) Stream " + other.table()
                        + " 이(가) 싣지 않거나 암호화해 싣는 칸 '" + c.name() + "' 의 field 라 읽을 수 없습니다.");
            }
        }
    }

    // 싣지 않거나 암호화해 싣는 칸이 그 field 를 읽는가 — 경로로 읽든 식으로 읽든 같다.
    private static boolean hides(Column c, String read, boolean db) {
        if (c.handlingOrLoad() == ColumnHandling.LOAD) return false;
        Set<String> guarded = c.computed() ? RecordExpression.parse(c.expression(), db).paths() : Set.of(c.pathOrName());
        return guarded.stream().anyMatch(g -> overlaps(read.toLowerCase(Locale.ROOT), g.toLowerCase(Locale.ROOT)));
    }

    private static boolean overlaps(String read, String guarded) {
        return read.equals(guarded) || read.startsWith(guarded + ".") || guarded.startsWith(read + ".");
    }

    private static String first(String path) {
        int dot = path.indexOf('.');
        return dot < 0 ? path : path.substring(0, dot);
    }

    // 서로의 레코드나 칸을 읽어 고리를 이루면 어느 Stream 도 먼저 받을 수 없다 — 값을 읽는 길까지 합쳐 본다.
    private static void checkCycles(PipelineDefinition def) {
        Map<String, Set<String>> readsFrom = new LinkedHashMap<>();
        boolean steps = false;
        for (Stream s : def.streamsOrEmpty()) {
            for (Slicing slicing : s.valueReads()) {
                if (slicing.valuesFrom() != null && slicing.valuesFrom().stream() != null) {
                    readsFrom.computeIfAbsent(s.table(), k -> new LinkedHashSet<>()).add(slicing.valuesFrom().stream());
                }
            }
            for (RecordStep step : s.recordStepsOrEmpty()) {
                if (step != null && step.readsOther() && step.other() != null) {
                    steps = true;
                    readsFrom.computeIfAbsent(s.table(), k -> new LinkedHashSet<>()).add(step.other());
                }
            }
        }
        if (!steps) return;
        for (String start : readsFrom.keySet()) {
            List<String> chain = ring(start, start, readsFrom, new ArrayList<>(List.of(start)), new HashSet<>());
            if (chain != null) {
                throw new Refused("Stream " + start + ": Stream 이 서로의 레코드나 칸을 읽어 고리를 이룹니다: " + String.join(" → ", chain));
            }
        }
    }

    private static List<String> ring(String start, String at, Map<String, Set<String>> readsFrom, List<String> chain,
                                     Set<String> seen) {
        for (String next : readsFrom.getOrDefault(at, Set.of())) {
            if (next.equals(start)) {
                List<String> out = new ArrayList<>(chain);
                out.add(start);
                return out;
            }
            if (!seen.add(next)) continue;
            chain.add(next);
            List<String> out = ring(start, next, readsFrom, chain, seen);
            if (out != null) return out;
            chain.remove(chain.size() - 1);
        }
        return null;
    }
}
