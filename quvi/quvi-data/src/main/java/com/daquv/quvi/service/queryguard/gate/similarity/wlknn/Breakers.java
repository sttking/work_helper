package com.daquv.quvi.service.queryguard.gate.similarity.wlknn;

import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.exp.Add;
import com.daquv.quvi.sqlast.exp.Anonymous;
import com.daquv.quvi.sqlast.exp.Between;
import com.daquv.quvi.sqlast.exp.Cast;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.DPipe;
import com.daquv.quvi.sqlast.exp.Div;
import com.daquv.quvi.sqlast.exp.IntDiv;
import com.daquv.quvi.sqlast.exp.EQ;
import com.daquv.quvi.sqlast.exp.Except;
import com.daquv.quvi.sqlast.exp.From;
import com.daquv.quvi.sqlast.exp.GT;
import com.daquv.quvi.sqlast.exp.GTE;
import com.daquv.quvi.sqlast.exp.ILike;
import com.daquv.quvi.sqlast.exp.In;
import com.daquv.quvi.sqlast.exp.Intersect;
import com.daquv.quvi.sqlast.exp.Join;
import com.daquv.quvi.sqlast.exp.LT;
import com.daquv.quvi.sqlast.exp.LTE;
import com.daquv.quvi.sqlast.exp.Like;
import com.daquv.quvi.sqlast.exp.Mul;
import com.daquv.quvi.sqlast.exp.NEQ;
import com.daquv.quvi.sqlast.exp.Paren;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.Sub;
import com.daquv.quvi.sqlast.exp.Subquery;
import com.daquv.quvi.sqlast.exp.Table;
import com.daquv.quvi.sqlast.exp.Union;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 한 문장의 <b>위험 서명</b> — 어느 이력이 그 질의에 대해 증언할 자격이 있는지를 가르는 어휘.
 *
 * <p>전부 SQL 텍스트를 읽은 트리만으로 유도한다. 카탈로그도, 실행 계획도, 실행도 없다. 커널은
 * <b>여기 있는 것을 전부 못 본다</b> — 테이블을 갈아 끼우면 지문이 조금 움직이고 {@code +col} 이나
 * 리터럴 편집은 전혀 안 움직인다.
 * 그래서 이 등급들은 유사도를 <b>매길 때</b>가 아니라 증언 자격을 <b>가릴 때</b>만 쓰인다.
 *
 * <p><b>PHYS</b> 는 옵티마이저가 민감한 문법(비교 안에서 컬럼을 감싼 것), <b>STRUCT</b> 는 작업량을
 * 곱하는 구조(상관 서브질의·셀프 조인·비등가 조인·크로스 조인·선행 와일드카드 LIKE·정규식)다.
 */
final class Breakers {

    private Breakers() {
    }

    static final List<String> PHYS = List.of(
            "unary_wrap", "func_wrap_cmp", "func_wrap_xrel", "arith_pred", "cast_pred", "concat_pred");
    static final List<String> STRUCT = List.of(
            "corr", "self_join", "nonequi_join", "cross_join", "like_join", "lead_wildcard", "regex");
    static final Set<String> STRUCT_SET = Set.copyOf(STRUCT);

    /** 위험 서명을 이루는 등급 전부. */
    static final List<String> RISK_KEYS = concat(PHYS, STRUCT);

    /**
     * 빠른 증거를 침묵시키는 등급 — <b>개수로</b> 견준다. 질의가 후보보다 하나라도 더 가지고
     * 있으면 그 후보는 증언하지 못한다(같은 형태를 두 번 감싼 것과 한 번 감싼 것은 다르다).
     */
    static final List<String> VETO_KEYS = concat(PHYS, List.of("corr"));

    /** 같은 목적이되 <b>있고 없음으로</b> 견주는 등급 — 질의에 있고 후보에 아예 없으면 침묵. */
    static final List<String> PRESENCE_VETO_KEYS = List.of("nonequi_join");

    /** 원래 형태의 E-H0 키 — 연속성 관측용이라 서명에는 들어가지 않는다. */
    private static final List<String> EH0_KEYS = List.of(
            "unary_wrap", "func_wrap_cmp", "arith_on_col", "concat_on_col", "corr", "cast_on_col");

    @SafeVarargs
    private static Class<? extends Expression>[] types(Class<? extends Expression>... types) {
        return types;
    }

    private static final Class<? extends Expression>[] PRED_TYPES = types(
            EQ.class, NEQ.class, GT.class, GTE.class, LT.class, LTE.class,
            Like.class, ILike.class, In.class, Between.class);
    private static final Class<? extends Expression>[] INEQ_TYPES =
            types(GT.class, GTE.class, LT.class, LTE.class, NEQ.class);

    /** 단일 실테이블 문장의 모양. 그 밖에는 {@code null}. */
    record Shape(String table, boolean strong, boolean filtered) {
    }

    /**
     * 한 문장의 위험 개수와 모양.
     *
     * @param failure 순회가 터졌으면 그 원인(그때 등급은 전부 0, 모양은 {@code null}). 읽었으면 {@code null}
     */
    record Risk(Map<String, Integer> counts, Shape shape, RuntimeException failure) {

        int of(String key) {
            return SqlFeatures.get(counts, key);
        }
    }

    /**
     * 한 문장의 위험 개수.
     *
     * <p><b>실패해도 값을 낸다</b>: 순회가 터지면 모든 등급이 0 이고 {@link Risk#failure()} 에 원인이
     * 실린다. 등급 0 이 안전한 쪽인 것은 <b>pool 항목</b>뿐이다(빠른 항목은 더 자주 침묵당하고, 느린
     * 항목은 절대 할인되지 않는다). ⚠️ 질의에서는 거꾸로다 — 빈 서명이면 어떤 빠른 후보도 거부권을
     * 맞지 않고 서명 있는 느린 후보는 전부 할인돼 PASS 로 흐른다. 그래서 질의는
     * {@link GateRules#prepareQuery} 가 실패로 올린다.
     */
    static Risk of(Expression tree, SqlFeatures.Features features) {
        Map<String, Integer> counts = zeroed();
        Shape shape = null;
        try {
            Map<String, Integer> queryCounts = features.counts();
            Map<String, Integer> categories = features.cat();
            counts.put("unary_wrap", countUnary(tree));
            int functionWrapped = 0;
            int functionWrappedCrossRelation = 0;
            for (Map.Entry<String, Integer> entry : categories.entrySet()) {
                String key = entry.getKey();
                if (key.startsWith("CMP:") && key.contains("FCOL")) {
                    functionWrapped += entry.getValue();
                    if (key.contains("XREL")) {
                        functionWrappedCrossRelation += entry.getValue();
                    }
                }
            }
            counts.put("func_wrap_cmp", functionWrapped);
            counts.put("func_wrap_xrel", functionWrappedCrossRelation);
            counts.put("arith_on_col", SqlFeatures.get(queryCounts, SqlFeatures.ARITH_ON_COL));
            counts.put("concat_on_col", SqlFeatures.get(queryCounts, SqlFeatures.CONCAT_ON_COL));
            int castOnColumn = 0;
            for (Expression cast : AstWalk.findAll(tree, Cast.class)) {
                if (AstWalk.has(cast, Column.class)) {
                    castOnColumn++;
                }
            }
            counts.put("cast_on_col", castOnColumn);
            counts.putAll(predicateScoped(tree));
            counts.put("corr", SqlFeatures.get(queryCounts, SqlFeatures.NUM_CORRELATED_SUBQUERIES));
            counts.put("cross_join", SqlFeatures.get(queryCounts, SqlFeatures.NUM_CROSS_JOINS));
            counts.put("like_join", SqlFeatures.get(queryCounts, SqlFeatures.NUM_LIKE_JOINS));
            counts.put("lead_wildcard", SqlFeatures.get(queryCounts, SqlFeatures.LEADING_WILDCARD_LIKE));
            counts.put("regex", SqlFeatures.get(queryCounts, SqlFeatures.REGEX));
            counts.put("self_join", selfJoins(tree));
            counts.put("nonequi_join", baseNonEquiJoins(tree));
            shape = shape(tree, features);
        } catch (RuntimeException e) {
            return new Risk(zeroed(), null, e);
        }
        return new Risk(counts, shape, null);
    }

    /** 컬럼을 품은 식에 붙은 단항 {@code +} — {@code +col} · {@code +(col)} · {@code +f(col)}. */
    static int countUnary(Expression tree) {
        int found = 0;
        for (Expression node : AstWalk.all(tree)) {
            if (node.unaryPlus() && AstWalk.has(node, Column.class)) {
                found++;
            }
        }
        return found;
    }

    /** 0 보다 큰 등급의 집합. */
    static Set<String> signature(Risk risk) {
        Set<String> signature = new TreeSet<>();
        for (String key : RISK_KEYS) {
            if (risk.of(key) > 0) {
                signature.add(key);
            }
        }
        return signature;
    }

    /** 질의가 후보에 없는 차단자를 들고 있나 — 있으면 그 후보는 증언하지 못한다. */
    static boolean introduces(Risk query, Risk candidate,
                              List<String> countKeys, List<String> presenceKeys) {
        for (String key : countKeys) {
            if (query.of(key) > candidate.of(key)) {
                return true;
            }
        }
        for (String key : presenceKeys) {
            if (query.of(key) > 0 && candidate.of(key) == 0) {
                return true;
            }
        }
        return false;
    }

    // ── 개별 등급 ─────────────────────────────────────────────────────

    /** 술어나 JOIN ON <b>안에서</b> 컬럼에 걸린 산술·CAST·연결. SELECT 목록의 같은 관용구는 아니다. */
    private static Map<String, Integer> predicateScoped(Expression root) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (Expression node : AstWalk.findAll(root, Add.class, Sub.class, Mul.class, Div.class,
                IntDiv.class, DPipe.class, Cast.class)) {
            if (!AstWalk.has(node, Column.class)) {
                continue;
            }
            boolean inPredicate = false;
            for (Expression ancestor = node.parent(); ancestor != null; ancestor = ancestor.parent()) {
                if (AstWalk.isAny(ancestor, PRED_TYPES) || SqlFeatures.isRegexpLike(ancestor)) {
                    inPredicate = true;
                    break;
                }
                if (ancestor instanceof Select) {
                    break;
                }
            }
            if (!inPredicate) {
                continue;
            }
            if (node instanceof DPipe) {
                if (!(node.parent() instanceof DPipe)) {
                    out.merge("concat_pred", 1, Integer::sum);
                }
            } else if (node instanceof Cast) {
                out.merge("cast_pred", 1, Integer::sum);
            } else {
                out.merge("arith_pred", 1, Integer::sum);
            }
        }
        return out;
    }

    private static int selfJoins(Expression root) {
        int found = 0;
        for (Expression node : AstWalk.findAll(root, Select.class)) {
            Map<String, Integer> perTable = new LinkedHashMap<>();
            for (String table : SqlFeatures.sources((Select) node).values()) {
                if (!"<derived>".equals(table)) {
                    perTable.merge(table, 1, Integer::sum);
                }
            }
            for (int uses : perTable.values()) {
                if (uses >= 2) {
                    found += uses - 1;
                }
            }
        }
        return found;
    }

    /** 실테이블 둘 사이의 조인인데 ON 이 관계를 가로지르는 부등호·{@code <>} 를 들고 있는 것. */
    private static int baseNonEquiJoins(Expression root) {
        int found = 0;
        for (Expression node : AstWalk.findAll(root, Join.class)) {
            Join join = (Join) node;
            Expression on = join.on();
            if (on == null || !(join.target() instanceof Table)) {
                continue;
            }
            Select select = node.findAncestor(Select.class).orElse(null);
            From from = select == null ? null : select.from();
            if (from == null || !(from.node("this") instanceof Table)) {
                continue;
            }
            for (Expression predicate : AstWalk.findAll(on, INEQ_TYPES)) {
                Set<String> qualifiers = new LinkedHashSet<>();
                for (Expression column : AstWalk.findAll(predicate, Column.class)) {
                    String qualifier = ((Column) column).qualifier();
                    qualifiers.add(qualifier == null || qualifier.isEmpty() ? "<u>" : qualifier);
                }
                if (qualifiers.size() > 1) {
                    found++;
                    break;
                }
            }
        }
        return found;
    }

    /**
     * 실테이블 하나짜리 문장의 {@code (테이블, 강한 축약, 기저 필터)}. 조인·집합 연산이 있거나
     * 루트가 아닌 SELECT 가 FROM 의 파생 테이블이 아니면 {@code null}.
     *
     * <p>강한 축약 = GROUP BY · DISTINCT · 윈도우. 기저 필터 = 그 테이블을 직접 읽는 SELECT 에
     * WHERE 가 있음.
     */
    private static Shape shape(Expression root, SqlFeatures.Features features) {
        if (features.tables().size() != 1) {
            return null;
        }
        if (AstWalk.has(root, Join.class)
                || AstWalk.has(root, Union.class, Intersect.class, Except.class)) {
            return null;
        }
        for (Expression node : AstWalk.findAll(root, Select.class)) {
            if (node == root) {
                continue;
            }
            Expression parent = node.parent();
            while (parent instanceof Paren) {
                parent = parent.parent();
            }
            if (!(parent instanceof Subquery && parent.parent() instanceof From)) {
                return null;
            }
        }
        Map<String, Integer> counts = features.counts();
        boolean strong = SqlFeatures.get(counts, SqlFeatures.GROUPBY) > 0
                || SqlFeatures.get(counts, SqlFeatures.DISTINCT) > 0
                || SqlFeatures.get(counts, SqlFeatures.WINDOW) > 0;
        boolean filtered = false;
        for (Expression node : AstWalk.findAll(root, Select.class)) {
            Select select = (Select) node;
            From from = select.from();
            if (from != null && from.node("this") instanceof Table && select.where() != null) {
                filtered = true;
            }
        }
        return new Shape(features.tables().iterator().next(), strong, filtered);
    }

    // ── 잡동사니 ──────────────────────────────────────────────────────

    private static Map<String, Integer> zeroed() {
        Map<String, Integer> counts = new HashMap<>();
        for (String key : concat(RISK_KEYS, EH0_KEYS)) {
            counts.put(key, 0);
        }
        return counts;
    }

    private static List<String> concat(List<String> head, List<String> tail) {
        Set<String> all = new LinkedHashSet<>(head);
        all.addAll(tail);
        return List.copyOf(all);
    }
}
