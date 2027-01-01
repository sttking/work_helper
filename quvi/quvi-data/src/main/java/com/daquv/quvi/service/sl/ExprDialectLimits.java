package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.SlExprWrapper;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Add;
import com.daquv.quvi.sqlast.exp.Anonymous;
import com.daquv.quvi.sqlast.exp.Case;
import com.daquv.quvi.sqlast.exp.Cast;
import com.daquv.quvi.sqlast.exp.Concat;
import com.daquv.quvi.sqlast.exp.DPipe;
import com.daquv.quvi.sqlast.exp.Div;
import com.daquv.quvi.sqlast.exp.Func;
import com.daquv.quvi.sqlast.exp.If;
import com.daquv.quvi.sqlast.exp.Join;
import com.daquv.quvi.sqlast.exp.Mod;
import com.daquv.quvi.sqlast.exp.Mul;
import com.daquv.quvi.sqlast.exp.Sub;
import com.daquv.quvi.sqlast.exp.TryCast;
import com.daquv.quvi.sqlast.exp.Window;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 저장하는 Join·Expression 조각이 그 방언에서 돌 수 있는가 — 문법은 읽혀도 그 DBMS 에 없는 것(SOQL 의 JOIN·사칙연산·CASE·
 * 대부분의 함수)은 실행에서야 거절되므로 저장할 때 막는다. 문장은 agent 가 그대로 붙여 쓰므로 거절의 비용을 질문한 사람이 아니라
 * 저장한 사람이 지게 한다.
 */
final class ExprDialectLimits {

    private static final Pattern CASE_WORD = Pattern.compile("(?i)\\bCASE\\b");

    private ExprDialectLimits() {
    }

    /** 읽은 조각을 그것이 짚은 소스의 방언으로 판정한다 — 그 방언으로 읽히지 않아 다른 방언으로 읽은 조각은 읽히는지부터 본다. */
    static String problem(String expr, ExprDialect.Read read, boolean join) {
        Dialect source = Dialect.of(read.sourceDialect());
        String limit = problem(expr, source, join);
        if (limit != null || read.sourceDialect().equals(read.dialect())) {
            return limit;
        }
        try {
            parse(expr, source, join);
            return null;
        } catch (RuntimeException e) {
            return unreadable(source.token().toUpperCase(Locale.ROOT), e);
        }
    }

    /** 돌 수 없는 까닭 한 문장, 돌 수 있으면 {@code null}. 읽을 수 없는 조각은 파싱 단계가 따로 거절하므로 여기서는 {@code null} 이다. */
    static String problem(String expr, Dialect dialect, boolean join) {
        String name = dialect.token().toUpperCase(Locale.ROOT);
        if (join && !dialect.supportsJoins()) {
            return name + " 에는 JOIN 이 없어 Join 을 저장할 수 없습니다 — 부모 객체의 field 는 관계 경로(Account.Name)로 읽고,"
                    + " 그 관계는 lookup field 의 설명에 보입니다.";
        }
        if (dialect.arithmetic() && dialect.knownFunctions().isEmpty()) {
            return null;
        }
        Expression parsed;
        try {
            parsed = parse(expr, dialect, join);
        } catch (RuntimeException e) {
            // SOQL 은 CASE 를 낱말로도 받지 않아 CASE 식은 읽히지조차 않는다 — 무엇이 없는지 말한다.
            if (CASE_WORD.matcher(expr).find()) {
                return unknown(dialect, name, "CASE");
            }
            return unreadable(name, e);
        }
        for (Expression node : parsed.walk()) {
            if (!dialect.arithmetic() && (node instanceof Add || node instanceof Sub || node instanceof Mul
                    || node instanceof Div || node instanceof Mod || node instanceof DPipe || node instanceof Concat)) {
                return name + " 에는 사칙연산·문자열 잇기가 없습니다 — 계산은 federation 조립 SQL 이나 결과에서 합니다. "
                        + takes(dialect, name);
            }
            if (node instanceof Case || node instanceof If) {
                return unknown(dialect, name, "CASE");
            }
            if (node instanceof Cast || node instanceof TryCast) {
                return unknown(dialect, name, "CAST");
            }
            if (node instanceof Window) {
                return unknown(dialect, name, "OVER (창 함수)");
            }
            if (node instanceof Func function && !dialect.knownFunctions().isEmpty()) {
                String called = function instanceof Anonymous anonymous ? anonymous.string("this") : function.kind();
                if (called != null && !dialect.knownFunctions().contains(called.toUpperCase(Locale.ROOT))) {
                    return unknown(dialect, name, called.toUpperCase(Locale.ROOT) + "()");
                }
            }
            if (node instanceof Join && !dialect.supportsJoins()) {
                return name + " 에는 JOIN 이 없습니다.";
            }
        }
        return null;
    }

    private static Expression parse(String expr, Dialect dialect, boolean join) {
        return SqlAst.parseOne(join ? SlExprWrapper.wrapJoin(expr) : SlExprWrapper.wrapExpression(expr), dialect);
    }

    private static String unreadable(String name, RuntimeException e) {
        return name + " 로 읽을 수 없습니다 — " + e.getMessage();
    }

    private static String unknown(Dialect dialect, String name, String what) {
        return name + " 에는 " + what + " 이 없습니다 — " + takes(dialect, name);
    }

    private static String takes(Dialect dialect, String name) {
        return name + " 이 받는 함수는 "
                + String.join(", ", dialect.knownFunctions().stream().sorted().toList()) + " 뿐입니다.";
    }
}
