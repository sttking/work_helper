package com.daquv.quvi.service.sql.access;

import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;
import com.daquv.quvi.service.sql.access.AccessShaper.ShapeResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 행/열 권한 셰이핑. <b>여기가 틀리면 권한이 안 걸린 행이 조용히 나간다</b> —
 * 문법은 맞고 결과만 넓어지므로 실행해 봐도 걸리지 않는다.
 *
 * <p>잠그는 것:
 * <ul>
 *   <li>셰이핑은 FROM 의 source 한 자리에만 작용한다 — 술어는 인라인 뷰 치환으로, 파라미터 객체
 *       접근은 관계형 형태 재작성으로. 쿼리 본문(WHERE·ON)은 건드리지 않는다.</li>
 *   <li>그래서 조인 역할이 결과를 바꾸지 않는다 — LEFT JOIN 이 INNER JOIN 으로 붕괴하지 않고,
 *       anti-join 관용구가 0행이 되지 않고, FULL OUTER JOIN 에서 권한 밖 행이 새지 않는다.</li>
 *   <li>열 권한은 <b>그 인라인 뷰의 투영 목록</b>을 채운다 — 규칙이 그것 하나뿐이어도 뷰가 생기고,
 *       사용자 본문의 {@code SELECT *}·{@code SELECT e.*}·{@code COUNT(*)} 는 글자 하나 안 바뀐다.</li>
 *   <li>규칙별 enforcement — mandatory 적용 불가면 <b>거부</b>(fail-closed), best-effort 적용
 *       불가면 그 규칙만 건너뛴다(fail-open). 건너뛴 규칙의 placeholder 도 빠진다.
 *       <b>열 권한은 저장값과 무관하게 항상 mandatory</b> — 건너뛰면 SQL 은 valid 한 채 제한
 *       컬럼이 그대로 나간다.</li>
 *   <li>관계형 형태는 항상 적용 — 같은 모델의 best-effort WHERE 가 건너뛰어져도 살아남는다.</li>
 *   <li>placeholder 수집 — 최종 SQL 에 실제로 남은 {@code {{…}}} 만, 등장 순서.</li>
 *   <li><b>주입한 자리 밖 원문은 글자 하나 안 바뀐다</b> — 옛 구현은 트리를 다시 찍어 물리
 *       테이블명 대소문자가 깨지는 것을 별도 옵션으로 막아야 했다.</li>
 * </ul>
 * 엔드포인트가 사라지면서 여기로 왔다.
 *
 * Rule: AS-A5, AS-A6, AS-A9, AS-A10, AS-A11, AS-A12, AS-C1, AS-I3, AS-I5, AS-I7, AS-I8, AS-I13, AS-I14, AS-I21, AS-I22
 */
@DisplayName("권한 셰이핑")
class AccessShaperTest {

    private static ShapeResult shape(String sql, Map<String, Object> manifest) {
        return AccessShaper.shape(sql, "postgres", manifest);
    }

    /** 모델 하나짜리 manifest — alias 는 물리 테이블명이다. */
    private static Map<String, Object> manifest(String name, String alias,
                                                List<Map<String, Object>> elements,
                                                List<Map<String, Object>> rls) {
        return Map.of("semantic_tables", List.of(Map.of(
                        "name", name,
                        "node_relation", Map.of("alias", alias),
                        "columns", elements,
                        "access_rules", rls)),
                "expressions", List.of());
    }

    private static Map<String, Object> el(String name, String column) {
        return Map.of("name", name, "column", column);
    }

    private static Map<String, Object> rule(String type, String enforcement, String expression) {
        return Map.of("type", type, "enforcement", enforcement, "expression", expression);
    }

    /** 대부분의 케이스가 쓰는 모델 — {@code emp_info.DEPT_NO} 한 컬럼에 mandatory 규칙 하나. */
    private static Map<String, Object> deptRule() {
        return manifest("emp", "emp_info", List.of(el("dept", "DEPT_NO")),
                List.of(rule("where", "mandatory", "DEPT_NO = {{dept}}")));
    }

    @Nested
    @DisplayName("술어 — 인라인 뷰 치환")
    class Predicates {

        @Test
        @DisplayName("테이블 참조가 술어가 적용된 인라인 뷰로 바뀌고 placeholder 가 수집된다")
        void sourceBecomesAnInlineView() {
            ShapeResult result = shape("SELECT * FROM emp_info WHERE 1 = 1", deptRule());

            assertThat(result.isSuccess()).isTrue();
            assertThat(result.isApplied()).isTrue();
            assertThat(result.isRejected()).isFalse();
            assertThat(result.getShapedSql()).isEqualTo(
                    "SELECT * FROM (SELECT * FROM emp_info WHERE (DEPT_NO = {{dept}})) emp_info"
                            + " WHERE 1 = 1");
            assertThat(result.getPlaceholders()).containsExactly("{{dept}}");
        }

        @Test
        @DisplayName("따옴표 안 {{…}} 는 placeholder 가 아니다 — 셰이핑 앞에서 심긴 암호화 토큰이 채울 변수로 잡히지 않는다")
        void quotedEncryptionTokenIsNotAPlaceholder() {
            ShapeResult result = shape(
                    "SELECT * FROM emp_info WHERE acct = '{{enc.PA:abc}}'", deptRule());

            assertThat(result.isApplied()).isTrue();
            assertThat(result.getShapedSql()).contains("'{{enc.PA:abc}}'");
            assertThat(result.getPlaceholders()).containsExactly("{{dept}}");
        }

        @Test
        @DisplayName("별칭이 없으면 테이블 이름을 파생 테이블 별칭으로 단다")
        void derivedTableInheritsTheTableName() {
            // 안 달면 PostgreSQL 이 파생 테이블에 이름을 요구해 실행이 깨지고, 본문의 emp_info.col
            // 참조도 갈 곳이 없다.
            ShapeResult result = shape("SELECT emp_info.DEPT_NO FROM emp_info", deptRule());

            assertThat(result.getShapedSql()).isEqualTo(
                    "SELECT emp_info.DEPT_NO FROM (SELECT * FROM emp_info"
                            + " WHERE (DEPT_NO = {{dept}})) emp_info");
        }

        @Test
        @DisplayName("별칭이 있으면 파생 테이블이 그 별칭을 그대로 물려받는다")
        void derivedTableInheritsTheAlias() {
            ShapeResult result = shape("SELECT * FROM emp_info e JOIN dept d ON e.id = d.id",
                    deptRule());

            assertThat(result.getShapedSql()).isEqualTo(
                    "SELECT * FROM (SELECT * FROM emp_info WHERE (DEPT_NO = {{dept}})) e"
                            + " JOIN dept d ON e.id = d.id");
        }

        @Test
        @DisplayName("쿼리 본문의 WHERE 는 손대지 않는다 — 기존 조건이 OR 여도 그대로다")
        void queryBodyIsUntouched() {
            ShapeResult result = shape("SELECT * FROM emp_info WHERE a = 1 OR b = 2", deptRule());

            assertThat(result.getShapedSql()).endsWith("WHERE a = 1 OR b = 2");
        }

        @Test
        @DisplayName("규칙 자체가 OR 면 괄호로 감싸 넣는다")
        void ruleWithTopLevelOrIsParenthesized() {
            // 괄호가 없으면 AND 로 이어질 때 결합이 뒤집혀 규칙이 헐거워진다.
            ShapeResult result = shape("SELECT * FROM emp_info",
                    manifest("emp", "emp_info", List.of(el("dept", "DEPT_NO"), el("gr", "GRADE")),
                            List.of(rule("where", "mandatory", "DEPT_NO = {{d}} OR GRADE = {{g}}"))));

            assertThat(result.getShapedSql()).contains("((DEPT_NO = {{d}} OR GRADE = {{g}}))");
        }

        @Test
        @DisplayName("규칙 자체가 XOR 여도 괄호로 감싸 넣는다 — AND 보다 약하게 묶인다")
        void ruleWithTopLevelXorIsParenthesized() {
            ShapeResult result = AccessShaper.shape("SELECT * FROM emp_info", "mysql",
                    manifest("emp", "emp_info", List.of(el("dept", "DEPT_NO"), el("gr", "GRADE")),
                            List.of(rule("where", "mandatory", "DEPT_NO = {{d}} XOR GRADE = {{g}}"))));

            assertThat(result.getShapedSql()).contains("((DEPT_NO = {{d}} XOR GRADE = {{g}}))");
        }

        @Test
        @DisplayName("서브쿼리에서 읽어도 그 자리의 source 가 감싸인다")
        void nestedSelectsAreShapedToo() {
            ShapeResult result = shape("SELECT * FROM (SELECT id FROM emp_info) x", deptRule());

            assertThat(result.getShapedSql()).isEqualTo(
                    "SELECT * FROM (SELECT id FROM (SELECT * FROM emp_info"
                            + " WHERE (DEPT_NO = {{dept}})) emp_info) x");
        }

        @Test
        @DisplayName("컬럼 대소문자는 모델의 실제 표기로 보정된다")
        void columnCaseIsCorrected() {
            ShapeResult result = shape("SELECT * FROM emp_info",
                    manifest("emp", "emp_info", List.of(el("dept", "DEPT_NO")),
                            List.of(rule("where", "mandatory", "dept_no = {{dept}}"))));

            assertThat(result.getShapedSql()).contains("WHERE (DEPT_NO = {{dept}})");
        }

        @Test
        @DisplayName("같은 모델이 두 번 조인되면 양쪽이 각각 감싸인다")
        void selfJoinWrapsBothSides() {
            ShapeResult result = shape(
                    "SELECT 1 FROM emp_info a JOIN emp_info b ON a.id = b.id", deptRule());

            assertThat(result.getShapedSql()).isEqualTo(
                    "SELECT 1 FROM (SELECT * FROM emp_info WHERE (DEPT_NO = {{dept}})) a"
                            + " JOIN (SELECT * FROM emp_info WHERE (DEPT_NO = {{dept}})) b"
                            + " ON a.id = b.id");
        }

        @Test
        @DisplayName("이름만 같은 CTE 는 셰이핑하지 않는다 — 그 모델이 아니다")
        void sameNamedCteIsNotShaped() {
            String sql = "WITH emp_info AS (SELECT 1 AS id FROM other) SELECT * FROM emp_info";

            ShapeResult result = shape(sql, deptRule());

            assertThat(result.isApplied()).isFalse();
            assertThat(result.getShapedSql()).isEqualTo(sql);
        }

        @Test
        @DisplayName("대소문자를 달리해 인용한 CTE 는 실테이블을 가리지 못한다 — DB 가 읽는 것은 실테이블이다")
        void cteQuotedInAnotherCaseDoesNotHideTheTable() {
            ShapeResult result = shape("WITH \"EMP_INFO\" AS (SELECT 1 AS x) SELECT DEPT_NO FROM EMP_INFO", deptRule());

            assertThat(result.isApplied()).isTrue();
            assertThat(result.getShapedSql()).isEqualTo("WITH \"EMP_INFO\" AS (SELECT 1 AS x) SELECT DEPT_NO FROM "
                    + "(SELECT * FROM EMP_INFO WHERE (DEPT_NO = {{dept}})) EMP_INFO");
        }
    }

    @Nested
    @DisplayName("조인 역할이 결과를 바꾸지 않는다")
    class JoinRoleIsIrrelevant {

        @Test
        @DisplayName("LEFT JOIN 우변이어도 부모 행이 사라지지 않는다 — 본문 WHERE 로 내려가지 않는다")
        void leftJoinDoesNotCollapseToInner() {
            // 본문 WHERE 에 AND 로 이었다면 우변이 NULL 인 부모 행이 술어에서 탈락해
            // LEFT JOIN 이 INNER JOIN 으로 붕괴한다 — 권한과 무관한 행까지 사라진다.
            ShapeResult result = shape(
                    "SELECT a.id FROM parent a LEFT JOIN emp_info b ON a.id = b.id", deptRule());

            assertThat(result.getShapedSql()).isEqualTo(
                    "SELECT a.id FROM parent a LEFT JOIN (SELECT * FROM emp_info"
                            + " WHERE (DEPT_NO = {{dept}})) b ON a.id = b.id");
        }

        @Test
        @DisplayName("anti-join 관용구가 살아남는다 — IS NULL 조건이 그대로다")
        void antiJoinIdiomStillWorks() {
            // 본문 WHERE 주입이었다면 `b.id IS NULL` 과 `b.DEPT_NO = …` 가 같은 자리에서 만나
            // 항상 0행이 된다.
            ShapeResult result = shape(
                    "SELECT a.id FROM parent a LEFT JOIN emp_info b ON a.id = b.id"
                            + " WHERE b.id IS NULL", deptRule());

            assertThat(result.getShapedSql()).isEqualTo(
                    "SELECT a.id FROM parent a LEFT JOIN (SELECT * FROM emp_info"
                            + " WHERE (DEPT_NO = {{dept}})) b ON a.id = b.id WHERE b.id IS NULL");
        }

        @Test
        @DisplayName("FULL OUTER JOIN — 술어가 ON 절로 가지 않는다")
        void fullOuterJoinKeepsThePredicateOutOfOn() {
            // ON 절 안은 fail-open 이다: FULL OUTER JOIN 은 양쪽을 보존하므로 ON 에서 탈락한
            // 권한 밖 행이 NULL 패딩된 채 자기 값과 함께 출력된다.
            ShapeResult result = shape(
                    "SELECT 1 FROM assets a FULL OUTER JOIN emp_info c ON a.id = c.id", deptRule());

            assertThat(result.getShapedSql()).isEqualTo(
                    "SELECT 1 FROM assets a FULL OUTER JOIN (SELECT * FROM emp_info"
                            + " WHERE (DEPT_NO = {{dept}})) c ON a.id = c.id");
        }
    }

    @Nested
    @DisplayName("술어 안 서브쿼리 — 상관참조")
    class CorrelatedSubqueries {

        @Test
        @DisplayName("서브쿼리 안의 무수식 모델 컬럼은 인라인 뷰 안쪽 테이블명으로 수식된다")
        void correlatedColumnsAreQualified() {
            // 수식하지 않으면 `z.code = DEPT_NO` 가 서브쿼리 자신의 DEPT_NO 로 해소돼(자기참조)
            // 문법은 맞고 필터만 통째로 무력해진다.
            ShapeResult result = shape("SELECT * FROM emp_info",
                    manifest("emp", "emp_info", List.of(el("dept", "DEPT_NO")),
                            List.of(rule("where", "mandatory",
                                    "EXISTS (SELECT 1 FROM acl z WHERE z.code = DEPT_NO)"))));

            assertThat(result.isRejected()).isFalse();
            assertThat(result.getShapedSql()).contains("emp_info.DEPT_NO");
        }

        @Test
        @DisplayName("서브쿼리 자신의 컬럼은 모델 컬럼 검사도 수식도 받지 않는다")
        void foreignColumnsInsideTheRuleAreLeftAlone() {
            ShapeResult result = shape("SELECT * FROM emp_info",
                    manifest("emp", "emp_info", List.of(el("dept", "DEPT_NO")),
                            List.of(rule("where", "mandatory",
                                    "EXISTS (SELECT 1 FROM acl z WHERE z.no_such_col = 'Y')"))));

            assertThat(result.isRejected()).isFalse();
            assertThat(result.getInvalidColumns()).isEmpty();
            assertThat(result.getShapedSql()).contains("z.no_such_col");
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {
                "z.DEPT_NO = {{dept}} AND EXISTS (SELECT 1 FROM acl z WHERE z.code = DEPT_NO)",
                "acl.DEPT_NO = {{dept}} AND DEPT_NO IN (SELECT code FROM acl)"})
        @DisplayName("서브쿼리만 세운 이름으로 그 서브쿼리 밖 컬럼을 수식하면 거부한다 — 인라인 뷰 안에 그 이름이 없다")
        void subqueryNameOutsideItsSubqueryIsRejected(String expression) {
            ShapeResult result = shape("SELECT * FROM emp_info",
                    manifest("emp", "emp_info", List.of(el("dept", "DEPT_NO")),
                            List.of(rule("where", "mandatory", expression))));

            assertThat(result.isRejected()).isTrue();
            assertThat(result.getShapedSql()).isEqualTo("SELECT * FROM emp_info");
        }

        @Test
        @DisplayName("안쪽 서브쿼리는 자기를 감싼 서브쿼리의 이름으로 수식할 수 있다")
        void nestedSubqueryMayQualifyWithTheEnclosingSubqueryName() {
            ShapeResult result = shape("SELECT * FROM emp_info",
                    manifest("emp", "emp_info", List.of(el("dept", "DEPT_NO")),
                            List.of(rule("where", "mandatory",
                                    "EXISTS (SELECT 1 FROM acl z WHERE z.code = DEPT_NO"
                                            + " AND EXISTS (SELECT 1 FROM grp g WHERE g.id = z.grp))"))));

            assertThat(result.isRejected()).isFalse();
            assertThat(result.getShapedSql()).contains("g.id = z.grp");
        }
    }

    @Nested
    @DisplayName("LATERAL·APPLY 우변 — 그 안에서 읽은 모델도 감싼다")
    class LateralAndApply {

        @Test
        @DisplayName("LATERAL 서브쿼리 안의 모델 참조가 술어가 적용된 인라인 뷰로 바뀐다")
        void lateralSubqueryIsShaped() {
            ShapeResult result = shape("SELECT * FROM dept d CROSS JOIN LATERAL"
                    + " (SELECT * FROM emp_info e WHERE e.dept_id = d.id) x", deptRule());

            assertThat(result.isRejected()).isFalse();
            assertThat(result.getShapedSql()).isEqualTo("SELECT * FROM dept d CROSS JOIN LATERAL"
                    + " (SELECT * FROM (SELECT * FROM emp_info WHERE (DEPT_NO = {{dept}})) e"
                    + " WHERE e.dept_id = d.id) x");
        }

        @Test
        @DisplayName("쉼표 뒤 LATERAL 도 같다")
        void commaLateralIsShaped() {
            ShapeResult result = shape("SELECT * FROM dept d,"
                    + " LATERAL (SELECT * FROM emp_info WHERE emp_info.dept_id = d.id) x", deptRule());

            assertThat(result.getShapedSql()).contains(
                    "(SELECT * FROM emp_info WHERE (DEPT_NO = {{dept}})) emp_info");
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {"CROSS APPLY", "OUTER APPLY"})
        void applySubqueryIsShaped(String apply) {
            ShapeResult result = AccessShaper.shape("SELECT * FROM dept d " + apply
                    + " (SELECT * FROM assets a WHERE a.dept_id = d.id) x", "tsql",
                    assetsWith(rule("column", "mandatory", "{{cols}}"),
                            rule("where", "mandatory", "STATUS = {{status}}")));

            assertThat(result.isRejected()).isFalse();
            assertThat(result.getShapedSql()).isEqualTo("SELECT * FROM dept d " + apply
                    + " (SELECT * FROM (SELECT {{cols}} FROM assets WHERE (STATUS = {{status}})) a"
                    + " WHERE a.dept_id = d.id) x");
        }

        @Test
        @DisplayName("LATERAL 안에서 가려진 컬럼을 짚으면 실행 전에 거부한다")
        void deniedColumnInsideLateralIsCaught() {
            Map<String, Object> manifest = assetsWith(
                    rule("column", "mandatory", "asset_code, status"));

            ShapeResult result = shape("SELECT * FROM dept d CROSS JOIN LATERAL"
                    + " (SELECT a.PURCHASE_AMOUNT FROM assets a WHERE a.dept_id = d.id) x", manifest);

            assertThat(result.isRejected()).isTrue();
            assertThat(result.getDeniedColumns()).containsExactly("assets.purchase_amount");
        }
    }

    @Nested
    @DisplayName("FROM 소스가 아닌 자리 — 테이블 함수 인자·VALUES 행의 서브쿼리")
    class UnwrappableReferences {

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {
                "SELECT * FROM unnest((SELECT array_agg(DEPT_NO) FROM emp_info))|SELECT * FROM unnest((SELECT"
                        + " array_agg(DEPT_NO) FROM (SELECT * FROM emp_info WHERE (DEPT_NO = {{dept}})) emp_info))",
                "SELECT * FROM generate_series(1, (SELECT max(id) FROM emp_info)) g|SELECT * FROM generate_series(1,"
                        + " (SELECT max(id) FROM (SELECT * FROM emp_info WHERE (DEPT_NO = {{dept}})) emp_info)) g"})
        @DisplayName("테이블 함수 인자의 서브쿼리가 읽은 semantic table 에도 규칙을 건다")
        void ruleReachesASubqueryInATableFunctionArgument(String sqlAndShaped) {
            String[] parts = sqlAndShaped.split("\\|", 2);
            ShapeResult result = shape(parts[0], deptRule());

            assertThat(result.isRejected()).isFalse();
            assertThat(result.getShapedSql()).isEqualTo(parts[1]);
        }

        @Test
        @DisplayName("테이블 함수 인자의 서브쿼리가 가려진 컬럼을 짚으면 실행 전에 거부한다")
        void deniedColumnInATableFunctionArgumentIsCaught() {
            ShapeResult result = shape("SELECT * FROM unnest((SELECT array_agg(PURCHASE_AMOUNT) FROM assets))",
                    assetsWith(rule("column", "mandatory", "asset_code, status")));

            assertThat(result.isRejected()).isTrue();
            assertThat(result.getDeniedColumns()).containsExactly("assets.purchase_amount");
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {
                "SELECT * FROM (VALUES ((SELECT DEPT_NO FROM emp_info WHERE id = 5))) v(x)",
                "WITH v AS (VALUES ((SELECT DEPT_NO FROM emp_info))) SELECT * FROM v",
                "SELECT 1 UNION ALL VALUES ((SELECT DEPT_NO FROM emp_info))"})
        @DisplayName("감쌀 자리 없이 읽힌 모델에 mandatory 규칙이 있으면 거부한다")
        void mandatoryRuleOnAnUnwrappableReferenceIsRejected(String sql) {
            ShapeResult result = shape(sql, deptRule());

            assertThat(result.isRejected()).isTrue();
            assertThat(result.getReason()).contains("emp_info");
        }

        @Test
        @DisplayName("열 규칙은 저장값이 best-effort 여도 거부한다")
        void columnRuleOnAnUnwrappableReferenceIsRejected() {
            ShapeResult result = shape("SELECT * FROM (VALUES ((SELECT PURCHASE_AMOUNT FROM assets))) v(x)",
                    assetsWith(rule("column", "best_effort", "asset_code, status")));

            assertThat(result.isRejected()).isTrue();
        }

        @Test
        @DisplayName("best-effort 술어뿐이면 그 규칙을 건너뛰고 원문대로 낸다")
        void bestEffortRuleOnAnUnwrappableReferenceIsSkipped() {
            String sql = "SELECT * FROM (VALUES ((SELECT DEPT_NO FROM emp_info WHERE id = 5))) v(x)";
            ShapeResult result = shape(sql, manifest("emp", "emp_info", List.of(el("dept", "DEPT_NO")),
                    List.of(rule("where", "best_effort", "DEPT_NO = {{dept}}"))));

            assertThat(result.isRejected()).isFalse();
            assertThat(result.isApplied()).isFalse();
            assertThat(result.getShapedSql()).isEqualTo(sql);
        }
    }

    @Nested
    @DisplayName("스키마 수식 source")
    class SchemaQualifiedSources {

        @Test
        @DisplayName("스키마 접두는 인라인 뷰 안에 남고, 본문의 3단 참조는 2단으로 떨어진다")
        void schemaPrefixMovesInsideAndThreePartRefsAreDemoted() {
            // 파생 테이블 별칭에는 스키마를 붙일 수 없다 — 그 자리의 이름이 emp_info 하나가 되므로
            // ngek.emp_info.DEPT_NO 는 갈 곳을 잃는다.
            ShapeResult result = shape(
                    "SELECT ngek.emp_info.DEPT_NO FROM ngek.emp_info", deptRule());

            assertThat(result.getShapedSql()).isEqualTo(
                    "SELECT emp_info.DEPT_NO FROM (SELECT * FROM ngek.emp_info"
                            + " WHERE (DEPT_NO = {{dept}})) emp_info");
        }

        @Test
        @DisplayName("별칭이 있으면 본문 참조는 그 별칭이라 손대지 않는다")
        void aliasedSchemaQualifiedSourceNeedsNoDemotion() {
            ShapeResult result = shape("SELECT e.DEPT_NO FROM ngek.emp_info e", deptRule());

            assertThat(result.getShapedSql()).isEqualTo(
                    "SELECT e.DEPT_NO FROM (SELECT * FROM ngek.emp_info"
                            + " WHERE (DEPT_NO = {{dept}})) e");
        }
    }

    @Nested
    @DisplayName("enforcement — 적용할 수 없을 때")
    class Enforcement {

        @Test
        @DisplayName("mandatory 가 없는 컬럼을 짚으면 쿼리를 거부한다")
        void mandatoryWithUnknownColumnIsRejected() {
            ShapeResult result = shape("SELECT * FROM emp_info",
                    manifest("emp", "emp_info", List.of(el("dept", "DEPT_NO")),
                            List.of(rule("where", "mandatory", "no_such_col = {{x}}"))));

            assertThat(result.isSuccess()).isTrue();
            assertThat(result.isRejected()).isTrue();
            assertThat(result.isApplied()).isFalse();
            assertThat(result.getReason()).isNotBlank();
            assertThat(result.getShapedSql()).isEqualTo("SELECT * FROM emp_info");
        }

        @Test
        @DisplayName("문장이 짚지 않은 semantic table 의 mandatory 결함은 그 문장을 거부하지 않는다 — 걸 규칙이 아니다")
        void brokenRuleOfAnUnreferencedTableDoesNotRejectTheQuery() {
            ShapeResult result = shape("SELECT * FROM dept",
                    manifest("emp", "emp_info", List.of(el("dept", "DEPT_NO")),
                            List.of(rule("where", "mandatory", "no_such_col = {{x}}"))));

            assertThat(result.isRejected()).isFalse();
            assertThat(result.isApplied()).isFalse();
            assertThat(result.getShapedSql()).isEqualTo("SELECT * FROM dept");
        }

        @Test
        @DisplayName("semantic table 이름으로 짚어도 짚은 것이다 — 그 결함은 거부한다")
        void referenceBySemanticTableNameStillRejects() {
            ShapeResult result = shape("SELECT * FROM emp",
                    manifest("emp", "emp_info", List.of(el("dept", "DEPT_NO")),
                            List.of(rule("where", "mandatory", "no_such_col = {{x}}"))));

            assertThat(result.isRejected()).isTrue();
        }

        @Test
        @DisplayName("mandatory 가 쿼리 쪽 별칭으로 수식돼 있으면 등록 단계에서 거부한다")
        void mandatoryQualifiedWithAQueryAliasIsRejected() {
            // 인라인 뷰 안에는 질의의 별칭이 없다 — 걸러 두지 않으면 등록은 통과하고
            // 실행 시점에 "invalid identifier" 로 터진다.
            ShapeResult result = shape("SELECT * FROM emp_info b",
                    manifest("emp", "emp_info", List.of(el("dept", "DEPT_NO")),
                            List.of(rule("where", "mandatory", "b.DEPT_NO = {{dept}}"))));

            assertThat(result.isRejected()).isTrue();
            assertThat(result.getReason()).contains("b");
            assertThat(result.getShapedSql()).isEqualTo("SELECT * FROM emp_info b");
        }

        @Test
        @DisplayName("그 모델의 테이블명으로 수식한 규칙은 그대로 통과한다 — 인라인 뷰 안에 그 이름이 있다")
        void qualifyingWithTheTableTableNameIsFine() {
            ShapeResult result = shape("SELECT * FROM emp_info b",
                    manifest("emp", "emp_info", List.of(el("dept", "DEPT_NO")),
                            List.of(rule("where", "mandatory", "emp_info.DEPT_NO = {{dept}}"))));

            assertThat(result.isRejected()).isFalse();
            assertThat(result.getShapedSql()).isEqualTo(
                    "SELECT * FROM (SELECT * FROM emp_info"
                            + " WHERE (emp_info.DEPT_NO = {{dept}})) b");
        }

        @Test
        @DisplayName("best-effort 가 없는 컬럼을 짚으면 그 규칙만 건너뛴다 — placeholder 도 빠진다")
        void bestEffortWithUnknownColumnIsSkipped() {
            ShapeResult result = shape("SELECT * FROM emp_info",
                    manifest("emp", "emp_info", List.of(el("dept", "DEPT_NO")),
                            List.of(rule("where", "mandatory", "DEPT_NO = {{dept}}"),
                                    rule("where", "best_effort", "no_such_col = {{region}}"))));

            assertThat(result.isRejected()).isFalse();
            assertThat(result.isApplied()).isTrue();
            assertThat(result.getShapedSql()).contains("{{dept}}").doesNotContain("{{region}}");
            assertThat(result.getPlaceholders()).containsExactly("{{dept}}");
            // 주입이 성공했으면 invalidColumns 는 비어 있어야 한다 — 규칙 미리보기가 이 목록을
            // 규칙 전체의 결함으로 읽어서, 채우면 일부만 못 건 규칙이 등록을 통째로 막는다.
            assertThat(result.getInvalidColumns()).isEmpty();
        }

        @Test
        @DisplayName("규칙이 있는데 SQL 을 읽을 수 없으면 거부한다 — 원본을 무필터로 내보내지 않는다")
        void unparseableSqlIsRejected() {
            ShapeResult result = shape("SELECT * FROM", deptRule());

            assertThat(result.isSuccess()).isTrue();
            assertThat(result.isRejected()).isTrue();
            assertThat(result.getReason()).isNotBlank();
        }
    }

    /**
     * Purpose: incident — 2026-08-31. 작성자가 {@code lower('{{sender}}')} 처럼 placeholder 에
     * 따옴표를 붙였고, mandatory 라 쿼리가 거부됐다. 거부 메시지가 원문을 그대로 돌려줬는데 그
     * 문자열은 그 자체로 정상 SQL 이라, 따옴표가 원인이라는 데 도달할 수 없었다(따옴표 두 겹은
     * sentinel 치환 뒤에야 드러나고 그건 서버 로그에만 있다).
     */
    @Nested
    @DisplayName("placeholder 에 붙은 따옴표")
    class QuotedPlaceholder {

        @Test
        @DisplayName("거부 사유가 따옴표를 짚는다 — 원문만 돌려주면 원인에 도달할 수 없다")
        void rejectReasonNamesTheQuotes() {
            ShapeResult result = shape("SELECT * FROM emp_info",
                    manifest("emp", "emp_info", List.of(el("dept", "DEPT_NO")),
                            List.of(rule("where", "mandatory", "lower(DEPT_NO) = lower('{{dept}}')"))));

            assertThat(result.isRejected()).isTrue();
            assertThat(result.getReason()).contains("따옴표");
        }

        @Test
        @DisplayName("따옴표 없는 파싱 실패는 일반 사유 그대로다")
        void unquotedParseFailureKeepsTheGenericReason() {
            ShapeResult result = shape("SELECT * FROM emp_info",
                    manifest("emp", "emp_info", List.of(el("dept", "DEPT_NO")),
                            List.of(rule("where", "mandatory", "DEPT_NO = = {{dept}}"))));

            assertThat(result.isRejected()).isTrue();
            assertThat(result.getReason()).doesNotContain("따옴표");
        }

        @Test
        @DisplayName("거부 사유는 규칙 식을 싣지 않는다 — 사유는 답 화면까지 가고, 원문은 로그에만 남는다")
        void rejectReasonCarriesNoRuleExpression() {
            ShapeResult quoted = shape("SELECT * FROM emp_info",
                    manifest("emp", "emp_info", List.of(el("dept", "DEPT_NO")),
                            List.of(rule("where", "mandatory", "lower(DEPT_NO) = lower('{{dept}}')"))));
            ShapeResult unparsed = shape("SELECT * FROM emp_info",
                    manifest("emp", "emp_info", List.of(el("dept", "DEPT_NO")),
                            List.of(rule("where", "mandatory", "DEPT_NO = = {{dept}}"))));

            assertThat(quoted.getReason()).doesNotContain("{{dept}}").doesNotContain("lower(");
            assertThat(unparsed.getReason()).doesNotContain("{{dept}}").doesNotContain("= =");
        }

        @Test
        @DisplayName("따옴표 없이 쓴 같은 규칙은 통과한다")
        void unquotedPlaceholderIsFine() {
            ShapeResult result = shape("SELECT * FROM emp_info",
                    manifest("emp", "emp_info", List.of(el("dept", "DEPT_NO")),
                            List.of(rule("where", "mandatory", "lower(DEPT_NO) = lower({{dept}})"))));

            assertThat(result.isRejected()).isFalse();
            assertThat(result.getPlaceholders()).containsExactly("{{dept}}");
        }
    }

    @Nested
    @DisplayName("RELATION — 관계형 형태")
    class Relation {

        @Test
        @DisplayName("테이블 참조가 파라미터 함수형으로 재작성되고 물리명 대소문자가 보존된다")
        void relationIsRewritten() {
            ShapeResult result = shape("SELECT * FROM mis_emp_info",
                    manifest("emp", "mis_emp_info", List.of(el("dept", "DEPT_NO")),
                            List.of(rule("relation", "mandatory", "{{a}}, {{b}}"))));

            assertThat(result.isApplied()).isTrue();
            assertThat(result.getShapedSql()).isEqualTo("SELECT * FROM mis_emp_info({{a}}, {{b}})");
            assertThat(result.getPlaceholders()).containsExactly("{{a}}", "{{b}}");
        }

        @Test
        @DisplayName("별칭과 스키마 접두가 제자리에 남는다")
        void aliasAndSchemaSurvive() {
            ShapeResult result = shape("SELECT * FROM ngek.v_emp AS e",
                    manifest("emp", "v_emp", List.of(el("dept", "DEPT_NO")),
                            List.of(rule("relation", "mandatory", "{{a}}"))));

            assertThat(result.getShapedSql()).isEqualTo("SELECT * FROM ngek.v_emp({{a}}) AS e");
        }

        @Test
        @DisplayName("같은 모델에 술어 규칙이 함께 있으면 파라미터가 인라인 뷰 안쪽에 들어간다")
        void parametersLandInsideTheInlineView() {
            // 순서가 뒤집히면 `v_emp WHERE 술어)({{a}})` 가 나온다 — 파라미터는 물리 주소의
            // 일부라 감싸이는 쪽에 있어야 한다.
            ShapeResult result = shape("SELECT * FROM v_emp",
                    manifest("emp", "v_emp", List.of(el("dept", "DEPT_NO")),
                            List.of(rule("relation", "mandatory", "{{a}}"),
                                    rule("where", "mandatory", "DEPT_NO = {{dept}}"))));

            assertThat(result.getShapedSql()).isEqualTo(
                    "SELECT * FROM (SELECT * FROM v_emp({{a}})"
                            + " WHERE (DEPT_NO = {{dept}})) v_emp");
        }

        @Test
        @DisplayName("같은 모델의 best-effort WHERE 가 건너뛰어져도 살아남는다")
        void relationSurvivesBestEffortSkip() {
            ShapeResult result = shape("SELECT * FROM v_emp",
                    manifest("emp", "v_emp", List.of(el("dept", "DEPT_NO")),
                            List.of(rule("relation", "mandatory", "{{a}}"),
                                    rule("where", "best_effort", "no_such_col = {{z}}"))));

            assertThat(result.isRejected()).isFalse();
            assertThat(result.isApplied()).isTrue();
            assertThat(result.getShapedSql()).contains("v_emp({{a}})").doesNotContain("{{z}}");
        }

        @Test
        @DisplayName("이름만 같은 CTE 참조에는 파라미터를 붙이지 않는다 — 붙이면 인라인 뷰 없이 객체를 직접 읽는다")
        void sameNamedCteGetsNoRelationForm() {
            String sql = "WITH v_emp AS (SELECT 1 AS id FROM other) SELECT * FROM v_emp";

            ShapeResult result = shape(sql,
                    manifest("emp", "v_emp", List.of(el("dept", "DEPT_NO")),
                            List.of(rule("relation", "mandatory", "{{a}}"),
                                    rule("where", "mandatory", "DEPT_NO = {{dept}}"))));

            assertThat(result.isApplied()).isFalse();
            assertThat(result.getShapedSql()).isEqualTo(sql);
        }

        @Test
        @DisplayName("CTE 본문이 읽는 같은 이름의 실테이블에는 세 형태가 한 자리에 겹친다")
        void realTableInsideSameNamedCteStillShaped() {
            ShapeResult result = shape("WITH v_emp AS (SELECT * FROM v_emp) SELECT * FROM v_emp",
                    manifest("emp", "v_emp", List.of(el("dept", "DEPT_NO")),
                            List.of(rule("relation", "mandatory", "{{a}}"),
                                    rule("where", "mandatory", "DEPT_NO = {{dept}}"))));

            assertThat(result.getShapedSql()).isEqualTo(
                    "WITH v_emp AS (SELECT * FROM (SELECT * FROM v_emp({{a}})"
                            + " WHERE (DEPT_NO = {{dept}})) v_emp) SELECT * FROM v_emp");
        }
    }

    @Nested
    @DisplayName("원문 보존")
    class SourcePreservation {

        @Test
        @DisplayName("주입한 자리 밖은 글자 하나 바뀌지 않는다 — 주석·철자·서식")
        void everythingElseSurvivesByteForByte() {
            String sql = """
                    SELECT  NVL(name, 'x')  /* 유지 */,
                            amt
                    FROM    mis_emp_info    -- 꼬리
                    WHERE   amt > 0""";

            ShapeResult result = shape(sql,
                    manifest("emp", "mis_emp_info", List.of(el("dept", "DEPT_NO")),
                            List.of(rule("where", "mandatory", "DEPT_NO = {{dept}}"))));

            assertThat(result.getShapedSql())
                    .contains("NVL(")
                    .contains("/* 유지 */")
                    .contains("-- 꼬리")
                    .contains("WHERE   amt > 0")
                    // 재생성이었다면 물리 테이블명 대소문자가 깨졌다(MIS_EMP_INFO).
                    .contains("mis_emp_info")
                    .doesNotContain("MIS_EMP_INFO");
            assertThat(result.getShapedSql().lines().count()).isEqualTo(sql.lines().count());
        }

        @Test
        @DisplayName("적용할 규칙이 없으면 원본 그대로다")
        void noRulesMeansNoChange() {
            String sql = "SELECT * FROM  other  /* 그대로 */";
            Map<String, Object> empty = Map.of("semantic_tables", List.of(Map.of(
                            "name", "other", "node_relation", Map.of("alias", "other"),
                            "columns", List.of(), "access_rules", List.of())),
                    "expressions", List.of());

            ShapeResult result = shape(sql, empty);

            assertThat(result.isApplied()).isFalse();
            assertThat(result.isRejected()).isFalse();
            assertThat(result.getShapedSql()).isEqualTo(sql);
        }

        @Test
        @DisplayName("규칙이 있어도 그 모델을 안 짚은 질의는 그대로다")
        void unrelatedQueryIsUntouched() {
            String sql = "SELECT * FROM other_table";

            ShapeResult result = shape(sql, deptRule());

            assertThat(result.isApplied()).isFalse();
            assertThat(result.getShapedSql()).isEqualTo(sql);
        }
    }

    @Nested
    @DisplayName("주입된 규칙 보고")
    class AppliedRules {

        @Test
        @DisplayName("실제로 주입된 규칙만, 같은 규칙은 한 번만 담는다")
        void onlyWhatWasActuallyInjected() {
            ShapeResult result = shape(
                    "SELECT * FROM (SELECT id FROM emp_info) x JOIN emp_info y ON x.id = y.id",
                    manifest("emp", "emp_info", List.of(el("dept", "DEPT_NO")),
                            List.of(rule("where", "mandatory", "DEPT_NO = {{dept}}"),
                                    rule("where", "best_effort", "no_such_col = {{z}}"))));

            // 두 자리에 붙지만 술어가 수식 없이 같은 문자열이라 한 건이다 — 읽는 쪽이 알아야
            // 하는 건 "무엇이 덧붙었나" 이지 "몇 군데 붙었나" 가 아니다.
            assertThat(result.getAppliedRules()).hasSize(1);
            assertThat(result.getAppliedRules().get(0).type()).isEqualTo("where");
            assertThat(result.getAppliedRules().get(0).table()).isEqualTo("emp_info");
            assertThat(result.getAppliedRules().get(0).expression())
                    .isEqualTo("DEPT_NO = {{dept}}");
        }

        @Test
        @DisplayName("한 semantic table 을 자리마다 다르게 표기해도 등록된 규칙 하나는 한 건이다")
        void oneRuleOnceWhateverTheSpelling() {
            ShapeResult result = shape(
                    "SELECT * FROM emp_info a WHERE EXISTS (SELECT 1 FROM EMP_INFO b WHERE b.id = a.id)",
                    manifest("emp", "emp_info", List.of(el("id", "id"), el("dept", "DEPT_NO")),
                            List.of(rule("where", "mandatory", "DEPT_NO = {{dept}}"),
                                    rule("column", "mandatory", "id, DEPT_NO"))));

            assertThat(result.isApplied()).isTrue();
            assertThat(result.getAppliedRules())
                    .extracting(AccessShaper.AppliedRule::type)
                    .containsExactly("where", "column");
        }
    }

    /**
     * 게이트가 규칙을 못 알아보면 예외도 경고도 없이 무필터 SQL 이 그대로 실행된다 — 셰이핑 자체가
     * 맞아도 여기서 새면 아무 소용이 없다. 그래서 <b>게이트가 인정하는 모양 = 셰이핑이 읽는 모양</b>
     * 을 따로 잠근다.
     */
    @Nested
    @DisplayName("파싱 건너뛰기 게이트")
    class SkipGate {

        private AccessShaper shaperOf(Map<String, Object> manifest) {
            return new AccessShaper(new SemanticLayerLoader(null, null) {
                @Override
                public Map<String, Object> loadSemanticLayer() {
                    return manifest;
                }
            }, "postgres");
        }

        @Test
        @DisplayName("규칙이 실린 manifest 는 게이트를 통과해 실제로 셰이핑된다")
        void manifestWithRulesIsShaped() {
            ShapeResult result = shaperOf(
                    manifest("emp", "emp_info", List.of(el("dept", "DEPT_NO")),
                            List.of(rule("where", "mandatory", "DEPT_NO = {{dept}}"))))
                    .applyAccessRules("SELECT * FROM emp_info");

            assertThat(result.isApplied()).isTrue();
            assertThat(result.getShapedSql())
                    .isEqualTo("SELECT * FROM (SELECT * FROM emp_info WHERE (DEPT_NO = {{dept}})) emp_info");
        }

        @Test
        @DisplayName("규칙이 없는 배포는 파싱조차 하지 않는다 — 원본 그대로")
        void manifestWithoutRulesSkipsParsing() {
            String sql = "SELECT * FROM emp_info";

            ShapeResult result = shaperOf(
                    manifest("emp", "emp_info", List.of(el("dept", "DEPT_NO")), List.of()))
                    .applyAccessRules(sql);

            assertThat(result.isApplied()).isFalse();
            assertThat(result.isRejected()).isFalse();
            assertThat(result.getShapedSql()).isEqualTo(sql);
        }
    }

    /** 열 Access Rule 이 걸린 모델 — 4개 컬럼 중 무엇을 보일지는 filler 가 정한다. */
    @SafeVarargs
    private static Map<String, Object> assetsWith(Map<String, Object>... rules) {
        return manifest("assets", "assets",
                List.of(el("asset_code", "ASSET_CODE"), el("model_id", "MODEL_ID"),
                        el("status", "STATUS"), el("purchase_amount", "PURCHASE_AMOUNT")),
                List.of(rules));
    }

    @Nested
    @DisplayName("COLUMN — 인라인 뷰의 투영 목록")
    class ColumnProjection {

        @Test
        @DisplayName("규칙이 열 권한 하나뿐이어도 인라인 뷰가 생기고 그 SELECT 를 채운다")
        void columnRuleAloneCreatesTheView() {
            // 술어 규칙에 종속되지 않는다 — 인라인 뷰는 "규칙이 하나라도 걸리면 감싼다" 는
            // 단일 site 이고, 열 권한은 그 뷰의 투영 자리를 쓴다.
            ShapeResult result = shape("SELECT * FROM assets",
                    assetsWith(rule("column", "mandatory", "{{cols}}")));

            assertThat(result.isApplied()).isTrue();
            assertThat(result.isRejected()).isFalse();
            assertThat(result.getShapedSql())
                    .isEqualTo("SELECT * FROM (SELECT {{cols}} FROM assets) assets");
            assertThat(result.getPlaceholders()).containsExactly("{{cols}}");
        }

        @Test
        @DisplayName("술어 규칙과 겹치면 같은 뷰의 SELECT 와 WHERE 를 각각 채운다")
        void columnAndWhereShareOneView() {
            ShapeResult result = shape("SELECT * FROM assets",
                    assetsWith(rule("column", "mandatory", "{{cols}}"),
                            rule("where", "mandatory", "STATUS = {{status}}")));

            assertThat(result.getShapedSql()).isEqualTo(
                    "SELECT * FROM (SELECT {{cols}} FROM assets"
                            + " WHERE (STATUS = {{status}})) assets");
            assertThat(result.getPlaceholders()).containsExactly("{{cols}}", "{{status}}");
        }

        @Test
        @DisplayName("관계형 형태와 겹치면 파라미터가 뷰 안쪽 FROM 에 붙는다")
        void columnAndRelation() {
            ShapeResult result = shape("SELECT * FROM assets",
                    assetsWith(rule("column", "mandatory", "{{cols}}"),
                            rule("relation", "mandatory", "{{p1}}, {{p2}}")));

            assertThat(result.getShapedSql()).isEqualTo(
                    "SELECT * FROM (SELECT {{cols}} FROM assets({{p1}}, {{p2}})) assets");
        }

        @Test
        @DisplayName("셋이 겹치면 한 자리에서 투영·물리주소·술어가 모두 만난다")
        void allThreeMeetAtOneSite() {
            ShapeResult result = shape("SELECT * FROM assets",
                    assetsWith(rule("column", "mandatory", "{{cols}}"),
                            rule("where", "mandatory", "STATUS = {{status}}"),
                            rule("relation", "mandatory", "{{p1}}, {{p2}}")));

            assertThat(result.getShapedSql()).isEqualTo(
                    "SELECT * FROM (SELECT {{cols}} FROM assets({{p1}}, {{p2}})"
                            + " WHERE (STATUS = {{status}})) assets");
            assertThat(result.getPlaceholders())
                    .containsExactly("{{cols}}", "{{p1}}", "{{p2}}", "{{status}}");
        }

        @Test
        @DisplayName("리터럴 목록은 모델의 실제 표기로 보정돼 들어가고 placeholder 를 안 남긴다")
        void literalListIsCaseCorrected() {
            // 리터럴형은 filler 없는 배포에서도 쓴다 — placeholder 게이트를 통과하므로
            // 제한 컬럼과 무관한 질의는 결과 컬럼만 조용히 좁혀진 채 실행된다.
            ShapeResult result = shape("SELECT * FROM assets",
                    assetsWith(rule("column", "mandatory", "asset_code, status")));

            assertThat(result.getShapedSql())
                    .isEqualTo("SELECT * FROM (SELECT ASSET_CODE, STATUS FROM assets) assets");
            assertThat(result.getPlaceholders()).isEmpty();
        }

        @Test
        @DisplayName("placeholder 와 리터럴을 섞어 쓸 수 있다")
        void placeholderAndLiteralMix() {
            ShapeResult result = shape("SELECT * FROM assets",
                    assetsWith(rule("column", "mandatory", "{{cols}} , asset_code")));

            assertThat(result.getShapedSql())
                    .isEqualTo("SELECT * FROM (SELECT {{cols}}, ASSET_CODE FROM assets) assets");
            assertThat(result.getPlaceholders()).containsExactly("{{cols}}");
        }

        @Test
        @DisplayName("주입된 규칙 목록에 column 자리가 그대로 드러난다")
        void appliedRuleCarriesTheColumnType() {
            ShapeResult result = shape("SELECT * FROM assets",
                    assetsWith(rule("column", "mandatory", "{{cols}}")));

            assertThat(result.getAppliedRules()).hasSize(1);
            assertThat(result.getAppliedRules().get(0).type()).isEqualTo("column");
            assertThat(result.getAppliedRules().get(0).table()).isEqualTo("assets");
            assertThat(result.getAppliedRules().get(0).expression()).isEqualTo("{{cols}}");
        }
    }

    /**
     * 목록을 아는 규칙(리터럴형)에 한해, 본문이 가려질 컬럼을 짚었는지 <b>실행 전에</b> 판정한다.
     *
     * <p>안 잡으면 그 SQL 은 DB 까지 가서 이름 해소 실패로 죽고, 그 신호는 읽는 쪽에 권한이 아니라
     * 도구 실패로 보인다 — 스키마에 버젓이 있는 이름이 없다는 말이라 원인 레이어를 짚지 못하고
     * 같은 SQL 을 고쳐 쓰는 루프를 돈다.
     *
     * <p><b>거짓 양성이 없는 것이 이 판정의 계약이다</b> — 모델 컬럼이면서 뷰 출력에 없는 이름만
     * 잡는다. 오타를 권한 거부라고 부르면 고칠 수 있는 것을 고칠 수 없는 것으로 바꿔 말하게 된다.
     * 반대로 거짓 음성(소스가 여럿인 블록의 무수식 컬럼 · placeholder 형)은 남기고 실행 시점
     * 신호로 넘긴다 — 스키마 없이 소속을 단정하거나 filler 의 목록을 넘겨짚는 쪽이 더 나쁘다.
     */
    @Nested
    @DisplayName("COLUMN — 목록 밖 컬럼 참조는 실행 전에 거부한다")
    class DeniedColumnReferences {

        private static final Map<String, Object> LIST = Map.of("type", "column",
                "enforcement", "mandatory", "expression", "asset_code, status");

        @Test
        @DisplayName("수식된 목록 밖 컬럼을 짚으면 거부하고 어느 참조인지 돌려준다")
        void qualifiedReferenceOutsideTheListIsRejected() {
            ShapeResult result = shape(
                    "SELECT a.ASSET_CODE FROM assets a WHERE a.PURCHASE_AMOUNT > 100", assetsWith(LIST));

            assertThat(result.isRejected()).isTrue();
            assertThat(result.getDeniedColumns()).containsExactly("assets.purchase_amount");
            assertThat(result.getReason()).contains("열람 권한이 없는 컬럼");
        }

        @Test
        @DisplayName("소스가 하나뿐인 블록에서는 무수식 참조도 잡는다")
        void unqualifiedReferenceIsResolvedWhenTheBlockHasOneSource() {
            ShapeResult result = shape(
                    "SELECT ASSET_CODE FROM assets ORDER BY PURCHASE_AMOUNT", assetsWith(LIST));

            assertThat(result.isRejected()).isTrue();
            assertThat(result.getDeniedColumns()).containsExactly("assets.purchase_amount");
        }

        @Test
        @DisplayName("정렬·그룹·HAVING 이 짚은 같은 SELECT 의 출력 별칭은 숨긴 컬럼과 이름이 같아도 위반이 아니다")
        void outputAliasSharingAHiddenColumnNameIsNotAViolation() {
            // DB 는 그 이름을 별칭으로 풀어 숨긴 컬럼을 건드리지 않는다 — 막으면 거짓 양성이다.
            for (String sql : List.of(
                    "SELECT COUNT(ASSET_CODE) AS PURCHASE_AMOUNT FROM assets ORDER BY PURCHASE_AMOUNT",
                    "SELECT STATUS AS PURCHASE_AMOUNT, COUNT(*) FROM assets GROUP BY PURCHASE_AMOUNT",
                    "SELECT COUNT(ASSET_CODE) AS PURCHASE_AMOUNT FROM assets HAVING PURCHASE_AMOUNT > 1")) {
                ShapeResult result = shape(sql, assetsWith(LIST));

                assertThat(result.isRejected()).as(sql).isFalse();
                assertThat(result.getDeniedColumns()).as(sql).isEmpty();
            }
        }

        @Test
        @DisplayName("별칭과 이름이 같아도 WHERE 의 무수식 참조는 숨긴 컬럼으로 잡는다")
        void hiddenColumnInWhereIsCaughtEvenWhenAnAliasSharesItsName() {
            ShapeResult result = shape(
                    "SELECT ASSET_CODE AS PURCHASE_AMOUNT FROM assets WHERE PURCHASE_AMOUNT > 100",
                    assetsWith(LIST));

            assertThat(result.isRejected()).isTrue();
            assertThat(result.getDeniedColumns()).containsExactly("assets.purchase_amount");
        }

        @Test
        @DisplayName("값을 안 뽑고 조건으로만 훑는 우회도 같은 자리에서 막힌다")
        void conditionOnlyProbeIsRejectedToo() {
            // Masking 이 아니라 투영 제한을 고른 이유가 이것이다 — 이분탐색으로 값을 알아내는 경로.
            ShapeResult result = shape(
                    "SELECT ASSET_CODE FROM assets WHERE PURCHASE_AMOUNT BETWEEN 400000 AND 500000",
                    assetsWith(LIST));

            assertThat(result.isRejected()).isTrue();
        }

        @Test
        @DisplayName("목록 안 컬럼만 짚으면 평소대로 셰이핑된다")
        void referencesInsideTheListPassThrough() {
            ShapeResult result = shape("SELECT ASSET_CODE FROM assets WHERE STATUS = 'A'",
                    assetsWith(LIST));

            assertThat(result.isRejected()).isFalse();
            assertThat(result.getShapedSql()).isEqualTo(
                    "SELECT ASSET_CODE FROM (SELECT ASSET_CODE, STATUS FROM assets) assets"
                            + " WHERE STATUS = 'A'");
        }

        @Test
        @DisplayName("본문의 별표는 위반이 아니다 — 좁혀진 뷰에 대해 전개된다")
        void starIsNotAViolation() {
            ShapeResult result = shape("SELECT * FROM assets", assetsWith(LIST));

            assertThat(result.isRejected()).isFalse();
            assertThat(result.getDeniedColumns()).isEmpty();
        }

        @Test
        @DisplayName("모델에 없는 이름(오타)은 권한 거부로 부르지 않는다")
        void typosAreNotCalledPermissionDenials() {
            // 오타는 DB 가 문법 오류로 죽이는 쪽이 맞다 — 권한 거부로 부르면 고칠 수 있는 것을
            // 고칠 수 없는 것으로 바꿔 말하게 되고, 읽는 쪽이 이름을 고쳐 볼 생각을 못 한다.
            ShapeResult result = shape("SELECT a.ASSET_CODEE FROM assets a", assetsWith(LIST));

            assertThat(result.isRejected()).isFalse();
            assertThat(result.getDeniedColumns()).isEmpty();
        }

        @Test
        @DisplayName("placeholder 형은 판정하지 않는다 — 목록이 filler 몫이라 알 수 없다")
        void placeholderListIsNotJudged() {
            ShapeResult result = shape("SELECT a.PURCHASE_AMOUNT FROM assets a",
                    assetsWith(rule("column", "mandatory", "{{cols}}")));

            assertThat(result.isRejected()).isFalse();
            assertThat(result.getShapedSql())
                    .isEqualTo("SELECT a.PURCHASE_AMOUNT FROM (SELECT {{cols}} FROM assets) a");
        }

        @Test
        @DisplayName("리터럴에 placeholder 가 섞이면 그 모델 전체를 판정하지 않는다")
        void mixedListFallsBackToRuntime() {
            ShapeResult result = shape("SELECT a.PURCHASE_AMOUNT FROM assets a",
                    assetsWith(rule("column", "mandatory", "{{cols}}, asset_code")));

            assertThat(result.isRejected()).isFalse();
        }

        @Test
        @DisplayName("소스가 여럿인 블록의 무수식 참조는 판정하지 않는다 — 스키마 없이 소속을 못 정한다")
        void unqualifiedReferenceInAJoinIsLeftToRuntime() {
            ShapeResult result = shape(
                    "SELECT PURCHASE_AMOUNT FROM assets a JOIN owners o ON a.ASSET_CODE = o.ASSET_CODE",
                    assetsWith(LIST));

            assertThat(result.isRejected()).isFalse();
            assertThat(result.getDeniedColumns()).isEmpty();
        }

        @Test
        @DisplayName("판정하지 못한 참조를 위해 아는 목록이 가린 이름을 실행 시점에 넘긴다")
        void knownListCarriesItsHiddenNamesToExecution() {
            ShapeResult result = shape(
                    "SELECT PURCHASE_AMOUNT FROM assets a JOIN owners o ON a.ASSET_CODE = o.ASSET_CODE",
                    assetsWith(LIST));

            assertThat(result.getKnownColumnLists()).singleElement().satisfies(known -> {
                assertThat(known.rule().type()).isEqualTo("column");
                assertThat(known.hiddenNames()).contains("purchase_amount", "model_id")
                        .doesNotContain("asset_code", "status");
                // 실행 시점 번역이 실행 전 판정과 같은 표기로 그 컬럼을 짚는다
                assertThat(known.hiddenReferences()).containsEntry("purchase_amount", "assets.purchase_amount");
            });
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {"asset_code, upper(status)", "{{cols}}"})
        @DisplayName("별칭 없는 식이나 채우지 못한 자리가 섞인 목록은 아는 목록이 아니다 — 실행 시점에 이름을 가리지 않고 번역한다")
        void listWithAnUnnamedElementIsNotKnown(String expression) {
            ShapeResult result = shape("SELECT a.PURCHASE_AMOUNT FROM assets a",
                    assetsWith(rule("column", "mandatory", expression)));

            assertThat(result.isRejected()).isFalse();
            assertThat(result.getAppliedRules()).isNotEmpty();
            assertThat(result.getKnownColumnLists()).isEmpty();
        }

        @Test
        @DisplayName("별칭이 붙은 목록은 별칭만 보인다 — 원래 이름 참조는 막힌다")
        void aliasedProjectionExposesOnlyTheAlias() {
            Map<String, Object> aliased = rule("column", "mandatory", "asset_code AS code, status");

            assertThat(shape("SELECT a.code FROM assets a", assetsWith(aliased)).isRejected())
                    .isFalse();
            ShapeResult denied = shape("SELECT a.ASSET_CODE FROM assets a", assetsWith(aliased));
            assertThat(denied.isRejected()).isTrue();
            assertThat(denied.getDeniedColumns()).containsExactly("assets.asset_code");
        }

        @Test
        @DisplayName("서브쿼리 안의 참조도 그 블록의 소스로 해소해 잡는다")
        void referencesInsideSubqueriesAreJudgedToo() {
            ShapeResult result = shape(
                    "SELECT x.ASSET_CODE FROM (SELECT ASSET_CODE, PURCHASE_AMOUNT FROM assets) x",
                    assetsWith(LIST));

            assertThat(result.isRejected()).isTrue();
            assertThat(result.getDeniedColumns()).containsExactly("assets.purchase_amount");
        }
    }

    /**
     * 규칙이 여럿이면 목록이 겹치는 것이 정상이다 — 공통 키 컬럼은 어느 목록에나 들어간다.
     * 겹친 채로 이으면 뷰에 같은 이름이 두 번 생겨 바깥 본문의 그 컬럼 참조가 ambiguous 로
     * 죽는다. 유출이 아니라 <b>무증상 실행 실패</b>라 운영자가 원인을 짚을 단서가 없다.
     *
     * <p>거부가 아니라 접는 쪽인 이유: 목록의 의미는 "보이는 컬럼의 집합" 이라 중복에 의미가
     * 없다. 거부하면 정당한 설정(두 규칙이 공통 컬럼을 함께 나열)이 막히는데, 그것을 막아서
     * 얻는 안전이 없다.
     */
    @Nested
    @DisplayName("COLUMN — 겹치는 목록은 접는다")
    class OverlappingProjectionsAreFolded {

        @Test
        @DisplayName("두 규칙이 같은 컬럼을 나열하면 투영에 한 번만 들어간다")
        void duplicateAcrossRulesAppearsOnce() {
            ShapeResult result = shape("SELECT assets.ASSET_CODE FROM assets",
                    assetsWith(rule("column", "mandatory", "asset_code, status"),
                            rule("column", "mandatory", "asset_code, model_id")));

            assertThat(result.getShapedSql()).isEqualTo(
                    "SELECT assets.ASSET_CODE FROM (SELECT ASSET_CODE, STATUS, MODEL_ID"
                            + " FROM assets) assets");
        }

        @Test
        @DisplayName("대소문자만 다른 중복도 접힌다 — 표기 보정이 먼저 걸린다")
        void caseVariantsFoldTogether() {
            ShapeResult result = shape("SELECT * FROM assets",
                    assetsWith(rule("column", "mandatory", "asset_code"),
                            rule("column", "mandatory", "ASSET_CODE")));

            assertThat(result.getShapedSql())
                    .isEqualTo("SELECT * FROM (SELECT ASSET_CODE FROM assets) assets");
        }

        @Test
        @DisplayName("한 규칙 안의 중복도 접힌다")
        void duplicateWithinOneRuleFolds() {
            ShapeResult result = shape("SELECT * FROM assets",
                    assetsWith(rule("column", "mandatory", "asset_code, status, asset_code")));

            assertThat(result.getShapedSql())
                    .isEqualTo("SELECT * FROM (SELECT ASSET_CODE, STATUS FROM assets) assets");
        }

        @Test
        @DisplayName("같은 placeholder 가 두 번 실려도 한 번만 펼쳐진다")
        void duplicatePlaceholderFolds() {
            // 같은 토큰은 filler 가 같은 목록으로 채운다 — 두 번 두면 그 목록이 통째로 겹친다.
            ShapeResult result = shape("SELECT * FROM assets",
                    assetsWith(rule("column", "mandatory", "{{cols}}"),
                            rule("column", "mandatory", "{{cols}}")));

            assertThat(result.getShapedSql())
                    .isEqualTo("SELECT * FROM (SELECT {{cols}} FROM assets) assets");
            assertThat(result.getPlaceholders()).containsExactly("{{cols}}");
        }

        @Test
        @DisplayName("자기 이름으로 수식한 컬럼과 무수식 컬럼도 접힌다 — 뷰 안에서 같은 컬럼이다")
        void selfQualifiedAndUnqualifiedFoldTogether() {
            ShapeResult result = shape("SELECT * FROM assets",
                    assetsWith(rule("column", "mandatory", "assets.asset_code, status"),
                            rule("column", "mandatory", "asset_code")));

            assertThat(result.getShapedSql())
                    .isEqualTo("SELECT * FROM (SELECT ASSET_CODE, STATUS FROM assets) assets");
        }

        @Test
        @DisplayName("별칭이 붙어 출력 이름이 갈리면 접지 않는다 — 정당한 별개 투영이다")
        void aliasedProjectionIsNotFolded() {
            ShapeResult result = shape("SELECT * FROM assets",
                    assetsWith(rule("column", "mandatory", "asset_code"),
                            rule("column", "mandatory", "asset_code AS code")));

            assertThat(result.getShapedSql()).isEqualTo(
                    "SELECT * FROM (SELECT ASSET_CODE, ASSET_CODE AS code FROM assets) assets");
        }
    }

    /**
     * 투영 목록은 quvi-data 가 인라인 뷰를 찍을 때 만드는 텍스트 하나뿐이다. 파싱된 트리에서 별표를
     * 찾아 바꾸는 구현이면 {@code COUNT(*)} 안의 별표까지 잡혀 {@code COUNT({{cols}})} 가 되고,
     * 그 SQL 은 문법이 깨진 채로 DB 에 나간다.
     */
    @Nested
    @DisplayName("COLUMN — 사용자 본문은 글자 하나 안 바뀐다")
    class UserBodyIsNeverProjected {

        @Test
        @DisplayName("COUNT(*) 와 사용자 SELECT 목록의 별표는 그대로다")
        void countStarAndUserProjectionsSurvive() {
            ShapeResult result = shape(
                    "SELECT COUNT(*), a.* FROM assets a WHERE a.STATUS = 'X'",
                    assetsWith(rule("column", "mandatory", "{{cols}}")));

            assertThat(result.getShapedSql()).isEqualTo(
                    "SELECT COUNT(*), a.* FROM (SELECT {{cols}} FROM assets) a"
                            + " WHERE a.STATUS = 'X'");
        }

        @Test
        @DisplayName("중첩 SELECT 의 별표도 그대로다 — 바뀌는 것은 quvi 가 새로 찍은 뷰뿐")
        void nestedSelectStarSurvives() {
            ShapeResult result = shape("SELECT * FROM (SELECT * FROM assets) x",
                    assetsWith(rule("column", "mandatory", "{{cols}}")));

            assertThat(result.getShapedSql()).isEqualTo(
                    "SELECT * FROM (SELECT * FROM (SELECT {{cols}} FROM assets) assets) x");
        }

        @Test
        @DisplayName("SELECT e.* 는 최상위 투영이 Star 가 아니라 Column 인데 그것도 그대로다")
        void qualifiedStarSurvives() {
            ShapeResult result = shape("SELECT e.* FROM assets e",
                    assetsWith(rule("column", "mandatory", "{{cols}}")));

            assertThat(result.getShapedSql())
                    .isEqualTo("SELECT e.* FROM (SELECT {{cols}} FROM assets) e");
        }

        @Test
        @DisplayName("같은 테이블이 여러 번 나오면 인스턴스마다 같은 목록이 들어간다")
        void selfJoinGetsTheSameListOnBothSides() {
            // 정의된 동작이다 — 규칙은 모델에 걸리고 인스턴스는 쿼리가 만든다. 인스턴스별로 다른
            // 컬럼 제한은 이 형태로 표현되지 않는다(행 권한도 같다).
            ShapeResult result = shape(
                    "SELECT 1 FROM assets a JOIN assets b ON a.id = b.id",
                    assetsWith(rule("column", "mandatory", "{{cols}}")));

            assertThat(result.getShapedSql()).isEqualTo(
                    "SELECT 1 FROM (SELECT {{cols}} FROM assets) a"
                            + " JOIN (SELECT {{cols}} FROM assets) b ON a.id = b.id");
            assertThat(result.getPlaceholders()).containsExactly("{{cols}}");
        }
    }

    @Nested
    @DisplayName("COLUMN — 등록 검증과 enforcement")
    class ColumnEnforcement {

        @Test
        @DisplayName("없는 컬럼을 짚으면 쿼리를 거부한다 — WHERE 규칙과 같은 검증")
        void unknownColumnIsRejected() {
            ShapeResult result = shape("SELECT * FROM assets",
                    assetsWith(rule("column", "mandatory", "no_such_col")));

            assertThat(result.isRejected()).isTrue();
            assertThat(result.isApplied()).isFalse();
            assertThat(result.getInvalidColumns()).containsExactly("no_such_col");
            assertThat(result.getShapedSql()).isEqualTo("SELECT * FROM assets");
        }

        @Test
        @DisplayName("semantic table 이름으로 수식한 목록은 수식을 떼고 꽂힌다 — 뷰 안에 그 이름이 없다")
        void semanticTableQualifierIsDropped() {
            ShapeResult result = shape("SELECT * FROM asset_info",
                    manifest("assets", "asset_info",
                            List.of(el("asset_code", "ASSET_CODE"), el("status", "STATUS"),
                                    el("purchase_amount", "PURCHASE_AMOUNT")),
                            List.of(rule("column", "mandatory", "assets.ASSET_CODE, asset_info.status"))));

            assertThat(result.isRejected()).isFalse();
            assertThat(result.getShapedSql())
                    .isEqualTo("SELECT * FROM (SELECT ASSET_CODE, STATUS FROM asset_info) asset_info");
        }

        @Test
        @DisplayName("쿼리 쪽 별칭으로 수식돼 있으면 거부한다 — 인라인 뷰 안에 그 이름이 없다")
        void queryAliasQualifierIsRejected() {
            ShapeResult result = shape("SELECT * FROM assets b",
                    assetsWith(rule("column", "mandatory", "b.ASSET_CODE")));

            assertThat(result.isRejected()).isTrue();
            assertThat(result.getReason()).contains("b");
        }

        @Test
        @DisplayName("best_effort 로 저장돼 있어도 건너뛰지 않는다 — 원본이 그대로 나가는 경로가 없다")
        void bestEffortIsStillMandatory() {
            // 건너뛰면 SQL 은 valid 한 채 제한 컬럼이 그대로 나간다 — "적용 못 하면 그냥 노출"
            // 이라 best-effort 가 권한으로 성립하지 않는다(WHERE 규칙과 비대칭).
            ShapeResult result = shape("SELECT * FROM assets",
                    assetsWith(rule("column", "best_effort", "no_such_col")));

            assertThat(result.isRejected()).isTrue();
            assertThat(result.isApplied()).isFalse();
            assertThat(result.getShapedSql()).isEqualTo("SELECT * FROM assets");
        }

        @Test
        @DisplayName("감쌀 자리를 못 잡으면 거부한다 — 못 건 채 통과시키지 않는다")
        void unwrappableSourceIsRejected() {
            // 이미 테이블 함수형인 참조는 이름 자리를 못 잡는다. 열 권한은 항상 mandatory 라
            // 그 자리에서 거부로 떨어져야 한다.
            ShapeResult result = shape("SELECT * FROM assets(1)",
                    assetsWith(rule("column", "mandatory", "{{cols}}")));

            assertThat(result.isRejected()).isTrue();
            assertThat(result.isApplied()).isFalse();
            assertThat(result.getShapedSql()).isEqualTo("SELECT * FROM assets(1)");
        }
    }

    /**
     * sentinel 은 따옴표 붙은 문자열 리터럴이라 투영 자리에서도 파싱된다 — 그것이 이 형태가 방언
     * 분기 없이 성립하는 근거다. 어느 방언이 투영 자리의 리터럴을 다르게 읽으면 여기서 깨진다.
     */
    @Nested
    @DisplayName("COLUMN — 투영 자리 sentinel 파싱")
    class ProjectionSentinelAcrossDialects {

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {"postgres", "oracle", "mysql", "bigquery"})
        void placeholderParsesInTheProjectionSlot(String dialect) {
            ShapeResult result = AccessShaper.shape("SELECT * FROM assets", dialect,
                    assetsWith(rule("column", "mandatory", "{{cols}}"),
                            rule("where", "mandatory", "STATUS = {{status}}")));

            assertThat(result.isSuccess()).isTrue();
            assertThat(result.isRejected()).isFalse();
            assertThat(result.getShapedSql()).isEqualTo(
                    "SELECT * FROM (SELECT {{cols}} FROM assets"
                            + " WHERE (STATUS = {{status}})) assets");
        }
    }

    /**
     * bigquery 의 {@code `proj.ds.tbl`} 은 백틱 한 덩이가 세 칸으로 갈린다. 갈린 이름이 원문 자리를 잃으면 감쌀 자리가
     * 없어 mandatory 는 거부되고 best-effort 는 조용히 빠졌다(행이 그대로 나간다). DB 탐색의 미리보기·내보내기가 이
     * 모양으로 테이블을 적는다.
     */
    @Nested
    @DisplayName("BigQuery 백틱 경로 — 토큰 하나를 통째로 감싼다")
    class BigQueryPathToken {

        private ShapeResult shapeBq(String sql, String enforcement) {
            return AccessShaper.shape(sql, "bigquery",
                    manifest("emp", "emp_info", List.of(el("dept", "DEPT_NO")),
                            List.of(rule("where", enforcement, "DEPT_NO = {{dept}}"))));
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {"mandatory", "best_effort"})
        void wholeTokenIsWrapped(String enforcement) {
            ShapeResult result = shapeBq("SELECT * FROM `proj.ds.emp_info`", enforcement);

            assertThat(result.isRejected()).isFalse();
            assertThat(result.isApplied()).isTrue();
            assertThat(result.getShapedSql()).isEqualTo(
                    "SELECT * FROM (SELECT * FROM `proj.ds.emp_info` WHERE (DEPT_NO = {{dept}})) `emp_info`");
        }

        @Test
        @DisplayName("별칭이 있으면 별칭이 밖에 남는다")
        void aliasStaysOutside() {
            assertThat(shapeBq("SELECT e.DEPT_NO FROM `proj.ds.emp_info` e", "mandatory").getShapedSql())
                    .isEqualTo("SELECT e.DEPT_NO FROM (SELECT * FROM `proj.ds.emp_info`"
                            + " WHERE (DEPT_NO = {{dept}})) e");
        }

        @Test
        @DisplayName("백틱 안 경로와 칸마다 인용한 경로가 같은 자리를 감싼다")
        void mixedQuotingIsWrappedFromTheLeftmostPart() {
            assertThat(shapeBq("SELECT * FROM proj.`ds.emp_info` x", "mandatory").getShapedSql())
                    .isEqualTo("SELECT * FROM (SELECT * FROM proj.`ds.emp_info`"
                            + " WHERE (DEPT_NO = {{dept}})) x");
        }
    }

    /**
     * Purpose: incident — 2026-08 #1176 이전, WHERE 규칙과 RELATION 규칙을 함께 걸면 별칭 없는
     * SELECT 에서 {@code WHERE (...)(args)} 형태의 문법 깨진 SQL 이 나왔다. 두 재작성이 테이블
     * 이름 끝이라는 같은 지점에 편집을 얹는데 순서가 뒤집혀 있던 것이 원인이고, 파라미터는 인라인
     * 뷰 <b>안쪽</b>에 있어야 한다. #1176 이 주입 방식을 바꾸며 소멸했고 여기서 다섯 형태로 잠근다.
     */
    @Nested
    @DisplayName("편집 순서 — where + relation 이 같은 지점에서 만난다")
    class EditOrderAtTheSameOffset {

        private Map<String, Object> whereAndRelation() {
            return manifest("emp", "emp_info", List.of(el("dept", "DEPT_NO")),
                    List.of(rule("where", "mandatory", "DEPT_NO = {{dept}}"),
                            rule("relation", "mandatory", "{{a}}, {{b}}")));
        }

        private String wrapped() {
            return "(SELECT * FROM emp_info({{a}}, {{b}}) WHERE (DEPT_NO = {{dept}})) emp_info";
        }

        @Test
        @DisplayName("SELECT *")
        void plainSelectStar() {
            assertThat(shape("SELECT * FROM emp_info", whereAndRelation()).getShapedSql())
                    .isEqualTo("SELECT * FROM " + wrapped());
        }

        @Test
        @DisplayName("GROUP BY")
        void groupBy() {
            assertThat(shape("SELECT DEPT_NO, COUNT(*) FROM emp_info GROUP BY DEPT_NO",
                    whereAndRelation()).getShapedSql())
                    .isEqualTo("SELECT DEPT_NO, COUNT(*) FROM " + wrapped() + " GROUP BY DEPT_NO");
        }

        @Test
        @DisplayName("ORDER BY")
        void orderBy() {
            assertThat(shape("SELECT DEPT_NO FROM emp_info ORDER BY DEPT_NO",
                    whereAndRelation()).getShapedSql())
                    .isEqualTo("SELECT DEPT_NO FROM " + wrapped() + " ORDER BY DEPT_NO");
        }

        @Test
        @DisplayName("CTE 본문")
        void cteBody() {
            assertThat(shape("WITH x AS (SELECT DEPT_NO FROM emp_info) SELECT * FROM x",
                    whereAndRelation()).getShapedSql())
                    .isEqualTo("WITH x AS (SELECT DEPT_NO FROM " + wrapped() + ") SELECT * FROM x");
        }

        @Test
        @DisplayName("서브쿼리")
        void subquery() {
            assertThat(shape("SELECT * FROM (SELECT DEPT_NO FROM emp_info) y",
                    whereAndRelation()).getShapedSql())
                    .isEqualTo("SELECT * FROM (SELECT DEPT_NO FROM " + wrapped() + ") y");
        }
    }

    @Nested
    @DisplayName("인자로 테이블을 읽는 함수 — 감쌀 자리가 없어 거부")
    class TableReadingFunctions {

        // incident: 2026-12-03 ClickHouse merge('db','t')·loop(db.t) 가 규칙 걸린 테이블을 규칙 없이 읽었다(#8885)
        private ShapeResult clickhouse(String sql, Map<String, Object> manifest) {
            return AccessShaper.shape(sql, "clickhouse", manifest);
        }

        @ParameterizedTest
        @ValueSource(strings = {
                "SELECT * FROM merge('db', 'emp_info')",
                "SELECT * FROM merge(REGEXP('emp.*'))",
                "SELECT * FROM loop(db.emp_info)",
                "SELECT * FROM dictionary('emp_info')",
                "SELECT * FROM mergeTreeIndex('db', 'emp_info')",
                "SELECT * FROM (SELECT * FROM merge('db', 'emp_info')) x",
                "SELECT * FROM dept d JOIN merge('db', 'emp_info') m ON d.id = m.id",
                "SELECT joinGet('db.emp_join', 'DEPT_NO', 1)",
                "SELECT dictGetString('emp_dict', 'DEPT_NO', toUInt64(1))"})
        @DisplayName("MANDATORY 규칙이 있으면 거부한다 — 이름을 안 쓰는 패턴 호출도")
        void rejectedWhenAMandatoryRuleExists(String sql) {
            ShapeResult result = clickhouse(sql, deptRule());

            assertThat(result.isRejected()).isTrue();
            assertThat(result.isApplied()).isFalse();
        }

        @Test
        @DisplayName("열 규칙·거부 규칙은 저장된 enforcement 와 무관하게 거부의 근거다")
        void columnAndDenyRulesCount() {
            assertThat(clickhouse("SELECT * FROM merge('db', 'emp_info')",
                    manifest("emp", "emp_info", List.of(el("dept", "DEPT_NO")),
                            List.of(rule("column", "best_effort", "DEPT_NO")))).isRejected()).isTrue();
            assertThat(clickhouse("SELECT * FROM merge('db', 'emp_info')",
                    manifest("emp", "emp_info", List.of(el("dept", "DEPT_NO")),
                            List.of(rule("deny", "mandatory", "{{role}} = 'admin'")))).isRejected())
                    .isTrue();
        }

        @Test
        @DisplayName("BEST_EFFORT 행 규칙뿐이면 건너뛰고 통과한다")
        void bestEffortOnlyPasses() {
            ShapeResult result = clickhouse("SELECT * FROM merge('db', 'emp_info')",
                    manifest("emp", "emp_info", List.of(el("dept", "DEPT_NO")),
                            List.of(rule("where", "best_effort", "DEPT_NO = {{dept}}"))));

            assertThat(result.isRejected()).isFalse();
        }

        @Test
        @DisplayName("다른 DB Source 의 규칙은 근거가 아니다")
        void otherSourceRulesDoNotCount() {
            Map<String, Object> otherSource = Map.of("semantic_tables", List.of(Map.of(
                            "name", "emp", "universe_source_id", 2L,
                            "node_relation", Map.of("alias", "emp_info"),
                            "columns", List.of(el("dept", "DEPT_NO")),
                            "access_rules", List.of(rule("where", "mandatory", "DEPT_NO = {{dept}}")))),
                    "expressions", List.of());

            ShapeResult result = AccessShaper.shape("SELECT * FROM merge('db', 'emp_info')", "clickhouse",
                    otherSource, RequestAttributes.empty(), true,
                    new AccessShaper.Fragments(AccessRuleSources.SAME_SOURCE, false, 1L));

            assertThat(result.isRejected()).isFalse();
        }

        @Test
        @DisplayName("테이블을 읽지 않는 테이블 함수는 그대로 통과한다")
        void generatorsPass() {
            assertThat(clickhouse("SELECT * FROM numbers(10)", deptRule()).isRejected()).isFalse();
        }
    }
}
