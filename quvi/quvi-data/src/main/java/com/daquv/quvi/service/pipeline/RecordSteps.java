package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition.NamedExpression;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.OrderItem;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.RecordStep;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.StepAggregate;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.StepFunction;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.JoinKind;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Stream 이 한 번 받은 레코드 전부에 레코드 간 변환 단계를 차례로 건다(DP-I31) — 대상 DB 가 아니라 quvi-data 가 평가해 dialect 와 무관하게
 * 같은 레코드가 나온다. 입력 순서가 같으면 결과가 같다: 순서가 같은 두 레코드는 받은 순서를 지킨다.
 *
 * <p>단계가 평가할 수 없는 레코드는 그 레코드만 격리 대상으로 빼고 나머지로 계속한다.
 */
final class RecordSteps {

    /** JOIN 이 견줄 짝의 수 상한 — 같음 조건이 없는 조인이 끝없이 도는 것을 막는다. */
    static final long MAX_PAIRS = 200_000_000L;

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    /** 다른 Stream 이 자기 단계를 거쳐 남긴 레코드. */
    interface Others {
        List<StepRow> records(String table);
    }

    record Quarantined(StepRow row, String step, String reason) {
    }

    /** {@code leftOut} 은 단계가 빼서 센 레코드 수(DP-I31)다. */
    record Outcome(List<StepRow> rows, List<Quarantined> bad, long leftOut) {
    }

    private record Keyed(StepRow row, Object[] key, Object[] order) {
    }

    private final List<RecordStep> steps;
    private final boolean blankAsNull;
    private final long maxRows;
    private final Function<String, RecordExpression> parser;
    private final Map<String, RecordExpression> parsed = new HashMap<>();

    RecordSteps(List<RecordStep> steps, boolean dbRows, boolean blankAsNull, long maxRows) {
        this.steps = steps;
        this.blankAsNull = blankAsNull;
        this.maxRows = maxRows;
        this.parser = text -> RecordExpression.parse(text, dbRows, false);
    }

    private RecordExpression expr(String text) {
        return parsed.computeIfAbsent(text, parser);
    }

    Outcome apply(List<StepRow> input, Others others) {
        List<StepRow> rows = input;
        List<Quarantined> bad = new ArrayList<>();
        long[] left = {0};
        for (int i = 0; i < steps.size(); i++) {
            RecordStep step = steps.get(i);
            String label = "단계 " + (i + 1) + "(" + step.kind() + ")";
            rows = switch (step.kind()) {
                case LATEST_PER_KEY -> latest(step, rows, label, bad, left);
                case NUMBER_WITHIN_KEY -> number(step, rows, label, bad);
                case GROUP -> group(step, rows, label, bad);
                case KEEP_KEYS_WHERE -> keep(step, rows, label, bad, left);
                case JOIN -> join(step, rows, others.records(step.other()), label, bad, left);
                case UNION -> union(step, rows, others.records(step.other()), label);
            };
            if (rows.size() > maxRows) {
                throw new PipelineRunFailure("레코드 간 변환 " + label + " 이(가) 낸 레코드가 Stream 하나의 상한(" + maxRows
                        + "건)을 넘어 일부만 싣지 않고 실패로 끝냅니다.");
            }
        }
        return new Outcome(rows, bad, left[0]);
    }

    // ===== 키와 순서 =====

    private List<Keyed> keyed(RecordStep step, List<StepRow> rows, String label, List<Quarantined> bad) {
        List<RecordExpression> keys = step.keyOrEmpty().stream().map(this::expr).toList();
        List<OrderItem> order = step.orderOrEmpty();
        List<RecordExpression> orders = order.stream().map(o -> expr(o.expression())).toList();
        List<Keyed> out = new ArrayList<>(rows.size());
        for (StepRow r : rows) {
            try {
                Object[] k = new Object[keys.size()];
                for (int i = 0; i < k.length; i++) k[i] = keys.get(i).scalar(r.node(), blankAsNull);
                Object[] o = new Object[orders.size()];
                for (int i = 0; i < o.length; i++) o[i] = orders.get(i).scalar(r.node(), blankAsNull);
                out.add(new Keyed(r, k, o));
            } catch (RecordExpression.Unevaluable e) {
                bad.add(new Quarantined(r, label, e.getMessage()));
            }
        }
        return out;
    }

    // 같은 key 는 같은 종류의 같은 값이다 — 수는 수끼리, 글은 글자 그대로. NULL 끼리는 한 key 다(SQL 의 GROUP BY 처럼).
    private static List<Object> canon(Object[] key) {
        List<Object> out = new ArrayList<>(key.length);
        for (Object v : key) {
            out.add(v instanceof BigDecimal d ? "N" + d.stripTrailingZeros().toPlainString()
                    : v == null ? null : v.getClass().getSimpleName().charAt(0) + String.valueOf(v));
        }
        return out;
    }

    private Comparator<Keyed> byOrder(RecordStep step) {
        List<OrderItem> order = step.orderOrEmpty();
        return (a, b) -> {
            for (int i = 0; i < order.size(); i++) {
                Object x = a.order()[i];
                Object y = b.order()[i];
                if (x == null && y == null) continue;
                if (x == null) return 1;
                if (y == null) return -1;
                int c = RecordExpression.ordered(x, y);
                if (c != 0) return order.get(i).isDescending() ? -c : c;
            }
            return 0;
        };
    }

    private static Map<List<Object>, List<Keyed>> groups(List<Keyed> rows) {
        Map<List<Object>, List<Keyed>> out = new LinkedHashMap<>();
        for (Keyed k : rows) out.computeIfAbsent(canon(k.key()), x -> new ArrayList<>()).add(k);
        return out;
    }

    // 순서에서 맨 앞 — 같은 것이 여럿이면 받은 순서의 앞.
    private static Keyed first(List<Keyed> group, Comparator<Keyed> by) {
        Keyed best = group.get(0);
        for (int i = 1; i < group.size(); i++) {
            if (by.compare(group.get(i), best) < 0) best = group.get(i);
        }
        return best;
    }

    // ===== 단계 =====

    private List<StepRow> latest(RecordStep step, List<StepRow> rows, String label, List<Quarantined> bad, long[] left) {
        List<Keyed> keyed = keyed(step, rows, label, bad);
        Comparator<Keyed> by = byOrder(step);
        Map<StepRow, Boolean> kept = new IdentityHashMap<>();
        for (List<Keyed> g : groups(keyed).values()) kept.put(first(g, by).row(), Boolean.TRUE);
        List<StepRow> out = new ArrayList<>();
        for (Keyed k : keyed) {
            if (kept.containsKey(k.row())) out.add(k.row());
            else left[0]++;
        }
        return out;
    }

    private List<StepRow> number(RecordStep step, List<StepRow> rows, String label, List<Quarantined> bad) {
        List<Keyed> keyed = keyed(step, rows, label, bad);
        Comparator<Keyed> by = byOrder(step);
        Map<StepRow, Integer> position = new IdentityHashMap<>();
        for (List<Keyed> g : groups(keyed).values()) {
            List<Keyed> sorted = new ArrayList<>(g);
            sorted.sort(by);
            for (int i = 0; i < sorted.size(); i++) position.put(sorted.get(i).row(), i + 1);
        }
        List<StepRow> out = new ArrayList<>();
        for (Keyed k : keyed) {
            ObjectNode copy = objectCopy(k.row(), label, bad);
            if (copy == null) continue;
            copy.put(step.name(), position.get(k.row()));
            out.add(k.row().withNode(copy));
        }
        return out;
    }

    private List<StepRow> group(RecordStep step, List<StepRow> rows, String label, List<Quarantined> bad) {
        List<NamedExpression> keys = step.groupOrEmpty();
        List<StepAggregate> aggregates = step.aggregatesOrEmpty();
        Map<List<Object>, Object[]> firstKey = new LinkedHashMap<>();
        Map<List<Object>, List<Object[]>> values = new LinkedHashMap<>();
        Map<List<Object>, StepRow> firstRow = new HashMap<>();
        for (StepRow r : rows) {
            try {
                Object[] key = new Object[keys.size()];
                for (int i = 0; i < key.length; i++) key[i] = expr(keys.get(i).expression()).scalar(r.node(), blankAsNull);
                Object[] v = new Object[aggregates.size()];
                for (int i = 0; i < v.length; i++) {
                    StepAggregate a = aggregates.get(i);
                    if (a.expression() == null || a.expression().isBlank()) continue;
                    v[i] = expr(a.expression()).scalar(r.node(), blankAsNull);
                    if (a.function() == StepFunction.SUM || a.function() == StepFunction.AVG) {
                        if (v[i] != null) RecordExpression.numberOf(v[i]);
                    }
                }
                List<Object> c = canon(key);
                firstKey.putIfAbsent(c, key);
                firstRow.putIfAbsent(c, r);
                values.computeIfAbsent(c, x -> new ArrayList<>()).add(v);
            } catch (RecordExpression.Unevaluable e) {
                bad.add(new Quarantined(r, label, e.getMessage()));
            }
        }
        List<StepRow> out = new ArrayList<>();
        for (Map.Entry<List<Object>, Object[]> e : firstKey.entrySet()) {
            ObjectNode node = NODES.objectNode();
            for (int i = 0; i < keys.size(); i++) node.set(keys.get(i).name(), RecordExpression.nodeOf(e.getValue()[i]));
            List<Object[]> group = values.get(e.getKey());
            for (int i = 0; i < aggregates.size(); i++) {
                StepAggregate a = aggregates.get(i);
                final int at = i;
                node.set(a.name(), RecordExpression.nodeOf(aggregate(a, group.stream().map(v -> v[at]).toList(),
                        group.size())));
            }
            StepRow first = firstRow.get(e.getKey());
            out.add(new StepRow(node, first.values(), first.page(), first.no()));
        }
        return out;
    }

    private static Object aggregate(StepAggregate a, List<Object> values, int rows) {
        boolean star = a.expression() == null || a.expression().isBlank();
        List<Object> present = values.stream().filter(v -> v != null).toList();
        if (a.function() == StepFunction.COUNT) return BigDecimal.valueOf(star ? rows : present.size());
        if (present.isEmpty()) return null;
        if (a.function() == StepFunction.MIN || a.function() == StepFunction.MAX) {
            Object best = present.get(0);
            for (Object v : present) {
                int c = RecordExpression.ordered(v, best);
                if (a.function() == StepFunction.MIN ? c < 0 : c > 0) best = v;
            }
            return best;
        }
        BigDecimal sum = BigDecimal.ZERO;
        for (Object v : present) sum = sum.add(RecordExpression.numberOf(v));
        return a.function() == StepFunction.SUM ? sum : RecordExpression.quotient(sum, BigDecimal.valueOf(present.size()));
    }

    private List<StepRow> keep(RecordStep step, List<StepRow> rows, String label, List<Quarantined> bad, long[] left) {
        List<Keyed> keyed = keyed(step, rows, label, bad);
        Comparator<Keyed> by = byOrder(step);
        RecordExpression condition = expr(step.condition());
        Map<StepRow, Boolean> kept = new IdentityHashMap<>();
        for (List<Keyed> g : groups(keyed).values()) {
            Keyed best = first(g, by);
            try {
                if (condition.holds(best.row().node(), blankAsNull)) g.forEach(k -> kept.put(k.row(), Boolean.TRUE));
            } catch (RecordExpression.Unevaluable e) {
                bad.add(new Quarantined(best.row(), label, e.getMessage()));
                // 평가하지 못한 레코드로 키의 나머지를 싣는지 알 수 없다 — 그 키는 싣지 않고 센다.
                left[0] += g.size() - 1;
                g.forEach(k -> kept.put(k.row(), null));
            }
        }
        List<StepRow> out = new ArrayList<>();
        for (Keyed k : keyed) {
            Boolean in = kept.get(k.row());
            if (Boolean.TRUE.equals(in)) out.add(k.row());
            else if (!kept.containsKey(k.row())) left[0]++;
        }
        return out;
    }

    private List<StepRow> union(RecordStep step, List<StepRow> rows, List<StepRow> other, String label) {
        List<StepRow> out = new ArrayList<>(rows.size() + other.size());
        out.addAll(rows);
        out.addAll(other);
        return out;
    }

    private List<StepRow> join(RecordStep step, List<StepRow> rows, List<StepRow> other, String label,
                               List<Quarantined> bad, long[] left) {
        RecordExpression condition = expr(step.condition());
        List<RecordExpression[]> equal = condition.equalities("this", "other");
        Map<List<String>, List<StepRow>> index = null;
        if (!equal.isEmpty()) {
            index = new HashMap<>();
            for (StepRow o : other) {
                try {
                    List<String> k = bucketKey(equal, 1, wrap(null, o));
                    if (k != null) index.computeIfAbsent(k, x -> new ArrayList<>()).add(o);
                } catch (RecordExpression.Unevaluable e) {
                    // 짝 후보로 모으지 못한 레코드 — 이 레코드로 만나는 짝은 없다.
                }
            }
        } else if ((long) rows.size() * other.size() > MAX_PAIRS) {
            throw new PipelineRunFailure("레코드 간 변환 " + label + " 의 조인이 견줄 짝 " + (long) rows.size() * other.size()
                    + "개가 상한(" + MAX_PAIRS + "개)을 넘습니다 — 조건에 A = B 꼴의 같음을 더해 짝을 줄입니다.");
        }
        List<NamedExpression> fields = step.fieldsOrEmpty();
        List<StepRow> out = new ArrayList<>();
        for (StepRow l : rows) {
            try {
                List<StepRow> candidates = other;
                if (index != null) {
                    List<String> k = bucketKey(equal, 0, wrap(l, null));
                    candidates = k == null ? List.of() : index.getOrDefault(k, List.of());
                }
                // 뒤 짝을 평가하지 못하면 이 레코드는 격리된다 — 앞서 만난 짝이 실리지 않게 다 평가한 뒤에만 결과에 더한다.
                List<StepRow> matches = new ArrayList<>();
                for (StepRow o : candidates) {
                    ObjectNode both = wrap(l, o);
                    if (!condition.holds(both, blankAsNull)) continue;
                    matches.add(l.withNode(added(l, fields, both)));
                    if (out.size() + matches.size() > maxRows) {
                        throw new PipelineRunFailure("레코드 간 변환 " + label + " 이(가) 낸 레코드가 Stream 하나의 상한(" + maxRows
                                + "건)을 넘어 일부만 싣지 않고 실패로 끝냅니다.");
                    }
                }
                out.addAll(matches);
                if (matches.isEmpty()) {
                    if (step.joinOrInner() == JoinKind.LEFT) {
                        ObjectNode none = wrap(l, null);
                        out.add(l.withNode(added(l, fields, none)));
                    } else {
                        left[0]++;
                    }
                }
            } catch (RecordExpression.Unevaluable e) {
                bad.add(new Quarantined(l, label, e.getMessage()));
            }
        }
        return out;
    }

    // 왼쪽 레코드에 other 의 field 를 더한 복사. other 가 없으면(left join 의 짝 없음) other 의 경로는 모두 없는 값이다.
    private JsonNode added(StepRow l, List<NamedExpression> fields, ObjectNode both) {
        JsonNode base = l.node();
        if (!(base instanceof ObjectNode)) throw new RecordExpression.Unevaluable("레코드가 객체가 아닙니다");
        ObjectNode copy = ((ObjectNode) base).deepCopy();
        for (NamedExpression f : fields) {
            JsonNode v = expr(f.expression()).value(both, blankAsNull);
            copy.set(f.name(), v == null ? NullNode.getInstance() : v);
        }
        return copy;
    }

    private static ObjectNode wrap(StepRow l, StepRow o) {
        ObjectNode both = NODES.objectNode();
        if (l != null) both.set("this", l.node());
        if (o != null) both.set("other", o.node());
        return both;
    }

    // 같음 조건의 한쪽 값들을 모은 글 — 어느 한 값이 NULL 이면 그 레코드는 어느 짝과도 같지 않아 null.
    private List<String> bucketKey(List<RecordExpression[]> equal, int side, ObjectNode both) {
        List<String> out = new ArrayList<>(equal.size());
        for (RecordExpression[] pair : equal) {
            String b = RecordExpression.bucket(pair[side].scalar(both, blankAsNull));
            if (b == null) return null;
            out.add(b);
        }
        return out;
    }

    private ObjectNode objectCopy(StepRow r, String label, List<Quarantined> bad) {
        if (r.node() instanceof ObjectNode o) return o.deepCopy();
        bad.add(new Quarantined(r, label, "레코드가 객체가 아닙니다"));
        return null;
    }
}
