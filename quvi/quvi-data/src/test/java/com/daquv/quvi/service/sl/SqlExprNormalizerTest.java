package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.SqlExprNormalizer;
import com.daquv.quvi.entity.SemanticExpression;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — {@link SqlExprNormalizer} 의 정량 invariant. 식별 매칭을 byte-exact →
 *          정규화(공백 비의존)로 바꿀 때 보존돼야 하는 성질을 runnable 로 잠근다:
 *            (1) 리터럴 밖 공백(space/tab/newline) 제거.
 *            (2) 문자열 리터럴('…','"…') 내부 공백 보존.
 *            (3) 대소문자 보존 (case-fold 금지 — case-sensitive 신원 유지).
 *            (4) 멱등: normalize(normalize(x)) == normalize(x).
 *            (5) resolveUnique: UNIQUE / NONE / AMBIGUOUS(정규형 충돌) 분기.
 */
public class SqlExprNormalizerTest {

    // ===== normalize: (input → 정규형) 테이블 =====

    @Test
    public void normalize_removesWhitespaceOutsideLiterals() {
        assertThat(SqlExprNormalizer.normalize("SUM( amount )")).isEqualTo("SUM(amount)");
        assertThat(SqlExprNormalizer.normalize("SUM(\n  amount\n)")).isEqualTo("SUM(amount)");
        assertThat(SqlExprNormalizer.normalize("GROUP  BY")).isEqualTo("GROUPBY");
        assertThat(SqlExprNormalizer.normalize("a\t+\tb")).isEqualTo("a+b");
        assertThat(SqlExprNormalizer.normalize("  price * quantity  ")).isEqualTo("price*quantity");
    }

    @Test
    public void normalize_whitespaceDriftVariants_collapseToSameForm() {
        // LLM 의 multiline SQL 재현 drift 가 같은 정규형으로 수렴함을 잠근다.
        String canonical = SqlExprNormalizer.normalize(
                "SUM(CASE WHEN orders.status = '01' THEN orders.amount ELSE 0 END)");
        assertThat(SqlExprNormalizer.normalize(
                "SUM(CASE WHEN orders.status = '01'\n  THEN orders.amount\n  ELSE 0 END)"))
                .isEqualTo(canonical);
        assertThat(SqlExprNormalizer.normalize(
                "SUM(CASE WHEN orders.status='01' THEN orders.amount ELSE 0 END)"))
                .isEqualTo(canonical);
    }

    @Test
    public void normalize_preservesWhitespaceInsideStringLiterals() {
        // 리터럴 안 공백은 의미가 있으므로 보존 — 리터럴 밖만 제거.
        assertThat(SqlExprNormalizer.normalize("status = 'a  b'"))
                .isEqualTo("status='a  b'");
        assertThat(SqlExprNormalizer.normalize("name = \"first  last\""))
                .isEqualTo("name=\"first  last\"");
        assertThat(SqlExprNormalizer.normalize("x = ' 01 ' AND y = 2"))
                .isEqualTo("x=' 01 'ANDy=2");
    }

    @Test
    public void normalize_preservesCase() {
        // case-fold 금지 — case-sensitive 리터럴/식별자 위험 + incident 잠금.
        assertThat(SqlExprNormalizer.normalize("SUM(amount)")).isEqualTo("SUM(amount)");
        assertThat(SqlExprNormalizer.normalize("sum(amount)")).isEqualTo("sum(amount)");
        assertThat(SqlExprNormalizer.normalize("SUM(amount)"))
                .isNotEqualTo(SqlExprNormalizer.normalize("sum(amount)"));
    }

    @Test
    public void normalize_isIdempotent() {
        for (String input : List.of(
                "SUM( amount )",
                "SUM(CASE WHEN orders.status = '01' THEN orders.amount ELSE 0 END)",
                "status = 'a  b'",
                "  price * quantity  ")) {
            String once = SqlExprNormalizer.normalize(input);
            assertThat(SqlExprNormalizer.normalize(once)).isEqualTo(once);
        }
    }

    @Test
    public void normalize_nullOrBlank_returnsEmpty() {
        assertThat(SqlExprNormalizer.normalize(null)).isEmpty();
        assertThat(SqlExprNormalizer.normalize("")).isEmpty();
        assertThat(SqlExprNormalizer.normalize("   \n\t ")).isEmpty();
    }

    // ===== resolveUnique =====

    @Test
    public void resolveUnique_whitespaceDrift_matchesUnique() {
        SemanticExpression e = expr("SUM(amount)");
        SqlExprNormalizer.Resolution<SemanticExpression> r = SqlExprNormalizer.resolveUnique(
                List.of(e), SemanticExpression::getExpr, "SUM( amount )");

        assertThat(r.isUnique()).isTrue();
        assertThat(r.entity()).isSameAs(e);
    }

    @Test
    public void resolveUnique_noMatch_returnsNone() {
        SqlExprNormalizer.Resolution<SemanticExpression> r = SqlExprNormalizer.resolveUnique(
                List.of(expr("SUM(amount)")), SemanticExpression::getExpr, "MAX(amount)");

        assertThat(r.isNone()).isTrue();
        assertThat(r.entity()).isNull();
    }

    @Test
    public void resolveUnique_caseDiffers_returnsNone() {
        // 대소문자 보존이므로 case 차이는 매칭 실패 (incident 잠금과 동일 성질).
        SqlExprNormalizer.Resolution<SemanticExpression> r = SqlExprNormalizer.resolveUnique(
                List.of(expr("SUM(amount)")), SemanticExpression::getExpr, "sum(amount)");

        assertThat(r.isNone()).isTrue();
    }

    @Test
    public void resolveUnique_normalizedCollision_returnsAmbiguous() {
        // 리터럴 밖 공백만 다른 두 등록 expr → 같은 정규형 → AMBIGUOUS.
        SemanticExpression a = expr("SUM(amount)");
        SemanticExpression b = expr("SUM( amount )");
        SqlExprNormalizer.Resolution<SemanticExpression> r = SqlExprNormalizer.resolveUnique(
                List.of(a, b), SemanticExpression::getExpr, "SUM(amount)");

        assertThat(r.isAmbiguous()).isTrue();
        assertThat(r.collidingExprs()).containsExactlyInAnyOrder("SUM(amount)", "SUM( amount )");
    }

    @Test
    public void resolveUnique_emptyOrNullCandidates_returnsNone() {
        assertThat(SqlExprNormalizer.resolveUnique(List.of(), SemanticExpression::getExpr, "x").isNone())
                .isTrue();
        assertThat(SqlExprNormalizer.resolveUnique(null, SemanticExpression::getExpr, "x").isNone())
                .isTrue();
    }

    private static SemanticExpression expr(String value) {
        return SemanticExpression.builder().versionId(1L).expr(value).build();
    }
}
