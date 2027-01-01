package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.ExprReferences;
import com.daquv.quvi.service.sl.expr.JoinExprAnalyzer;
import com.daquv.quvi.service.sl.expr.SlExprWrapper;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService.AnalyzeSqlResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-08-26 측정: 저장된 join 조각 1,803건 중 1,307건(72.5%)이 파싱에
 * 실패했고, expression body 도 WHERE·JOIN·FROM 조각 13,532건이 같은 이유로 실패했다. 원인은
 * 파서가 아니라 래핑이었다 — 조각이 세 관형(JOIN 절 · FROM 절 · 술어만)으로 저장되는데 래핑은
 * 한 관형만 가정했다. 실패한 조각은 화면에 "참조 없음" 으로 보여, 카탈로그 검증과 cascade 가
 * 근거 없이 통과했다.
 *
 * <p>분석기를 실물로 물려 검증한다 — 이 회귀는 wrap 문자열의 모양이 아니라 그 문자열이 실제로
 * 읽히느냐의 문제였다.
 */
class SlExprWrapperTest {

    private static final String DUMMY = JoinExprAnalyzer.WRAPPER_DUMMY_TABLE;

    /** manifest 없이 원문만 읽는 분석기 — 카탈로그 대조 경로가 쓰는 것과 같은 설정이다. */
    private final SqlAnalysisService client = new SqlAnalysisService(null, "postgres");

    // ── join 조각 세 관형 ────────────────────────────

    @Test
    @DisplayName("join: JOIN 절 조각 → dummy 를 FROM 에 세우고 뒤에 붙인다")
    void join_joinClauseFragment_parsesAndKeepsBothSides() {
        ExprReferences refs = joinRefs("INNER JOIN bz_b ON bz_a.k = bz_b.k");

        assertThat(refs.tables()).containsExactly("bz_b");
        assertThat(refs.columns()).contains(new ColumnRef("bz_a", "k"), new ColumnRef("bz_b", "k"));
    }

    @Test
    @DisplayName("join: FROM 절 조각 → SELECT 만 앞에 붙인다 (FROM 을 두 번 쓰지 않는다)")
    void join_fromClauseFragment_parsesWithoutDuplicateFrom() {
        ExprReferences refs = joinRefs("FROM bz_a INNER JOIN bz_b ON bz_a.k = bz_b.k");

        assertThat(refs.tables()).containsExactlyInAnyOrder("bz_a", "bz_b");
        assertThat(refs.columns()).contains(new ColumnRef("bz_a", "k"), new ColumnRef("bz_b", "k"));
    }

    @Test
    @DisplayName("join: 술어만 있는 조각 → WHERE 로 감싼다 (projection 으로 감싸면 참조를 잃는다)")
    void join_predicateOnlyFragment_parsesAsPredicate() {
        ExprReferences refs = joinRefs("bz_a.k = bz_b.k AND bz_a.dt >= bz_b.dt");

        assertThat(refs.columns()).contains(
                new ColumnRef("bz_a", "k"), new ColumnRef("bz_b", "k"),
                new ColumnRef("bz_a", "dt"), new ColumnRef("bz_b", "dt"));
    }

    // ── 설명 주석이 앞에 붙은 조각 ───────────────────

    @Test
    @DisplayName("join: 맨 앞 설명 주석이 있어도 관형을 주석 없는 글로 판정하고, 주석 속 이름은 참조로 읽지 않는다")
    void join_leadingCommentDoesNotChangeShapeOrReferences() {
        ExprReferences refs = joinRefs(
                "/* 주문 → 상품. 본문에 from bz_zzz 같은 글이 있어도 주석이다 */ INNER JOIN bz_b ON bz_a.k = bz_b.k");

        assertThat(refs.tables()).containsExactly("bz_b");
        assertThat(refs.columns()).contains(new ColumnRef("bz_a", "k"), new ColumnRef("bz_b", "k"));
    }

    @Test
    @DisplayName("expression: WHERE 조각 앞의 설명 주석도 같은 관형(dummy FROM 뒤)으로 읽힌다")
    void expression_leadingCommentWhereFragmentStillWhere() {
        ExprReferences refs = expressionRefs("/* 활성 계좌만 */ WHERE use_dt >= '20240101' AND corp_cd = 'A'");

        assertThat(refs.columns()).contains(new ColumnRef(null, "use_dt"), new ColumnRef(null, "corp_cd"));
    }

    @Test
    @DisplayName("expression: 조각 중간의 주석과 인용 [[이름]] 은 참조에 영향이 없다")
    void expression_commentsInsideDoNotLeakIntoReferences() {
        ExprReferences refs = expressionRefs(
                "CASE WHEN bz_a.k = '1' THEN 'x' /* [[bz_zzz.k]] 와 같다 */ ELSE 'y' END");

        assertThat(refs.columns()).containsExactly(new ColumnRef("bz_a", "k"));
    }

    // ── expression body 관형 ─────────────────────────

    @Test
    @DisplayName("expression: WHERE 조각 → SELECT 뒤가 아니라 dummy FROM 뒤에 온다")
    void expression_whereFragment_parsesAndYieldsPredicateColumns() {
        ExprReferences refs = expressionRefs("WHERE use_dt >= '20240101' AND corp_cd = 'A'");

        assertThat(refs.columns()).contains(new ColumnRef(null, "use_dt"), new ColumnRef(null, "corp_cd"));
    }

    @Test
    @DisplayName("expression: FROM 조각 → 조각이 들고 온 소스가 tables 로 나온다")
    void expression_fromFragment_yieldsItsOwnSources() {
        ExprReferences refs = expressionRefs("FROM bz_a LEFT OUTER JOIN bz_b ON bz_a.k = bz_b.k");

        assertThat(refs.tables()).containsExactlyInAnyOrder("bz_a", "bz_b");
    }

    @Test
    @DisplayName("expression: JOIN 절 조각 → join 과 같은 관형 판정을 공유한다")
    void expression_joinFragment_parsesLikeJoinExpr() {
        ExprReferences refs = expressionRefs("LEFT JOIN bz_b ON bz_a.k = bz_b.k");

        assertThat(refs.tables()).containsExactly("bz_b");
        assertThat(refs.columns()).contains(new ColumnRef("bz_b", "k"));
    }

    @Test
    @DisplayName("expression: projection 조각은 종전대로 SELECT <expr> FROM dummy")
    void expression_projectionFragment_stillWrapsAsProjection() {
        ExprReferences refs = expressionRefs("SUM(CASE WHEN bz_a.dv = '1' THEN bz_a.amt ELSE 0 END)");

        assertThat(refs.columns()).contains(new ColumnRef("bz_a", "dv"), new ColumnRef("bz_a", "amt"));
    }

    @Test
    @DisplayName("expression: FROM 있는 완전한 SELECT 는 그대로 통과한다")
    void expression_fullQuery_isLeftAlone() {
        ExprReferences refs = expressionRefs("SELECT COUNT(*) FROM bz_a WHERE bz_a.dt = '20240101'");

        assertThat(refs.tables()).containsExactly("bz_a");
    }

    @Test
    @DisplayName("expression: FROM 없는 SELECT 는 dummy FROM 을 얻어 컬럼을 잃지 않는다")
    void expression_selectWithoutFrom_getsDummySource() {
        ExprReferences refs = expressionRefs("SELECT bal_amt, curr_cd");

        assertThat(refs.tables()).isEmpty();
        assertThat(refs.columns()).contains(new ColumnRef(null, "bal_amt"), new ColumnRef(null, "curr_cd"));
    }

    // ── 줄 주석으로 끝나는 조각 ──────────────────────

    // `--` 와 달리 `#` 주석은 저장 관문이 거르지 않는다 — 감싼 FROM 이 주석에 묻히면 `DELETE FROM t; #` 가
    // 컬럼 DELETE 를 읽는 SELECT 한 문장이 되어 Expression 으로 저장된다.
    @Test
    @DisplayName("expression: # 줄 주석으로 끝나는 문장 전체는 식으로 읽히지 않는다 (MySQL·BigQuery)")
    void expression_statementEndingInHashComment_isNotReadAsProjection() {
        for (String dialect : List.of("mysql", "bigquery")) {
            for (String statement : List.of("DELETE FROM orders; #", "SELECT amt; # 합계")) {
                String wrapped = SlExprWrapper.wrapExpression(statement);

                assertThat(new SqlAnalysisService(null, dialect).analyze(wrapped, false).isValid())
                        .as("%s: %s", dialect, wrapped)
                        .isFalse();
            }
        }
    }

    @Test
    @DisplayName("expression: # 주석을 단 보통 식은 감싼 FROM 을 잃지 않아 컬럼 참조가 남는다 (MySQL·BigQuery)")
    void expression_hashCommentKeepsTheDummySource() {
        for (String dialect : List.of("mysql", "bigquery")) {
            AnalyzeSqlResult result = new SqlAnalysisService(null, dialect)
                    .analyze(SlExprWrapper.wrapExpression("SUM(amt) # 합계"), false);

            assertThat(result.isValid()).as(dialect).isTrue();
            assertThat(ExprReferences.from(result).columns()).as(dialect).contains(new ColumnRef(null, "amt"));
        }
    }

    @Test
    @DisplayName("expression: # 가 주석이 아닌 방언에서는 이름과 연산자로 읽힌다 (SQL Server·PostgreSQL)")
    void expression_hashIsNoCommentElsewhere() {
        AnalyzeSqlResult tempTable = new SqlAnalysisService(null, "tsql")
                .analyze(SlExprWrapper.wrapExpression("SELECT amt FROM #tmp"), false);

        assertThat(ExprReferences.from(tempTable).tables()).containsExactly("#tmp");
        assertThat(expressionRefs("payload #> '{a}'").columns()).contains(new ColumnRef(null, "payload"));
    }

    // ── 자리표시자 누출 금지 ─────────────────────────

    @Test
    @DisplayName("어느 관형이든 dummy 는 references 로 새지 않는다")
    void dummyTableNeverLeaksIntoReferences() {
        List<ExprReferences> all = List.of(
                joinRefs("INNER JOIN bz_b ON bz_a.k = bz_b.k"),
                joinRefs("FROM bz_a INNER JOIN bz_b ON bz_a.k = bz_b.k"),
                joinRefs("bz_a.k = bz_b.k"),
                expressionRefs("WHERE use_dt >= '20240101'"),
                expressionRefs("SUM(bz_a.amt)"),
                expressionRefs("SELECT bal_amt"));
        for (ExprReferences refs : all) {
            assertThat(refs.tables()).doesNotContain(DUMMY);
            assertThat(refs.columns()).noneMatch(c -> DUMMY.equalsIgnoreCase(c.table()));
        }
    }

    private ExprReferences joinRefs(String fragment) {
        return refs(SlExprWrapper.wrapJoin(fragment), fragment);
    }

    private ExprReferences expressionRefs(String fragment) {
        return refs(SlExprWrapper.wrapExpression(fragment), fragment);
    }

    private ExprReferences refs(String wrapped, String fragment) {
        AnalyzeSqlResult result = client.analyze(wrapped, false);
        assertThat(result.isValid())
                .as("조각 '%s' → '%s' 가 읽히지 않음: %s", fragment, wrapped, result.getErrors())
                .isTrue();
        return ExprReferences.from(result);
    }
}
