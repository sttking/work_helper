package com.daquv.quvi.service.sql.access;

import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.FunctionCatalog;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.Except;
import com.daquv.quvi.sqlast.exp.Is;
import com.daquv.quvi.sqlast.exp.Join;
import com.daquv.quvi.sqlast.exp.Not;
import com.daquv.quvi.sqlast.exp.Null;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.Table;
import com.daquv.quvi.sqlast.exp.Where;
import com.daquv.quvi.sqlast.exp.Window;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 셰이핑된 source 가 <b>결과의 의미를 뒤집는 자리</b>에 있는지 — 부정 문맥·집합 차집합·anti-join
 * 관용구·집계.
 *
 * <p>좁아지는 것 자체는 정상이다(볼 수 있는 행만 존재한다). 여기서 세는 것은 좁아짐이 "덜 나온다"가
 * 아니라 <b>"다르게 나온다"</b>로 바뀌는 자리다 — 권한 밖 행이 {@code NOT IN} 에서 "해당 없음"으로
 * 분류되고, 집계 분모가 가시 행으로 좁혀진다.
 *
 * <p>판정 재료는 셰이핑이 이미 파싱해 둔 트리 하나다 — 추가 파싱도, 쿼리 재실행도 없다.
 *
 * <p><b>SQL 밖 계산은 보이지 않는다</b>: 답변 단계가 결과표를 받아 비중을 계산하면 그 나눗셈은 이
 * 트리에 없어 {@link #AGGREGATE} 가 붙지 않는다.
 */
final class AccessDistortion {

    /** 셰이핑된 source 가 {@code NOT ...} 아래 있다 — 권한 밖 행이 "해당 없음"이 된다. */
    static final String NEGATION = "negation";

    /** {@code EXCEPT} 피연산자 — 가려진 행이 빠지지 않아 결과에 남는다(우변) / 사라진다(좌변). */
    static final String SET_DIFFERENCE = "set_difference";

    /** {@code LEFT JOIN … WHERE t.col IS NULL} — 부정을 조인으로 쓴 관용구. */
    static final String ANTI_JOIN = "anti_join";

    /** 집계·윈도우 아래 — 분모·비중·순위가 가시 행 기준이 된다. */
    static final String AGGREGATE = "aggregate";

    private AccessDistortion() {
    }

    static Set<String> detect(Collection<Table> shapedTables) {
        Set<String> found = new LinkedHashSet<>();
        for (Table table : shapedTables) {
            if (table.findAncestor(Not.class).isPresent()) {
                found.add(NEGATION);
            }
            if (table.findAncestor(Except.class).isPresent()) {
                found.add(SET_DIFFERENCE);
            }
            if (antiJoined(table)) {
                found.add(ANTI_JOIN);
            }
            if (aggregated(table)) {
                found.add(AGGREGATE);
            }
        }
        return found;
    }

    /**
     * 이 source 가 null 보충 측으로 조인돼 있고, 같은 SELECT 의 WHERE 가 그 이름으로
     * {@code IS NULL} 을 건다.
     *
     * <p>RIGHT 는 보지 않는다 — 그 경우 조인 대상은 보존 측이라 {@code t.col IS NULL} 이 관용구가
     * 아니다. {@code IS NOT NULL} 은 파서가 {@code Not(Is)} 로 싸므로 부모로 걸러낸다.
     */
    private static boolean antiJoined(Table table) {
        Join join = table.findAncestor(Join.class).orElse(null);
        if (join == null) {
            return false;
        }
        String side = join.string("side");
        if (side == null) {
            return false;
        }
        String upper = side.toUpperCase(Locale.ROOT);
        if (!"LEFT".equals(upper) && !"FULL".equals(upper)) {
            return false;
        }
        // ON 절 안의 참조는 조인 대상이 아니다.
        if (!isUnder(join.target(), table)) {
            return false;
        }
        Select select = table.findAncestor(Select.class).orElse(null);
        Where where = select == null ? null : select.where();
        if (where == null) {
            return false;
        }
        String qualifier = table.aliasOrName();
        if (qualifier == null) {
            return false;
        }
        for (Is is : where.findAll(Is.class)) {
            if (is.parent() instanceof Not || !(is.node("expression") instanceof Null)) {
                continue;
            }
            if (is.node("this") instanceof Column column
                    && qualifier.equalsIgnoreCase(column.qualifier())) {
                return true;
            }
        }
        return false;
    }

    /** 이 source 를 감싼 SELECT 부터 바깥으로 — 어느 층에서든 집계로 접히면 참. */
    private static boolean aggregated(Table table) {
        for (Select at = table.findAncestor(Select.class).orElse(null); at != null;
                at = at.findAncestor(Select.class).orElse(null)) {
            if (aggregatesAtLevel(at)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 그 SELECT <b>자신의</b> 집계만 본다. 중첩 SELECT 의 집계는 그 층의 몫이라 여기서 세면
     * 무관한 스칼라 서브쿼리의 {@code COUNT} 가 바깥 층을 집계로 만든다.
     */
    private static boolean aggregatesAtLevel(Select select) {
        if (select.node("group") != null || select.node("qualify") != null) {
            return true;
        }
        for (Expression child : select.children()) {
            if (scan(child)) {
                return true;
            }
        }
        return false;
    }

    private static boolean scan(Expression node) {
        if (node instanceof Select) {
            return false;
        }
        if (FunctionCatalog.isAggregate(node) || node instanceof Window) {
            return true;
        }
        for (Expression child : node.children()) {
            if (scan(child)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isUnder(Expression root, Expression node) {
        if (root == null) {
            return false;
        }
        for (Expression at = node; at != null; at = at.parent()) {
            if (at == root) {
                return true;
            }
        }
        return false;
    }
}
