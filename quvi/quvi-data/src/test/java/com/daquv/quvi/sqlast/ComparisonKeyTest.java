package com.daquv.quvi.sqlast;

import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Select;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 두 식이 같은 것을 가리키는가를 묻는 키는 컬럼의 한정자·인용하지 않은 식별자의
 *          대소문자·공백만 접고 그 밖은 접지 않는다. 특히 문자열 리터럴과 인용 식별자는 손대지 않는다 —
 *          접으면 다른 값·다른 컬럼이 같은 것으로 읽힌다.
 *          (CLAUDE.md `Testing > Test purpose` — invariant)
 */
class ComparisonKeyTest {

    private static final Dialect PG = Dialect.of("postgres");

    /** 첫 투영의 키 — 별칭은 벗기고 식만 본다. */
    private static String key(String projection) {
        Expression parsed = SqlAst.parseOne("SELECT " + projection + " FROM t", PG);
        Expression e = ((Select) parsed).projections().get(0);
        Expression inner = e instanceof com.daquv.quvi.sqlast.exp.Alias alias ? alias.node("this") : e;
        return ComparisonKey.of(inner, PG);
    }

    @Test
    void asciiQualifierIsFolded() {
        assertThat(key("t.amt")).isEqualTo(key("amt"));
        assertThat(key("s.t.amt")).isEqualTo(key("amt"));
    }

    @Test
    void nonAsciiQualifierIsFoldedToo() {
        assertThat(key("전표.금액")).isEqualTo(key("금액"));
        assertThat(key("SUM(전표.금액)")).isEqualTo(key("SUM(금액)"));
    }

    @Test
    void quotedQualifierIsFoldedToo() {
        assertThat(key("\"My Table\".amt")).isEqualTo(key("amt"));
    }

    @Test
    void whitespaceAndNewlinesDoNotMatter() {
        assertThat(key("SUM(  amt\n  *  rate )")).isEqualTo(key("SUM(amt*rate)"));
    }

    @Test
    void unquotedIdentifierCaseDoesNotMatter() {
        assertThat(key("SUM(AmT)")).isEqualTo(key("SUM(amt)"));
    }

    @Test
    void quotedIdentifierCaseDoesMatter() {
        assertThat(key("\"Amt\"")).isNotEqualTo(key("\"amt\""));
    }

    @Test
    void quotedAndUnquotedMeetAfterFolding() {
        // postgres 는 인용하지 않은 식별자를 소문자로 접는다 — "amt" 와 AMT 는 같은 컬럼이다.
        assertThat(key("AMT")).isEqualTo(key("\"amt\""));
    }

    @Test
    void stringLiteralWhitespaceIsNotStripped() {
        assertThat(key("'매출 원가'")).isNotEqualTo(key("'매출원가'"));
    }

    @Test
    void stringLiteralCaseIsNotFolded() {
        assertThat(key("'Seoul'")).isNotEqualTo(key("'seoul'"));
    }

    @Test
    void stringLiteralIsNotMistakenForAQualifier() {
        assertThat(key("'a.b'")).isNotEqualTo(key("'b'"));
    }

    @Test
    void differentExpressionsStayDifferent() {
        assertThat(key("SUM(amt)")).isNotEqualTo(key("SUM(qty)"));
        assertThat(key("SUM(amt)")).isNotEqualTo(key("COUNT(amt)"));
        assertThat(key("amt * rate")).isNotEqualTo(key("amt + rate"));
        assertThat(key("amt / rate")).isNotEqualTo(key("rate / amt"));
    }

    @Test
    void upperFoldingDialectMeetsAtUpperCase() {
        Dialect oracle = Dialect.of("oracle");
        Expression lower = ((Select) SqlAst.parseOne("SELECT amt FROM t", oracle)).projections().get(0);
        Expression upper = ((Select) SqlAst.parseOne("SELECT AMT FROM t", oracle)).projections().get(0);
        assertThat(ComparisonKey.of(lower, oracle)).isEqualTo(ComparisonKey.of(upper, oracle));
    }
}
