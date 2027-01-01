package com.daquv.quvi.service.sql.access;

import com.daquv.quvi.dto.query.SqlExecutionOption;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;
import com.daquv.quvi.service.sql.access.AccessShaper.Fragments;
import com.daquv.quvi.service.sql.access.AccessShaper.ShapeResult;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.sql.Date;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Access Rule 조각도 후처리를 거치고, 꽂기만 마지막이다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>규칙 subquery 의 Semantic Layer 이름(model·element)은 꽂기 전에 물리 이름으로 풀린다. 물리 이름으로 쓴
 *       규칙과 Semantic Layer 에 없는 테이블은 그대로다.</li>
 *   <li>규칙 model 자신의 무수식 컬럼은 subquery 안에서도 그 model 의 것이다 — 이름 해소가 남의 컬럼으로 바꾸지
 *       않는다.</li>
 *   <li>실행 대상과 다른 DB Source 의 테이블을 짚은 subquery 는 그 소스에서 먼저 읽은 값으로 바뀌고, 바뀐 술어는
 *       원래 술어와 NULL 까지 같은 행을 남긴다. 그렇게 옮길 수 없는 모양은 거부한다.</li>
 *   <li>옮겨 적는 값은 행 × 상관 컬럼으로 세어 상한을 넘으면 거부하고, 상한 안의 값 목록은 다시 읽을 수 있는 깊이로
 *       적힌다.</li>
 *   <li>암호화 표시를 받는 연결이면 조각의 리터럴도 감싸고, placeholder 자리는 감싸지 않는다.</li>
 * </ul>
 *
 * Rule: AS-A8, AS-I6, AS-I18
 */
@DisplayName("Access Rule 조각의 후처리")
class AccessRuleFragmentsTest {

    /** 규칙이 걸린 model — {@code emp_info}. 권한 table model — 다른 이름 {@code perm}, 물리 {@code sec.ACL_TBL}. */
    private static Map<String, Object> manifest(String ruleType, String enforcement, String expression) {
        Map<String, Object> emp = new LinkedHashMap<>();
        emp.put("name", "emp");
        emp.put("node_relation", Map.of("alias", "emp_info"));
        emp.put("columns", List.of(el("dept", "DEPT_NO"), el("owner", "OWNER_NO")));
        emp.put("access_rules", List.of(Map.of("type", ruleType, "enforcement", enforcement,
                "expression", expression)));
        Map<String, Object> perm = new LinkedHashMap<>();
        perm.put("name", "perm");
        perm.put("node_relation", Map.of("alias", "ACL_TBL", "schema_name", "sec"));
        perm.put("columns", List.of(el("grantee", "GRANTEE_ID"), el("dept_code", "DEPT_CD"),
                el("table_name", "TT_NAME")));
        return Map.of("semantic_tables", List.of(emp, perm), "expressions", List.of());
    }

    private static Map<String, Object> manifest(String expression) {
        return manifest("where", "mandatory", expression);
    }

    private static Map<String, Object> el(String name, String column) {
        return Map.of("name", name, "column", column);
    }

    private static ShapeResult shape(String sql, Map<String, Object> manifest, Fragments fragments) {
        return AccessShaper.shape(sql, "postgres", manifest, RequestAttributes.empty(), false, fragments);
    }

    private static ShapeResult shape(Map<String, Object> manifest, Fragments fragments) {
        return shape("SELECT * FROM emp_info", manifest, fragments);
    }

    /** {@code perm} 이 다른 소스에 있다고 답하는 판정 — 그 소스가 받은 문장과 돌려줄 행을 든다. */
    private static final class OtherSource implements AccessRuleSources, AccessRuleSources.Foreign {

        final List<String> received = new ArrayList<>();
        final List<Object[]> rows;

        OtherSource(List<Object[]> rows) {
            this.rows = rows;
        }

        @Override
        public Foreign locate(Set<String> tables) {
            return tables.stream().anyMatch(t -> t.equalsIgnoreCase("perm") || t.toLowerCase().endsWith("acl_tbl"))
                    ? this : null;
        }

        @Override
        public String dialect() {
            return "oracle";
        }

        @Override
        public Long sourceId() {
            return null;
        }

        @Override
        public List<Object[]> fetch(String sql, RequestAttributes attributes, int maxRows) {
            received.add(sql);
            return rows.size() > maxRows ? rows.subList(0, maxRows) : rows;
        }
    }

    private static Fragments elsewhere(OtherSource source) {
        return new Fragments(source, false);
    }

    private static List<Object[]> rows(Object... values) {
        List<Object[]> out = new ArrayList<>();
        for (Object value : values) {
            out.add(new Object[] {value});
        }
        return out;
    }

    @Nested
    @DisplayName("이름 해소 — 같은 DB Source")
    class Names {

        @Test
        @DisplayName("subquery 의 model·element 이름이 물리 이름으로 풀린다 — 스키마 접두까지")
        void semanticNamesInsideTheSubqueryResolve() {
            ShapeResult result = shape(manifest(
                    "EXISTS (SELECT 1 FROM perm p WHERE p.grantee = {{user}} AND p.dept_code = dept)"),
                    Fragments.NONE);

            assertThat(result.isRejected()).isFalse();
            assertThat(result.getShapedSql()).isEqualTo(
                    "SELECT * FROM (SELECT * FROM emp_info WHERE (EXISTS(SELECT 1 FROM sec.ACL_TBL AS p"
                            + " WHERE p.GRANTEE_ID = {{user}} AND p.DEPT_CD = emp_info.DEPT_NO))) emp_info");
        }

        @Test
        @DisplayName("다른 소스로 보내는 문장에서는 소스가 model 하나면 무수식 element 이름도 그 model 의 물리 컬럼으로 풀린다")
        void unqualifiedColumnOfTheSoleSourceResolves() {
            OtherSource source = new OtherSource(rows("D1"));
            ShapeResult result = shape(manifest(
                    "dept IN (SELECT dept_code FROM perm WHERE grantee = {{user}})"), elsewhere(source));

            assertThat(source.received).containsExactly(
                    "SELECT DEPT_CD FROM sec.ACL_TBL WHERE GRANTEE_ID = {{user}}");
            assertThat(result.getShapedSql()).contains("DEPT_NO IN ('D1')");
        }

        @Test
        @DisplayName("규칙 model 의 무수식 컬럼은 subquery 안에서도 바깥 것이다 — 이름 해소가 건드리지 않는다")
        void outerColumnsAreNotTakenByTheSubqueryTable() {
            // perm 에도 owner 가 있으면 첫 매치로 남의 컬럼이 될 뻔한 자리다 — 여기 owner 는 emp 의 것이다.
            ShapeResult result = shape(manifest(
                    "EXISTS (SELECT 1 FROM perm p WHERE p.grantee = owner)"), Fragments.NONE);

            assertThat(result.getShapedSql()).contains("p.GRANTEE_ID = emp_info.OWNER_NO");
        }

        @Test
        @DisplayName("물리 이름으로 쓴 규칙과 Semantic Layer 에 없는 테이블은 글자 그대로다")
        void physicalNamesAndUnknownTablesStay() {
            ShapeResult result = shape(manifest(
                    "EXISTS (SELECT 1 FROM systabauth a WHERE a.grantee = {{user}} AND a.ttname = 'EMP_INFO')"),
                    Fragments.NONE);

            assertThat(result.getShapedSql()).contains(
                    "EXISTS(SELECT 1 FROM systabauth AS a WHERE a.grantee = {{user}} AND a.ttname = 'EMP_INFO')");
        }
    }

    @Nested
    @DisplayName("다른 DB Source — 값으로 옮기기")
    class OtherDbSource {

        @Test
        @DisplayName("상관 EXISTS 는 그 소스에서 읽은 값의 IN 이 된다 — 그 소스의 방언으로 이름을 풀고 placeholder 를 되돌려 보낸다")
        void correlatedExistsBecomesAnInList() {
            OtherSource source = new OtherSource(rows("D1", "D2", null));
            ShapeResult result = shape(manifest(
                    "EXISTS (SELECT 1 FROM perm p WHERE p.grantee = {{user}} AND p.dept_code = dept)"),
                    elsewhere(source));

            assertThat(result.isRejected()).isFalse();
            assertThat(source.received).containsExactly(
                    "SELECT DISTINCT p.DEPT_CD FROM sec.ACL_TBL p WHERE (p.GRANTEE_ID = {{user}})");
            // NULL 은 등식을 세우지 못한다 — 목록에 들어가지 않는다.
            assertThat(result.getShapedSql()).isEqualTo(
                    "SELECT * FROM (SELECT * FROM emp_info WHERE ((DEPT_NO IN ('D1', 'D2')))) emp_info");
            assertThat(result.getPlaceholders()).isEmpty();
        }

        @Test
        @DisplayName("값은 규칙이 걸리는 문장의 방언으로 적는다 — bigquery 는 역슬래시로 이스케이프해 역슬래시 값도 받는다")
        void valuesAreWrittenInTheTargetDialect() {
            OtherSource source = new OtherSource(rows("O'Brien", "a\\b"));
            ShapeResult result = AccessShaper.shape("SELECT * FROM emp_info", "bigquery",
                    manifest("EXISTS (SELECT 1 FROM perm p WHERE p.dept_code = dept)"), RequestAttributes.empty(),
                    false, elsewhere(source));

            assertThat(result.isRejected()).isFalse();
            assertThat(result.getShapedSql()).contains("DEPT_NO IN ('O\\'Brien', 'a\\\\b')");
        }

        @Test
        @DisplayName("읽은 값이 없으면 EXISTS 는 어떤 행도 남기지 않는다")
        void noRowsMeansNoRows() {
            ShapeResult result = shape(manifest(
                    "EXISTS (SELECT 1 FROM perm p WHERE p.dept_code = dept)"), elsewhere(new OtherSource(rows())));

            assertThat(result.getShapedSql()).contains("WHERE ((1 = 0))");
        }

        @Test
        @DisplayName("문장이 짚지 않은 semantic table 의 규칙은 그 소스를 읽지 않는다 — 질의마다 무관한 소스로 왕복하지 않는다")
        void ruleOfAnUnreferencedTableDoesNotReadItsSource() {
            OtherSource source = new OtherSource(rows("D1"));
            ShapeResult result = shape("SELECT * FROM sec.ACL_TBL", manifest(
                    "EXISTS (SELECT 1 FROM perm p WHERE p.dept_code = dept)"), elsewhere(source));

            assertThat(source.received).isEmpty();
            assertThat(result.isRejected()).isFalse();
            assertThat(result.getShapedSql()).isEqualTo("SELECT * FROM sec.ACL_TBL");
        }

        @Test
        @DisplayName("NOT EXISTS 는 바깥 값이 NULL 인 행도 남긴다 — 맞는 행이 없기 때문이다")
        void notExistsKeepsNullOuterRows() {
            ShapeResult result = shape(manifest(
                    "NOT EXISTS (SELECT 1 FROM perm p WHERE p.dept_code = dept)"),
                    elsewhere(new OtherSource(rows("D1"))));

            assertThat(result.getShapedSql()).contains(
                    "WHERE ((DEPT_NO IS NULL OR NOT (DEPT_NO IN ('D1'))))");
        }

        @Test
        @DisplayName("상관 등식이 둘이면 값의 쌍으로 맞춘다")
        void twoCorrelationsMatchPairs() {
            ShapeResult result = shape(manifest(
                    "EXISTS (SELECT 1 FROM perm p WHERE p.dept_code = dept AND p.grantee = owner)"),
                    elsewhere(new OtherSource(List.of(new Object[] {"D1", "U1"}, new Object[] {"D2", null}))));

            assertThat(result.getShapedSql()).contains(
                    "WHERE ((((DEPT_NO = 'D1' AND OWNER_NO = 'U1')))))");
        }

        @Test
        @DisplayName("상관 참조가 없는 EXISTS 는 참·거짓 하나가 되고 NOT 이면 뒤집힌다")
        void uncorrelatedExistsIsAConstant() {
            OtherSource found = new OtherSource(rows(1));
            assertThat(shape(manifest("EXISTS (SELECT 1 FROM perm p WHERE p.grantee = 'U1')"), elsewhere(found))
                    .getShapedSql()).contains("WHERE ((1 = 1))");
            assertThat(found.received).containsExactly(
                    "SELECT 1 FROM sec.ACL_TBL p WHERE (p.GRANTEE_ID = 'U1')");
            assertThat(shape(manifest("NOT EXISTS (SELECT 1 FROM perm p WHERE p.grantee = 'U1')"),
                    elsewhere(new OtherSource(rows(1)))).getShapedSql()).contains("WHERE ((1 = 0))");
        }

        @Test
        @DisplayName("IN (subquery) 는 값 목록이 되고, NOT IN 은 결과에 NULL 이 있으면 어떤 행도 남기지 않는다")
        void inAndNotIn() {
            assertThat(shape(manifest("dept IN (SELECT p.dept_code FROM perm p)"),
                    elsewhere(new OtherSource(rows("D1", 7, new BigDecimal("1.50"))))).getShapedSql())
                    .contains("WHERE ((DEPT_NO IN ('D1', 7, 1.50)))");
            assertThat(shape(manifest("dept NOT IN (SELECT p.dept_code FROM perm p)"),
                    elsewhere(new OtherSource(rows("D1", null)))).getShapedSql()).contains("WHERE ((1 = 0))");
            assertThat(shape(manifest("dept NOT IN (SELECT p.dept_code FROM perm p)"),
                    elsewhere(new OtherSource(rows()))).getShapedSql()).contains("WHERE ((1 = 1))");
        }

        @Test
        @DisplayName("값의 따옴표는 두 겹으로 접힌다")
        void quotesAreEscaped() {
            assertThat(shape(manifest("dept IN (SELECT p.dept_code FROM perm p)"),
                    elsewhere(new OtherSource(rows("O'Neil")))).getShapedSql())
                    .contains("DEPT_NO IN ('O''Neil')");
        }

        @Test
        @DisplayName("목록이 1000 개를 넘으면 IN 을 나눠 OR 로 잇는다")
        void longListsAreChunked() {
            Object[] values = new Object[1001];
            for (int i = 0; i < values.length; i++) {
                values[i] = "D" + i;
            }
            String shaped = shape(manifest("dept IN (SELECT p.dept_code FROM perm p)"),
                    elsewhere(new OtherSource(rows(values)))).getShapedSql();

            assertThat(shaped).contains("'D999') OR DEPT_NO IN ('D1000')");
        }

        @Test
        @DisplayName("상관 등식이 둘이면 앞 값이 같은 쌍을 IN 하나로 모은다")
        void pairsSharingTheLeadingValueAreGrouped() {
            ShapeResult result = shape(manifest(
                    "EXISTS (SELECT 1 FROM perm p WHERE p.dept_code = dept AND p.grantee = owner)"),
                    elsewhere(new OtherSource(List.of(new Object[] {"D1", "U1"}, new Object[] {"D2", "U3"},
                            new Object[] {"D1", "U2"}))));

            assertThat(result.getShapedSql()).contains(
                    "((DEPT_NO = 'D1' AND OWNER_NO IN ('U1', 'U2')) OR (DEPT_NO = 'D2' AND OWNER_NO = 'U3'))");
        }

        @Test
        @DisplayName("값 상한까지의 쌍은 몇 개든 옮겨 적은 문장이 다시 읽히고 생성된다 — OR 가 쌍 수만큼 깊어지지 않는다")
        void pairsUpToTheValueCapStayReadable() {
            List<Object[]> pairs = new ArrayList<>();
            for (int i = 0; i < AccessRuleFragments.MAX_FETCHED_VALUES / 2; i++) {
                pairs.add(new Object[] {"D" + i, "U" + i});
            }
            ShapeResult result = shape(manifest(
                    "EXISTS (SELECT 1 FROM perm p WHERE p.dept_code = dept AND p.grantee = owner)"),
                    elsewhere(new OtherSource(pairs)));

            assertThat(result.isRejected()).isFalse();
            assertThat(SqlAst.parseOne(result.getShapedSql(), Dialect.of("postgres")).sql(Dialect.of("postgres")))
                    .contains("DEPT_NO = 'D4999' AND OWNER_NO = 'U4999'");
        }
    }

    @Nested
    @DisplayName("다른 DB Source — 옮길 수 없으면 거부")
    class Refusals {

        private void refused(String expression, OtherSource source) {
            ShapeResult result = shape(manifest(expression), elsewhere(source));
            assertThat(result.isRejected()).as(expression).isTrue();
            assertThat(result.getShapedSql()).as(expression).doesNotContain("FROM (SELECT");
        }

        @Test
        @DisplayName("상관 참조가 등식이 아니거나 IN subquery 에 있으면 거부한다")
        void correlationOtherThanEqualityIsRefused() {
            refused("EXISTS (SELECT 1 FROM perm p WHERE p.dept_code > dept)", new OtherSource(rows("D1")));
            refused("dept IN (SELECT p.dept_code FROM perm p WHERE p.grantee = owner)", new OtherSource(rows("D1")));
        }

        @Test
        @DisplayName("XOR 로 이은 EXISTS 는 거부한다 — 값 목록이 UNKNOWN 을 거짓으로 적으면 NULL 행이 새로 남는다")
        void existsJoinedByXorIsRefused() {
            ShapeResult result = AccessShaper.shape("SELECT * FROM emp_info", "mysql", manifest(
                    "EXISTS (SELECT 1 FROM perm p WHERE p.dept_code = dept) XOR owner = 'U1'"),
                    RequestAttributes.empty(), false, elsewhere(new OtherSource(rows("D1"))));

            assertThat(result.isRejected()).isTrue();
            assertThat(result.getReason()).contains("AND·OR 로만");
        }

        @Test
        @DisplayName("XOR 로 이은 IN 도 거부한다 — 권한 목록의 NULL 이 만든 UNKNOWN 이 거짓이 되면 가려야 할 행이 남는다")
        void inJoinedByXorIsRefused() {
            ShapeResult result = AccessShaper.shape("SELECT * FROM emp_info", "mysql", manifest(
                    "dept IN (SELECT p.dept_code FROM perm p) XOR owner = 'U1'"),
                    RequestAttributes.empty(), false, elsewhere(new OtherSource(rows("D1", null))));

            assertThat(result.isRejected()).isTrue();
            assertThat(result.getReason()).contains("AND·OR 로만");
        }

        private void droppedClauseRefused(String dialect, String expression) {
            OtherSource source = new OtherSource(rows("D1"));
            ShapeResult result = AccessShaper.shape("SELECT * FROM emp_info", dialect, manifest(expression),
                    RequestAttributes.empty(), false, elsewhere(source));
            assertThat(result.isRejected()).as(expression).isTrue();
            assertThat(result.getReason()).as(expression).contains("FROM·JOIN·WHERE 밖의 절");
            assertThat(source.received).as(expression).isEmpty();
        }

        @Test
        @DisplayName("다시 짓는 읽기가 옮기지 않는 EXISTS 의 절(계층 절·PREWHERE·행 상한)은 거부한다 — 버리면 권한 table 의 모든 행이 값이 된다")
        void existsClausesTheReadDropsAreRefused() {
            droppedClauseRefused("oracle", "EXISTS (SELECT 1 FROM perm p WHERE p.dept_code = dept"
                    + " START WITH p.grantee = {{user}} CONNECT BY PRIOR p.dept_code = p.grantee)");
            droppedClauseRefused("clickhouse",
                    "EXISTS (SELECT 1 FROM perm p PREWHERE p.grantee = {{user}} WHERE p.dept_code = dept)");
            droppedClauseRefused("tsql", "EXISTS (SELECT TOP 0 1 FROM perm p WHERE p.dept_code = dept)");
        }

        @Test
        @DisplayName("IN (subquery) 는 subquery 를 그대로 보내므로 계층 절도 그 소스가 판정한다")
        void inSubqueryKeepsTheHierarchicalClause() {
            OtherSource source = new OtherSource(rows("D1"));
            ShapeResult result = AccessShaper.shape("SELECT * FROM emp_info", "oracle",
                    manifest("dept IN (SELECT p.dept_code FROM perm p"
                            + " START WITH p.grantee = {{user}} CONNECT BY PRIOR p.dept_code = p.grantee)"),
                    RequestAttributes.empty(), false, elsewhere(source));

            assertThat(result.isRejected()).as(result.getReason()).isFalse();
            assertThat(source.received).singleElement().asString()
                    .contains("START WITH p.GRANTEE_ID = {{user}} CONNECT BY PRIOR p.DEPT_CD = p.GRANTEE_ID");
        }

        @Test
        @DisplayName("EXISTS·IN 이 아닌 자리의 subquery 는 거부한다")
        void scalarSubqueryIsRefused() {
            refused("dept = (SELECT MAX(p.dept_code) FROM perm p)", new OtherSource(rows("D1")));
        }

        @Test
        @DisplayName("AND·OR 위에 NOT 이 있으면 거부한다 — 값 목록이 UNKNOWN 을 거짓으로 적어 NOT 이 그 행을 참으로 뒤집는다")
        void negationAboveAndOrIsRefused() {
            // 원래 규칙은 dept='D2', owner='Y' 행을 NOT (NULL OR FALSE) = NULL 로 빼는데, 목록으로 옮기면
            // NOT (FALSE OR FALSE) = TRUE 로 남긴다.
            refused("NOT (dept IN (SELECT p.dept_code FROM perm p) OR owner = 'X')", new OtherSource(rows("D1", null)));
            refused("NOT (NOT (dept IN (SELECT p.dept_code FROM perm p)) OR owner = 'X')",
                    new OtherSource(rows("D1", null)));
            refused("NOT (EXISTS (SELECT 1 FROM perm p WHERE p.dept_code = dept) AND owner = 'X')",
                    new OtherSource(rows("D1")));
            refused("(dept IN (SELECT p.dept_code FROM perm p)) IS NULL", new OtherSource(rows("D1", null)));
        }

        @Test
        @DisplayName("AND·OR 로만 이어진 자리와 바로 앞의 NOT 은 그대로 옮겨 적는다")
        void andOrContextIsTranscribed() {
            ShapeResult result = shape(manifest("(dept IN (SELECT p.dept_code FROM perm p) OR owner = 'X')"
                    + " AND NOT (dept IN (SELECT p.dept_code FROM perm p))"), elsewhere(new OtherSource(rows("D1"))));

            assertThat(result.isRejected()).isFalse();
            assertThat(result.getShapedSql()).contains(
                    "((DEPT_NO IN ('D1')) OR OWNER_NO = 'X') AND (NOT (DEPT_NO IN ('D1')))");
        }

        @Test
        @DisplayName("문자열·숫자가 아닌 값과 안전하게 적을 수 없는 문자열은 옮겨 적지 않는다")
        void unwritableValuesAreRefused() {
            refused("dept IN (SELECT p.dept_code FROM perm p)", new OtherSource(rows(Date.valueOf("2026-10-13"))));
            refused("dept IN (SELECT p.dept_code FROM perm p)", new OtherSource(rows("a\\b")));
        }

        @Test
        @DisplayName("상한을 넘는 결과는 옮겨 적지 않는다")
        void tooManyRowsAreRefused() {
            Object[] values = new Object[AccessRuleFragments.MAX_FETCHED_VALUES + 1];
            for (int i = 0; i < values.length; i++) {
                values[i] = "D" + i;
            }
            refused("dept IN (SELECT p.dept_code FROM perm p)", new OtherSource(rows(values)));
        }

        @Test
        @DisplayName("상관 등식이 둘이면 행 상한은 값 상한의 절반이다 — 문장에 싣는 리터럴 수가 상한이다")
        void tooManyPairsAreRefused() {
            List<Object[]> pairs = new ArrayList<>();
            for (int i = 0; i <= AccessRuleFragments.MAX_FETCHED_VALUES / 2; i++) {
                pairs.add(new Object[] {"D" + i, "U" + i});
            }
            refused("EXISTS (SELECT 1 FROM perm p WHERE p.dept_code = dept AND p.grantee = owner)",
                    new OtherSource(pairs));
        }

        @Test
        @DisplayName("판정이 거부하면 그 사유로 거부한다")
        void locateRefusalBecomesTheReason() {
            AccessRuleSources mixed = tables -> {
                throw new AccessRuleSources.Refused("subquery 하나는 한 DB Source 의 테이블만 짚을 수 있습니다");
            };
            ShapeResult result = shape(manifest("EXISTS (SELECT 1 FROM perm p WHERE p.dept_code = dept)"),
                    new Fragments(mixed, false));

            assertThat(result.isRejected()).isTrue();
            assertThat(result.getReason()).contains("한 DB Source 의 테이블만");
        }

        @Test
        @DisplayName("best-effort 규칙은 옮길 수 없으면 그 규칙만 건너뛴다")
        void bestEffortIsSkipped() {
            ShapeResult result = shape(manifest("where", "best_effort",
                    "EXISTS (SELECT 1 FROM perm p WHERE p.dept_code > dept)"), elsewhere(new OtherSource(rows())));

            assertThat(result.isRejected()).isFalse();
            assertThat(result.isApplied()).isFalse();
        }
    }

    @Nested
    @DisplayName("암호화 표시")
    class Encryption {

        @SuppressWarnings("unchecked")
        private Map<String, Object> encrypted(String expression) {
            Map<String, Object> manifest = new LinkedHashMap<>(manifest(expression));
            Map<String, Object> emp = new LinkedHashMap<>(
                    (Map<String, Object>) ((List<?>) manifest.get("semantic_tables")).get(0));
            emp.put("columns", List.of(el("dept", "DEPT_NO"),
                    Map.of("name", "ssn", "column", "SSN", "enc_key", "PA")));
            manifest.put("semantic_tables", List.of(emp, ((List<?>) manifest.get("semantic_tables")).get(1)));
            return manifest;
        }

        @Test
        @DisplayName("암호화 표시를 받는 연결이면 조각의 리터럴도 감싼다 — placeholder 자리는 그대로다")
        void literalsAreMarkedAndPlaceholdersAreNot() {
            ShapeResult result = shape(encrypted("SSN = '900101' OR SSN IN ({{ssns}})"),
                    new Fragments(AccessRuleSources.SAME_SOURCE, true));

            assertThat(result.isRejected()).isFalse();
            assertThat(result.getShapedSql()).contains("SSN = '{{enc.PA:900101}}'");
            assertThat(result.getShapedSql()).contains("SSN IN ({{ssns}})");
            assertThat(result.getPlaceholders()).containsExactly("{{ssns}}");
        }

        @SuppressWarnings("unchecked")
        private Map<String, Object> encryptedColumnRule(String expression) {
            Map<String, Object> manifest = new LinkedHashMap<>(manifest("column", "mandatory", expression));
            Map<String, Object> emp = new LinkedHashMap<>(
                    (Map<String, Object>) ((List<?>) manifest.get("semantic_tables")).get(0));
            emp.put("columns", List.of(el("dept", "DEPT_NO"),
                    Map.of("name", "ssn", "column", "SSN", "enc_key", "PA")));
            manifest.put("semantic_tables", List.of(emp, ((List<?>) manifest.get("semantic_tables")).get(1)));
            return manifest;
        }

        @Test
        @DisplayName("열 규칙 투영의 CASE WHEN 조건도 감싼다 — placeholder 자리는 그대로다")
        void columnRuleProjectionIsMarkedLikeAPredicate() {
            ShapeResult result = shape(encryptedColumnRule(
                    "DEPT_NO, CASE WHEN SSN = '900101' THEN 'a' ELSE 'b' END AS flag,"
                            + " CASE WHEN SSN = {{ssn}} THEN 'a' ELSE 'b' END AS mine"),
                    new Fragments(AccessRuleSources.SAME_SOURCE, true));

            assertThat(result.isRejected()).isFalse();
            assertThat(result.getShapedSql()).contains("SSN = '{{enc.PA:900101}}'");
            assertThat(result.getShapedSql()).doesNotContain("'900101'");
            assertThat(result.getShapedSql()).contains("SSN = {{ssn}}");
        }

        @Test
        @DisplayName("열 규칙 투영에서 감쌀 수 없는 자리는 규칙을 건너뛰지 않고 쿼리를 거부한다")
        void columnRuleProjectionThatCannotBeWrappedRejects() {
            ShapeResult result = shape(encryptedColumnRule(
                    "DEPT_NO, CASE WHEN SSN > '900101' THEN 'a' ELSE 'b' END AS flag"),
                    new Fragments(AccessRuleSources.SAME_SOURCE, true));

            assertThat(result.isRejected()).isTrue();
        }

        @Test
        @DisplayName("암호화 표시를 받지 않는 연결이면 열 규칙 투영을 감싸지 않는다")
        void columnRuleProjectionIsNotMarkedOffProxy() {
            ShapeResult result = shape(encryptedColumnRule(
                    "DEPT_NO, CASE WHEN SSN = '900101' THEN 'a' ELSE 'b' END AS flag"), Fragments.NONE);

            assertThat(result.isRejected()).isFalse();
            assertThat(result.getShapedSql()).contains("SSN = '900101'");
        }

        @Test
        @DisplayName("암호화 표시를 받지 않는 연결이면 조각을 감싸지 않는다")
        void notMarkedOffProxy() {
            ShapeResult result = shape(encrypted("SSN = '900101'"), Fragments.NONE);

            assertThat(result.getShapedSql()).contains("SSN = '900101'");
        }

        @Test
        @DisplayName("감쌀지는 문장이 실제로 갈 연결이 정한다 — PROXY 면 감싸고 JDBC 면 감싸지 않는다")
        void theTargetConnectionDecides() {
            Map<String, Object> manifest = encrypted("SSN = '900101'");
            AccessShaper shaper = new AccessShaper(new SemanticLayerLoader(null, null) {
                @Override
                public Map<String, Object> loadSemanticLayer() {
                    return manifest;
                }
            }, "postgres");
            AccessShapingService service = AccessShapingFixtures.sameSource();

            AccessShaping proxy = service.shape("SELECT * FROM emp_info", shaper,
                    DbSource.builder().id(1L).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.PROXY)
                            .build(), SqlExecutionOption.EXECUTE, "t", RequestAttributes.empty(), "u1");
            AccessShaping jdbc = service.shape("SELECT * FROM emp_info", shaper,
                    DbSource.builder().id(1L).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                            .build(), SqlExecutionOption.EXECUTE, "t", RequestAttributes.empty(), "u1");

            assertThat(proxy.sqlToExecute("SELECT * FROM emp_info")).contains("SSN = '{{enc.PA:900101}}'");
            assertThat(jdbc.sqlToExecute("SELECT * FROM emp_info")).contains("SSN = '900101'");
        }
    }
}
