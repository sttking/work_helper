package com.daquv.quvi.service.eval.canon;

import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.service.eval.spill.Cursor;
import com.daquv.quvi.service.eval.spill.Spools;
import com.daquv.quvi.sqlast.AstNodes;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Between;
import com.daquv.quvi.sqlast.exp.Cast;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.DateStrToDate;
import com.daquv.quvi.sqlast.exp.EQ;
import com.daquv.quvi.sqlast.exp.GT;
import com.daquv.quvi.sqlast.exp.GTE;
import com.daquv.quvi.sqlast.exp.In;
import com.daquv.quvi.sqlast.exp.LT;
import com.daquv.quvi.sqlast.exp.LTE;
import com.daquv.quvi.sqlast.exp.Literal;
import com.daquv.quvi.sqlast.exp.Neg;
import com.daquv.quvi.sqlast.exp.Paren;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.Where;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 같은 컬럼에 선언된 조회 범위 — pred 가 gold 보다 넓게 읽었을 때 pred 결과를 gold 범위로 잘라 준다.
 *
 * <p>범위는 <b>양쪽 SQL 의 WHERE 가 선언한 것</b>만 읽는다. 결과의 값을 보고 범위를 짐작하지 않는다 — 합계행을
 * 라벨로 찾지 않는 것과 같은 이유다. 나머지 구조(FROM·JOIN·CTE)가 같을 것은 요구하지 않는다: 같은 답을
 * 다른 모양으로 쓴 두 SQL 이 범위만 달리 잡는 것이 이 축이고, 자른 결과의 값이 gold 와 같은지는 비교기가 본다.
 *
 * <p><b>계약</b>: 못 읽거나 범위가 하나로 정해지지 않으면 empty 다. 범위 밖 행이 하나도 없어도 empty 다.
 */
public final class RangeShape {

    /**
     * @param pred      pred 결과에서 gold 범위 밖의 행을 뺀 것 — 열과 행 순서는 그대로다
     * @param column    범위가 걸린 컬럼 이름(pred 원문 표기)
     * @param goldRange gold 가 선언한 범위의 원문 표기
     * @param predRange pred 가 선언한 범위의 원문 표기
     * @param dropped   뺀 행 수
     */
    public record Trim(SqlResult pred, String column, String goldRange, String predRange, int dropped) {
    }

    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private RangeShape() {
    }

    public static Optional<Trim> trim(String goldSql, String predSql, Dialect dialect, SqlResult pred) {
        if (pred == null || pred.isEmpty()) return Optional.empty();
        Side g = Side.read(goldSql, dialect);
        Side p = Side.read(predSql, dialect);
        if (g == null || p == null) return Optional.empty();

        String column = null;
        for (String name : g.ranges.keySet()) {
            Range gr = g.ranges.get(name);
            Range pr = p.ranges.get(name);
            if (gr == null || pr == null || Boolean.TRUE.equals(gr.sameAs(pr))) continue;
            if (!Boolean.TRUE.equals(pr.contains(gr))) return Optional.empty();
            // 넓힌 컬럼이 둘이면 어느 축으로 자를지 정해지지 않는다.
            if (column != null) return Optional.empty();
            column = name;
        }
        if (column == null) return Optional.empty();
        if (g.ambiguous.contains(column) || p.ambiguous.contains(column)) return Optional.empty();

        Integer at = p.outputIndex(column, pred.columnCount());
        if (at == null) return Optional.empty();
        Range keep = g.ranges.get(column);
        List<Object[]> kept = Spools.newRows(Spools.scopeOf(pred.rows()));
        try (Cursor<Object[]> c = Cursor.of(pred.rows())) {
            while (c.hasNext()) {
                Object[] row = c.next();
                Val v = Val.ofCell(row[at]);
                Boolean in = v == null ? null : keep.holds(v);
                // 범위 안팎을 가리지 못하는 행이 하나라도 있으면 자르지 않는다 — 자른 결과가 gold 와 같아도 증명이 아니다.
                if (in == null) {
                    Spools.discard(kept);
                    return Optional.empty();
                }
                if (in) kept.add(row);
            }
        }
        int dropped = pred.rowCount() - kept.size();
        if (dropped == 0) {
            Spools.discard(kept);
            return Optional.empty();
        }
        return Optional.of(new Trim(new SqlResult(pred.columns(), kept), p.displayName(column),
                g.displays.get(column), p.displays.get(column), dropped));
    }

    /** 한쪽 SQL 이 컬럼마다 선언한 범위. 키는 접은 컬럼 이름이다. */
    private static final class Side {
        final Map<String, Range> ranges = new LinkedHashMap<>();
        final Map<String, String> displays = new LinkedHashMap<>();
        /** 블록마다 다른 범위를 선언한 컬럼 — 어느 범위가 결과를 정했는지 모른다. */
        final Set<String> ambiguous = new LinkedHashSet<>();
        List<Expression> projections;

        static Side read(String sql, Dialect dialect) {
            PassThrough.Block block = PassThrough.read(sql, dialect).orElse(null);
            if (block == null) return null;
            Expression root = block.select();
            while (root.parent() != null) root = root.parent();
            // 개수 제한은 범위 밖 행이 범위 안 행을 밀어낸다 — 잘라 맞춰도 같은 질문의 답이 아니다.
            for (Expression at = block.select(); at != null; at = at.parent()) {
                if (at instanceof Select s && hasRowLimit(s)) return null;
            }

            Side side = new Side();
            side.projections = block.projections();
            for (Select s : root.findAll(Select.class)) {
                Where where = s.where();
                if (where == null) continue;
                Map<String, List<Expression>> byColumn = new LinkedHashMap<>();
                for (Expression c : FilterShape.conjunctsOf(where.node("this"), dialect).values()) {
                    String name = rangedColumn(c);
                    if (name != null) byColumn.computeIfAbsent(name, k -> new ArrayList<>()).add(c);
                }
                for (Map.Entry<String, List<Expression>> e : byColumn.entrySet()) {
                    side.declare(e.getKey(), Range.of(e.getValue()), e.getValue(), dialect);
                }
            }
            return side;
        }

        private void declare(String column, Range range, List<Expression> conjuncts, Dialect dialect) {
            if (range == null) {
                ambiguous.add(column);
                return;
            }
            Range seen = ranges.get(column);
            if (seen == null) {
                ranges.put(column, range);
                List<String> parts = new ArrayList<>();
                for (Expression c : conjuncts) parts.add(c.sql(dialect));
                displays.put(column, String.join(" AND ", parts));
            } else if (!Boolean.TRUE.equals(seen.sameAs(range))) {
                ambiguous.add(column);
            }
        }

        /** 결과 열 중 그 컬럼을 그대로(별칭·캐스트만 거쳐) 내는 첫 자리. 자리 대응이 깨졌으면 null. */
        Integer outputIndex(String column, int resultWidth) {
            if (projections.size() != resultWidth) return null;
            for (int i = 0; i < projections.size(); i++) {
                Column c = AstNodes.columnOf(projections.get(i));
                if (c != null && fold(c.name()).equals(column)) return i;
            }
            return null;
        }

        String displayName(String column) {
            for (Expression e : projections) {
                Column c = AstNodes.columnOf(e);
                if (c != null && fold(c.name()).equals(column)) return c.name();
            }
            return column;
        }

        private static boolean hasRowLimit(Select s) {
            if (AstNodes.hasRowLimitClause(s)) return true;
            // Oracle 의 `WHERE ROWNUM <= n` 도 개수 제한이다.
            Where where = s.where();
            if (where == null) return false;
            for (Column c : where.findAll(Column.class)) {
                if (c.name() != null && c.name().equalsIgnoreCase("rownum")) return true;
            }
            return false;
        }
    }

    /** 컬럼 하나와 리터럴로만 된 범위 조건이면 그 컬럼의 접은 이름, 아니면 null. */
    private static String rangedColumn(Expression c) {
        Expression e = unparen(c);
        Expression subject;
        if (e instanceof Between || e instanceof In) {
            subject = e.node("this");
        } else if (e instanceof EQ || e instanceof GT || e instanceof GTE || e instanceof LT || e instanceof LTE) {
            subject = Val.of(e.node("expression")) != null ? e.node("this") : e.node("expression");
        } else {
            return null;
        }
        if (!(unparen(subject) instanceof Column col) || col.name() == null) return null;
        // ROWNUM 은 컬럼처럼 읽히지만 행 수 제한이다.
        if (col.name().equalsIgnoreCase("rownum")) return null;
        return Range.of(List.of(c)) == null ? null : fold(col.name());
    }

    private static String fold(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    private static Expression unparen(Expression e) {
        Expression at = e;
        while (at instanceof Paren paren) at = paren.node("this");
        return at;
    }

    /**
     * 범위 — 값의 목록이거나 구간이다. 끝이 없는 구간도 범위다.
     *
     * <p>비교가 셋값이다: {@code null} 은 "가릴 수 없다" 이고, 거짓으로 읽으면 안 된다.
     */
    private record Range(Set<Val> values, Val lower, boolean lowerInclusive, Val upper, boolean upperInclusive) {

        static Range of(List<Expression> conjuncts) {
            Range out = null;
            for (Expression c : conjuncts) {
                Range r = single(unparen(c));
                if (r == null) return null;
                out = out == null ? r : out.intersect(r);
                if (out == null) return null;
            }
            return out;
        }

        private static Range single(Expression e) {
            if (e instanceof Between) {
                Val lo = Val.of(e.node("low"));
                Val hi = Val.of(e.node("high"));
                return lo == null || hi == null ? null : new Range(null, lo, true, hi, true);
            }
            if (e instanceof In) {
                if (e.node("query") != null) return null;
                Set<Val> values = new LinkedHashSet<>();
                for (Expression item : e.list("expressions")) {
                    Val v = Val.of(item);
                    if (v == null) return null;
                    values.add(v);
                }
                return values.isEmpty() ? null : new Range(values, null, false, null, false);
            }
            boolean columnLeft = Val.of(e.node("expression")) != null;
            Val v = Val.of(columnLeft ? e.node("expression") : e.node("this"));
            if (v == null) return null;
            if (e instanceof EQ) return new Range(Set.of(v), null, false, null, false);
            // `2021 <= y` 는 `y >= 2021` 이다 — 리터럴이 왼쪽이면 방향을 뒤집는다.
            boolean greater = (e instanceof GT || e instanceof GTE) == columnLeft;
            boolean inclusive = e instanceof GTE || e instanceof LTE;
            return greater ? new Range(null, v, inclusive, null, false) : new Range(null, null, false, v, inclusive);
        }

        boolean isSet() {
            return values != null;
        }

        /** 같은 블록 안의 두 조건을 AND 로 합친다. 목록과 구간을 섞으면 null. */
        Range intersect(Range o) {
            if (isSet() || o.isSet()) return null;
            Val lo = lower;
            boolean loIn = lowerInclusive;
            if (o.lower != null) {
                Integer c = lo == null ? Integer.valueOf(-1) : Val.compare(lo, o.lower);
                if (c == null) return null;
                if (c < 0 || (c == 0 && !o.lowerInclusive)) {
                    lo = o.lower;
                    loIn = o.lowerInclusive;
                }
            }
            Val hi = upper;
            boolean hiIn = upperInclusive;
            if (o.upper != null) {
                Integer c = hi == null ? Integer.valueOf(1) : Val.compare(hi, o.upper);
                if (c == null) return null;
                if (c > 0 || (c == 0 && !o.upperInclusive)) {
                    hi = o.upper;
                    hiIn = o.upperInclusive;
                }
            }
            return new Range(null, lo, loIn, hi, hiIn);
        }

        Boolean holds(Val v) {
            if (isSet()) {
                for (Val m : values) {
                    Boolean same = Val.same(m, v);
                    if (same == null) return null;
                    if (same) return true;
                }
                return false;
            }
            if (lower != null) {
                Integer c = Val.compare(v, lower);
                if (c == null) return null;
                if (c < 0 || (c == 0 && !lowerInclusive)) return false;
            }
            if (upper != null) {
                Integer c = Val.compare(v, upper);
                if (c == null) return null;
                if (c > 0 || (c == 0 && !upperInclusive)) return false;
            }
            return true;
        }

        /** {@code inner} 의 모든 값이 이 범위 안인가. 구간이 목록 안에 드는지는 가리지 않는다(null). */
        Boolean contains(Range inner) {
            if (inner.isSet()) {
                for (Val v : inner.values) {
                    Boolean in = holds(v);
                    if (!Boolean.TRUE.equals(in)) return in;
                }
                return true;
            }
            if (isSet()) return null;
            if (lower != null) {
                if (inner.lower == null) return false;
                Integer c = Val.compare(lower, inner.lower);
                if (c == null) return null;
                if (c > 0 || (c == 0 && !lowerInclusive && inner.lowerInclusive)) return false;
            }
            if (upper != null) {
                if (inner.upper == null) return false;
                Integer c = Val.compare(upper, inner.upper);
                if (c == null) return null;
                if (c < 0 || (c == 0 && !upperInclusive && inner.upperInclusive)) return false;
            }
            return true;
        }

        Boolean sameAs(Range o) {
            Boolean a = contains(o);
            Boolean b = o.contains(this);
            if (a == null || b == null) return null;
            return a && b;
        }
    }

    /** 리터럴 하나 또는 결과 칸 하나. {@code string} 이면 DB 도 문자열로 견준다. */
    private record Val(String text, boolean string) {

        static Val of(Expression e) {
            Expression at = unparen(e);
            if (at instanceof Literal lit) return new Val(lit.value(), lit.isString());
            if (at instanceof Neg neg && unparen(neg.node("this")) instanceof Literal lit && !lit.isString()) {
                return new Val("-" + lit.value(), false);
            }
            // `DATE '2024-01-01'` — 방언에 따라 캐스트나 제 node 로 읽힌다.
            if ((at instanceof Cast || at instanceof DateStrToDate)
                    && unparen(at.node("this")) instanceof Literal lit && lit.isString()) {
                return new Val(lit.value(), true);
            }
            return null;
        }

        static Val ofCell(Object cell) {
            if (cell == null) return null;
            if (cell instanceof BigDecimal d) return new Val(d.toPlainString(), false);
            if (cell instanceof Double || cell instanceof Float) {
                return new Val(BigDecimal.valueOf(((Number) cell).doubleValue()).toPlainString(), false);
            }
            if (cell instanceof Number n) return new Val(n.toString(), false);
            if (cell instanceof CharSequence s) return new Val(s.toString(), true);
            if (cell instanceof Date || cell instanceof LocalDate) return new Val(cell.toString(), true);
            LocalDateTime t = cell instanceof Timestamp ts ? ts.toLocalDateTime()
                    : cell instanceof LocalDateTime ldt ? ldt : null;
            if (t == null) return null;
            // 자정이면 날짜 리터럴과 같은 모양으로 견준다 — DB 도 `ts <= '2024-06-30'` 을 그 자정으로 읽는다.
            if (t.toLocalTime().equals(LocalTime.MIDNIGHT)) return new Val(t.toLocalDate().toString(), true);
            return t.getNano() == 0 ? new Val(t.format(DATE_TIME), true) : null;
        }

        /**
         * 숫자가 끼면 숫자로, 둘 다 문자열이면 글자 모양(숫자 자리·구분자)이 같을 때만 사전순으로 견준다.
         * 모양이 다르면 null — {@code '2024-01-01'} 과 {@code '20240101'} 은 사전순이 날짜순이 아니다.
         */
        static Integer compare(Val a, Val b) {
            if (!a.string || !b.string) {
                BigDecimal x = number(a.text);
                BigDecimal y = number(b.text);
                return x == null || y == null ? null : Integer.valueOf(x.compareTo(y));
            }
            if (!shape(a.text).equals(shape(b.text))) return null;
            return Integer.signum(a.text.compareTo(b.text));
        }

        /** 목록의 원소인가 — 순서가 아니라 같음을 묻는다. 두 문자열은 모양이 달라도 가릴 수 있다. */
        static Boolean same(Val a, Val b) {
            if (a.string && b.string) return a.text.equals(b.text);
            Integer c = compare(a, b);
            return c == null ? null : c == 0;
        }

        private static BigDecimal number(String s) {
            try {
                return new BigDecimal(s.trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }

        private static String shape(String s) {
            StringBuilder out = new StringBuilder(s.length());
            for (int i = 0; i < s.length(); i++) {
                char ch = s.charAt(i);
                out.append(Character.isDigit(ch) ? '9' : ch);
            }
            return out.toString();
        }
    }
}
