package com.daquv.quvi.service.sql.mask;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.service.sql.analyze.SelectAliasTrace;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 결과 컬럼의 원천을 되짚지 못했을 때, 그 문장이 민감 컬럼을 짚었으면 그 컬럼을
 * 통째로 가린다(fail-closed).
 *
 * <p>되짚기(`select_alias_trace`)는 값이 변환된 표현을 <b>의도적으로 빼므로</b>, 집계·searched CASE·
 * 문자열 함수의 결과 컬럼은 라인리지에 없다. 그중 {@code SUBSTR(ssn,1,6)} 은 원본이 새고
 * {@code COUNT(ssn)} 은 새지 않지만, 식마다 새는지 판정하는 장치를 두면 그 판정이 틀리는 날 조용히
 * 샌다. 이 테스트가 잠그는 것은 그 선택이다 — 되짚지 못하면 가린다, 그리고 <b>문장이 민감 컬럼을
 * 짚지 않았으면 가리지 않는다</b>(그러지 않으면 모든 집계 질의가 통째로 가려진다).
 *
 * Rule: DM-A4, DM-I5
 */
class SensitiveMaskerDerivedExpressionTest {

    private static SensitiveMasker.Catalog catalog() {
        Map<String, Object> ssn = new LinkedHashMap<>();
        ssn.put("column", "ssn");
        ssn.put("mask_level", "HIDE_FROM_EVERYONE");
        Map<String, Object> dept = new LinkedHashMap<>();
        dept.put("column", "dept");
        dept.put("mask_level", "NONE");
        Map<String, Object> model = new LinkedHashMap<>();
        model.put("columns", List.of(ssn, dept));
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("semantic_tables", List.of(model));
        return SensitiveMasker.catalog(manifest);
    }

    // acno 는 뒤 네 자리를 남기는 부분 Masking Format 이다 — 남긴 조각이 어디에 걸리는지 보려고 둔다.
    private static SensitiveMasker.Catalog catalogWithPartialFormat() {
        Map<String, Object> acno = new LinkedHashMap<>();
        acno.put("column", "acno");
        acno.put("mask_level", "HIDE_FROM_EVERYONE");
        acno.put("mask_format", "LAST4");
        Map<String, Object> ssn = new LinkedHashMap<>();
        ssn.put("column", "ssn");
        ssn.put("mask_level", "HIDE_FROM_EVERYONE");
        Map<String, Object> dept = new LinkedHashMap<>();
        dept.put("column", "dept");
        dept.put("mask_level", "NONE");
        Map<String, Object> model = new LinkedHashMap<>();
        model.put("columns", List.of(acno, ssn, dept));
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("semantic_tables", List.of(model));
        return SensitiveMasker.catalog(manifest);
    }

    private static SqlResult twoColumns(String firstName, Object firstValue, Object secondValue) {
        return new SqlResult(
                List.of(new ColumnHeader(firstName, ColumnType.VARCHAR),
                        new ColumnHeader("dept", ColumnType.VARCHAR)),
                // List.<Object[]>of — 인자가 배열 하나면 varargs 로 풀려 List<Object> 가 된다.
                new ArrayList<>(List.<Object[]>of(new Object[]{firstValue, secondValue})));
    }

    @Test
    void derivedColumnOverASensitiveColumnIsMaskedWhole() {
        // SUBSTR 은 원본 앞자리를 그대로 낸다 — 되짚기에 없으니 통째로 가린다.
        SqlResult result = twoColumns("head", "900101", "영업");

        SensitiveMasker.Masked masked = SensitiveMasker.mask(catalog(),
                "SELECT SUBSTR(ssn, 1, 6) AS head, dept FROM emp",
                Map.of("dept", "dept"), result);

        assertThat(masked.result().rows().get(0)[0]).isEqualTo("***");
        assertThat(masked.result().rows().get(0)[1]).isEqualTo("영업");
    }

    @Test
    void unnamedColumnOverASensitiveColumnIsMaskedWhole() {
        // 별칭 없는 식에 빈 label 을 주는 DBMS(SQL Server 등) — 이름이 없어 되짚을 근거가 없다.
        SqlResult result = twoColumns("", "900101", "영업");

        SensitiveMasker.Masked masked = SensitiveMasker.mask(catalog(),
                "SELECT SUBSTRING(ssn, 1, 6), dept FROM emp",
                Map.of("dept", "dept"), result);

        assertThat(masked.result().rows().get(0)[0]).isEqualTo("***");
        assertThat(masked.result().rows().get(0)[1]).isEqualTo("영업");
    }

    @Test
    void unnamedColumnIsLeftAloneWhenTheStatementTouchesNoSensitiveColumn() {
        SqlResult result = twoColumns("", 12L, "영업");

        SensitiveMasker.Masked masked = SensitiveMasker.mask(catalog(),
                "SELECT COUNT(*), dept FROM emp GROUP BY dept",
                Map.of("dept", "dept"), result);

        assertThat(masked.result().rows().get(0)[0]).isEqualTo(12L);
    }

    @Test
    void aggregateOverASensitiveColumnIsMaskedToo_intentionalOverMasking() {
        // COUNT(ssn) 은 값이 새지 않지만 함께 가려진다. 과하게 가려진 집계값은 눈에 띄고,
        // 새어 나간 주민번호는 눈에 띄지 않는다 — 그 쪽으로 기운 선택이다.
        SqlResult result = twoColumns("cnt", 12L, "영업");

        SensitiveMasker.Masked masked = SensitiveMasker.mask(catalog(),
                "SELECT COUNT(ssn) AS cnt, dept FROM emp GROUP BY dept",
                Map.of("dept", "dept"), result);

        assertThat(masked.result().rows().get(0)[0]).isEqualTo("***");
        assertThat(masked.maskedValues())
                .as("파생 컬럼의 짧은 숫자는 치환 재료가 아니다 — 답변 문장의 무관한 \"12\" 까지 가려진다")
                .doesNotContainKey("12");
    }

    @Test
    void aDerivedNumberOfFourDigitsOrMoreBecomesRedactionMaterial() {
        // 네 자리부터는 원본 조각(주민번호 앞자리·계좌 뒷자리)일 가능성이 집계의 우연보다 크다.
        SqlResult result = twoColumns("head", 900101L, "영업");

        SensitiveMasker.Masked masked = SensitiveMasker.mask(catalog(),
                "SELECT CAST(SUBSTR(ssn, 1, 6) AS INTEGER) AS head, dept FROM emp",
                Map.of("dept", "dept"), result);

        assertThat(masked.maskedValues()).containsEntry("900101", "***");
    }

    @Test
    void derivedTextFromASensitiveColumnBecomesRedactionMaterial() {
        // 문자열로 온 파생값은 원본 조각일 수 있다 — 표만 가리면 답변 문장에 그대로 남는다.
        SqlResult result = twoColumns("head", "900101", "영업");

        SensitiveMasker.Masked masked = SensitiveMasker.mask(catalog(),
                "SELECT SUBSTR(ssn, 1, 6) AS head, dept FROM emp",
                Map.of("dept", "dept"), result);

        assertThat(masked.maskedValues()).containsEntry("900101", "***");
    }

    @Test
    void derivedColumnIsLeftAloneWhenTheStatementNeverTouchesASensitiveColumn() {
        SqlResult result = twoColumns("cnt", 12L, "영업");

        SensitiveMasker.Masked masked = SensitiveMasker.mask(catalog(),
                "SELECT COUNT(*) AS cnt, dept FROM emp GROUP BY dept",
                Map.of("dept", "dept"), result);

        assertThat(masked.result()).isSameAs(result);
        assertThat(masked.isEmpty()).isTrue();
    }

    @Test
    void aSensitiveNameInsideALongerIdentifierDoesNotCountAsTouched() {
        // 식별자 경계로 끊지 않으면 `emp_ssn_log` 같은 이름이 모든 파생 컬럼을 가리게 만든다.
        SqlResult result = twoColumns("cnt", 12L, "영업");

        SensitiveMasker.Masked masked = SensitiveMasker.mask(catalog(),
                "SELECT COUNT(*) AS cnt, dept FROM emp_ssn_log GROUP BY dept",
                Map.of("dept", "dept"), result);

        assertThat(masked.result()).isSameAs(result);
    }

    @Test
    void aSetOperationMakesTheWholeStatementUntrustworthy() {
        // 헤더 이름은 첫 갈래가 정하는데 값은 모든 갈래에서 온다 — 첫 갈래의 평문 컬럼으로
        // "안전" 이라 판정하면 뒤 갈래의 민감 컬럼이 같은 자리에 섞여 들어온다.
        SqlResult result = twoColumns("dept", "영업", "재무");

        SensitiveMasker.Masked masked = SensitiveMasker.mask(catalog(),
                "SELECT dept FROM emp UNION ALL SELECT ssn FROM emp_archive",
                Map.of("dept", "dept"), result);

        assertThat(masked.result().rows().get(0)[0]).isEqualTo("***");
    }

    @Test
    void anAliasMissingFromTheLineageIsNotSavedByLookingLikeAPlainColumn() {
        // 파생식 별칭이 우연히 평문 컬럼과 같은 이름일 수 있다 — 그 우연 하나로 판정이 뒤집히면
        // 안 된다. 라인리지에 없으면 이름이 무엇이든 되짚지 못한 것이다.
        SqlResult result = twoColumns("dept", "영업-900101", "재무");

        SensitiveMasker.Masked masked = SensitiveMasker.mask(catalog(),
                "SELECT CONCAT(dept, '-', SUBSTR(ssn, 1, 6)) AS dept, dept FROM emp",
                Map.of(), result);

        assertThat(masked.result().rows().get(0)[0]).isEqualTo("***");
    }

    @Test
    void aMultiColumnConcatIsNotReadAsItsFirstColumn() {
        // 실제 되짚기를 태운다 — 여러 컬럼을 이어 붙인 값을 첫 컬럼(평문)으로 되짚으면 뒤에 붙은 민감 컬럼이 샌다.
        String sql = "SELECT CONCAT(dept, ssn) AS dept_ssn, dept FROM emp";
        SqlResult result = twoColumns("dept_ssn", "영업9001011234567", "영업");

        SensitiveMasker.Masked masked = SensitiveMasker.mask(catalog(), sql,
                SelectAliasTrace.extract(SqlAst.parseOne(sql, Dialect.of("postgres"))), result);

        assertThat(masked.result().rows().get(0)[0]).isEqualTo("***");
        assertThat(masked.result().rows().get(0)[1]).isEqualTo("영업");
    }

    private static SensitiveMasker.Masked maskWithMaskingTrace(String sql, SqlResult result) {
        return SensitiveMasker.mask(catalog(), sql,
                SelectAliasTrace.extractForMasking(SqlAst.parseOne(sql, Dialect.of("postgres"))), result);
    }

    @Test
    void aFunctionIsNotReadAsItsFirstArgument() {
        // COALESCE 의 첫 인자가 평문이어도 값은 뒤 인자(민감)에서 올 수 있다 — 첫 인자로 되짚으면 원본이 샌다.
        SqlResult result = twoColumns("dept", "9001011234567", "영업");

        SensitiveMasker.Masked masked = maskWithMaskingTrace(
                "SELECT COALESCE(dept, ssn) AS dept, dept AS dept2 FROM emp", result);

        assertThat(masked.result().rows().get(0)[0]).isEqualTo("***");
    }

    @Test
    void aCollatedMaskingColumnIsMasked() {
        String sql = "SELECT ssn COLLATE \"C\" AS dept, dept AS dept2 FROM emp";

        SensitiveMasker.Masked masked = maskWithMaskingTrace(sql, twoColumns("dept", "9001011234567", "영업"));

        assertThat(masked.result().rows().get(0)[0]).isEqualTo("***");
    }

    @Test
    void aSingleColumnConcatenatedWithLiteralsIsMaskedWhole() {
        // 리터럴을 붙인 값은 그 컬럼의 값이 아니다 — 컬럼의 Masking Format 으로 가리면 붙은 리터럴이 가릴 자리를
        // 차지하고 원본이 드러난다.
        for (String sql : List.of(
                "SELECT ssn || '-' AS dept, dept AS dept2 FROM emp",
                "SELECT 'x' || ssn AS dept, dept AS dept2 FROM emp",
                "SELECT CONCAT(ssn, '') AS dept, dept AS dept2 FROM emp",
                "SELECT d.dept FROM (SELECT ssn || '-' AS dept FROM emp) d")) {
            assertThat(SelectAliasTrace.extractForMasking(SqlAst.parseOne(sql, Dialect.of("postgres"))))
                    .as(sql).containsEntry("dept", "");
            SqlResult result = twoColumns("dept", "9001011234567-", "영업");

            SensitiveMasker.Masked masked = maskWithMaskingTrace(sql, result);

            assertThat(masked.result().rows().get(0)[0]).as(sql).isEqualTo("***");
        }
    }

    @Test
    void aSimpleCaseIsNotReadAsItsSubject() {
        // THEN 갈래가 민감 컬럼을 낸다 — switch 대상(평문)으로 되짚으면 그 값이 평문으로 나간다.
        SqlResult result = twoColumns("dept", "9001011234567", "영업");

        SensitiveMasker.Masked masked = maskWithMaskingTrace(
                "SELECT CASE dept WHEN '영업' THEN ssn END AS dept, dept AS dept2 FROM emp", result);

        assertThat(masked.result().rows().get(0)[0]).isEqualTo("***");
    }

    @Test
    void aTransformedColumnOfADerivedTableIsNotReadAsTheSameNamedPlainColumn() {
        // 안쪽에서 변환된 별칭을 바깥이 부르면 그 이름의 실컬럼(평문)이 아니다.
        SqlResult result = new SqlResult(List.of(new ColumnHeader("dept", ColumnType.VARCHAR)),
                new ArrayList<>(List.<Object[]>of(new Object[]{"900101"})));

        SensitiveMasker.Masked masked = maskWithMaskingTrace(
                "SELECT d.dept FROM (SELECT SUBSTR(ssn, 1, 6) AS dept FROM emp) d", result);

        assertThat(masked.result().rows().get(0)[0]).isEqualTo("***");
    }

    @Test
    void aSensitiveColumnThroughAnAliasedCteIsNotReadAsTheAliasNamedPlainColumn() {
        // 별칭을 단 CTE 참조(b.dept)를 놓치면 원천이 CTE 안의 별칭 이름 dept(평문)가 되어 ssn 이 그대로 나간다.
        SqlResult result = new SqlResult(List.of(new ColumnHeader("dept", ColumnType.VARCHAR)),
                new ArrayList<>(List.<Object[]>of(new Object[]{"9001011234567"})));

        SensitiveMasker.Masked masked = maskWithMaskingTrace(
                "WITH base AS (SELECT ssn AS dept FROM emp) SELECT b.dept FROM base b", result);

        assertThat(masked.result().rows().get(0)[0]).isEqualTo("***");
    }

    @Test
    void aCteMissingFromTheFromClauseDoesNotClaimAnUnqualifiedColumn() {
        // CTE 가 선언만 되고 FROM 에 없으면 헤더 ssn 은 실테이블 emp.ssn 이다 — CTE 의 별칭(name→ssn)으로 되짚으면
        // 민감 컬럼이 평문으로 나간다.
        SqlResult result = new SqlResult(List.of(new ColumnHeader("ssn", ColumnType.VARCHAR)),
                new ArrayList<>(List.<Object[]>of(new Object[]{"9001011234567"})));

        SensitiveMasker.Masked masked = maskWithMaskingTrace(
                "WITH x AS (SELECT dept AS ssn FROM emp) SELECT ssn FROM emp WHERE id IN (SELECT 1 FROM x)", result);

        assertThat(masked.result().rows().get(0)[0]).isEqualTo("***");
    }

    @Test
    void aTransformedColumnOfAnAliasedCteIsNotReadAsTheSameNamedPlainColumn() {
        SqlResult result = new SqlResult(List.of(new ColumnHeader("dept", ColumnType.VARCHAR)),
                new ArrayList<>(List.<Object[]>of(new Object[]{"900101"})));

        SensitiveMasker.Masked masked = maskWithMaskingTrace(
                "WITH base AS (SELECT SUBSTR(ssn, 1, 6) AS dept FROM emp) SELECT b.dept FROM base b", result);

        assertThat(masked.result().rows().get(0)[0]).isEqualTo("***");
    }

    @Test
    void aPlainColumnThroughAnAliasedCteStaysPlain() {
        // 민감 컬럼을 짚은 문장이라도 별칭을 단 CTE 를 거친 평문 컬럼은 그 원천(dept)으로 판정한다.
        SqlResult result = new SqlResult(List.of(new ColumnHeader("d", ColumnType.VARCHAR)),
                new ArrayList<>(List.<Object[]>of(new Object[]{"영업"})));

        SensitiveMasker.Masked masked = maskWithMaskingTrace(
                "WITH base AS (SELECT dept AS d, ssn FROM emp) SELECT b.d FROM base b", result);

        assertThat(masked.result().rows().get(0)[0]).isEqualTo("영업");
    }

    @Test
    void twoHeadersOfTheSameNameFromDifferentSourcesAreBothUntraced() {
        // 판정은 헤더 이름으로 찾는다 — 같은 이름의 둘 중 평문 쪽이 이기면 민감 쪽이 그 판정으로 나간다.
        SqlResult result = twoColumns("dept", "9001011234567", "영업");

        SensitiveMasker.Masked masked = maskWithMaskingTrace(
                "SELECT ssn AS dept, dept FROM emp", result);

        assertThat(masked.result().rows().get(0)[0]).isEqualTo("***");
    }

    @Test
    void aPlainColumnStaysPlainUnderTheMaskingTrace() {
        // 되짚기를 좁혀도 맨 컬럼·캐스트는 되짚힌다 — 민감 컬럼을 짚은 문장의 평문 컬럼까지 가려지면 안 된다.
        SqlResult result = twoColumns("registration_no", "9001011234567", "영업");

        SensitiveMasker.Masked masked = maskWithMaskingTrace(
                "SELECT ssn AS registration_no, CAST(dept AS VARCHAR(20)) AS dept FROM emp", result);

        assertThat(masked.result().rows().get(0)[0]).isEqualTo("***");
        assertThat(masked.result().rows().get(0)[1]).isEqualTo("영업");
    }

    @Test
    void aTracedAliasIsJudgedByItsSourceColumn() {
        // 별칭이 붙어도 되짚기가 원천을 주면 그 원천으로 판정한다 — 별칭 이름은 근거가 아니다.
        SqlResult result = twoColumns("registration_no", "9001011234567", "영업");

        SensitiveMasker.Masked masked = SensitiveMasker.mask(catalog(),
                "SELECT ssn AS registration_no, dept FROM emp",
                Map.of("registration_no", "ssn", "dept", "dept"), result);

        assertThat(masked.result().rows().get(0)[0]).isEqualTo("***");
        assertThat(masked.maskedValues()).containsEntry("9001011234567", "***");
    }

    @Test
    void aTransformedColumnNamedLikeAMaskingColumnIsMaskedWholeNotWithThatColumnsFormat() {
        // 파생식 별칭이 Masking 컬럼과 같은 이름이어도 그 컬럼의 부분 형식으로 가리지 않는다 — 남기는 자리가 변환된 값에
        // 걸린다. 자른 값은 남긴 네 자리로 원본 조각이 나가고, 뒷자리를 가리는 형식이면 붙인 리터럴만 가려진다.
        for (String sql : List.of(
                "SELECT acno || 'XXXX' AS acno, dept FROM emp",
                "SELECT SUBSTR(acno, 1, 6) AS acno, dept FROM emp",
                "SELECT a.acno, a.dept FROM (SELECT SUBSTR(acno, 1, 6) AS acno, dept FROM emp) a")) {
            SqlResult result = twoColumns("acno", "123456", "영업");

            SensitiveMasker.Masked masked = SensitiveMasker.mask(catalogWithPartialFormat(), sql,
                    SelectAliasTrace.extractForMasking(SqlAst.parseOne(sql, Dialect.of("postgres"))), result);

            assertThat(masked.result().rows().get(0)[0]).as(sql).isEqualTo("***");
            assertThat(masked.result().rows().get(0)[1]).as(sql).isEqualTo("영업");
        }
    }

    @Test
    void aSetOperationColumnNamedLikeAMaskingColumnIsMaskedWhole() {
        // 헤더는 첫 갈래의 acno 지만 값은 뒤 갈래의 ssn 에서도 온다 — acno 의 형식으로 가리면 ssn 뒤 네 자리가 남는다.
        String sql = "SELECT acno, dept FROM emp UNION ALL SELECT ssn, dept FROM emp_archive";
        SqlResult result = twoColumns("acno", "9001011234567", "영업");

        SensitiveMasker.Masked masked = SensitiveMasker.mask(catalogWithPartialFormat(), sql,
                Map.of("acno", "acno", "dept", "dept"), result);

        assertThat(masked.result().rows().get(0)[0]).isEqualTo("***");
    }

    @Test
    void aHeaderOfARealTableStarKeepsItsMaskingFormat() {
        // 실테이블의 SELECT * 는 라인리지에 헤더가 없다 — 헤더가 물리 컬럼명이라 이름으로 맞춰 그 컬럼의 형식으로 가린다.
        String sql = "SELECT * FROM emp";
        SqlResult result = twoColumns("acno", "1234567890", "영업");

        SensitiveMasker.Masked masked = SensitiveMasker.mask(catalogWithPartialFormat(), sql,
                SelectAliasTrace.extractForMasking(SqlAst.parseOne(sql, Dialect.of("postgres"))), result);

        assertThat(masked.result().rows().get(0)[0]).isEqualTo(MaskFormat.LAST4.apply("1234567890"));
        assertThat(masked.result().rows().get(0)[0]).isNotEqualTo("***");
    }

    private static Object maskedDept(String sql, String dialect) {
        SqlResult result = new SqlResult(List.of(new ColumnHeader("dept", ColumnType.VARCHAR)),
                new ArrayList<>(List.<Object[]>of(new Object[]{"9001011234567"})));
        return SensitiveMasker.mask(catalog(), sql,
                SelectAliasTrace.extractForMasking(SqlAst.parseOne(sql, Dialect.of(dialect))), result)
                .result().rows().get(0)[0];
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            // 컬럼 목록
            "postgres|WITH t(dept) AS (SELECT ssn FROM emp) SELECT dept FROM t",
            "postgres|WITH t(k, dept) AS (SELECT dept, ssn FROM emp) SELECT x.dept FROM t x",
            "postgres|SELECT x.dept FROM (SELECT ssn FROM emp) x(dept)",
            "postgres|SELECT * FROM (SELECT ssn FROM emp) x(dept)",
            "postgres|SELECT dept FROM (SELECT * FROM emp WHERE ssn IS NOT NULL) x(dept)",
            "postgres|SELECT x.dept FROM emp x(dept) WHERE x.ssn IS NOT NULL",
            "postgres|WITH t AS (SELECT ssn FROM emp) SELECT x.dept FROM t x(dept)",
            "postgres|SELECT v.dept FROM emp e CROSS JOIN LATERAL (VALUES (e.ssn)) v(dept)",
            // LATERAL·APPLY·표 함수
            "postgres|SELECT v.dept FROM emp e CROSS JOIN LATERAL (SELECT e.ssn AS dept) v",
            "postgres|SELECT v.dept FROM (SELECT ssn AS d FROM emp) e, LATERAL (SELECT d AS dept) v",
            "postgres|SELECT v.x AS dept FROM (SELECT ssn AS dept FROM emp) e, LATERAL (SELECT dept AS x) v",
            "postgres|SELECT v.x AS dept FROM (SELECT ssn AS dept FROM emp) e, LATERAL (SELECT dept AS x FROM org) v",
            "tsql|SELECT v.dept FROM emp e CROSS APPLY (SELECT e.ssn AS dept) v",
            "postgres|SELECT u.dept FROM emp e CROSS JOIN UNNEST(ARRAY[e.ssn]) AS u(dept)",
            "databricks|SELECT dept FROM emp e LATERAL VIEW explode(array(e.ssn)) v AS dept",
            "clickhouse|SELECT dept FROM emp ARRAY JOIN [ssn] AS dept",
            // UNPIVOT
            "oracle|SELECT dept FROM emp UNPIVOT (dept FOR k IN (ssn, name))",
            "tsql|SELECT u.dept FROM emp e UNPIVOT (dept FOR k IN (ssn, name)) u",
            "oracle|SELECT dept FROM (SELECT ssn, name FROM emp) UNPIVOT (dept FOR k IN (ssn, name))",
            "oracle|WITH t AS (SELECT * FROM emp UNPIVOT (dept FOR k IN (ssn, name))) SELECT dept FROM t",
            // 괄호로 묶은 조인
            "postgres|SELECT v.dept FROM (org o JOIN (SELECT ssn AS dept FROM emp) v ON o.id = v.dept)"})
    void aColumnRenamedByItsSourceIsNotReadAsTheSameNamedPlainColumn(String dialect, String sql) {
        assertThat(maskedDept(sql, dialect)).isEqualTo("***");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "postgres|WITH t(x, dept) AS (SELECT ssn, dept FROM emp) SELECT dept FROM t",
            "postgres|SELECT x.dept FROM (SELECT ssn, dept FROM emp) x(s)",
            "postgres|SELECT v.dept FROM emp e CROSS JOIN LATERAL (SELECT e.dept) v WHERE e.ssn IS NOT NULL",
            "postgres|SELECT e.dept FROM emp e CROSS JOIN UNNEST(ARRAY[e.ssn]) AS u(v)",
            "databricks|SELECT dept FROM emp e LATERAL VIEW explode(array(e.ssn)) v AS s",
            "postgres|SELECT e.dept FROM (emp e JOIN org o ON e.ssn = o.ssn)"})
    void aPlainColumnBesideARenamedOneStaysPlain(String dialect, String sql) {
        assertThat(maskedDept(sql, dialect)).isEqualTo("9001011234567");
    }

    @Test
    void anUnpivotedStarIsNotTakenForPhysicalColumns() {
        // SQL 편집기는 표에 없는 헤더가 전부 실테이블 * 의 컬럼이라고 답하면 이름으로 판정한다.
        Expression parsed = SqlAst.parseOne("SELECT * FROM emp UNPIVOT (dept FOR k IN (ssn, name))", Dialect.of("oracle"));

        assertThat(SelectAliasTrace.leavesOutOnlyStarColumns(parsed, SelectAliasTrace.extractForMasking(parsed))).isFalse();
    }

    // emp 의 ssn 만 가리고 org 에는 가릴 컬럼이 없다.
    private static SensitiveMasker.Catalog catalogOfTables() {
        return SensitiveMasker.catalog(Map.of("semantic_tables", List.of(
                Map.of("name", "employees", "node_relation", Map.of("alias", "hr.emp"), "columns", List.of(
                        Map.of("column", "ssn", "mask_level", "HIDE_FROM_EVERYONE"),
                        Map.of("column", "dept", "mask_level", "NONE"))),
                Map.of("name", "org", "columns", List.of(Map.of("column", "org_name", "mask_level", "NONE"))))));
    }

    private static Map<Integer, MaskFormat> starPlan(String dialect, String sql, String... headers) {
        return SensitiveMasker.newBatchMasker(catalogOfTables(), sql,
                        SelectAliasTrace.extractForMasking(SqlAst.parseOne(sql, Dialect.of(dialect))))
                .columnPlan(List.of(headers).stream().map(h -> new ColumnHeader(h, ColumnType.VARCHAR)).toList());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "postgres|WITH t(a, b) AS (SELECT * FROM emp) SELECT a, b FROM t",
            "postgres|WITH t(a, b) AS (SELECT * FROM emp) SELECT * FROM t",
            "postgres|SELECT '' AS a, '' AS b UNION ALL SELECT * FROM emp",
            "postgres|SELECT '' AS a, '' AS b UNION ALL SELECT e.* FROM hr.emp e",
            "postgres|SELECT x.a, UPPER(x.b) AS b FROM (SELECT * FROM emp) x(a, b)",
            "postgres|WITH emp AS (SELECT * FROM emp), t(a, b) AS (SELECT * FROM emp) SELECT a, b FROM t",
            "postgres|SELECT x.a, x.b FROM (SELECT * FROM (emp e JOIN org o ON e.dept = o.org_name)) x(a, b)",
            "tsql|SELECT x.a, x.b FROM (SELECT TOP 10 * FROM [emp]) x(a, b)",
            "mysql|SELECT '' AS a, '' AS b UNION ALL SELECT * FROM `emp`"})
    void aMaskingColumnReadThroughAStarUnderAnotherHeaderIsMaskedAndTouched(String dialect, String sql) {
        assertThat(starPlan(dialect, sql, "a", "b")).containsOnlyKeys(0, 1);
        assertThat(SensitiveMasker.touchesSensitive(catalogOfTables(), sql, Map.of())).isTrue();
    }

    @Test
    void anUnaliasedExpressionOverAStarIsMasked() {
        assertThat(starPlan("postgres", "SELECT MAX(a) FROM (SELECT * FROM emp) x(a)", "max")).containsOnlyKeys(0);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "postgres|SELECT * FROM emp",
            "postgres|SELECT * FROM (SELECT * FROM emp) x",
            "tsql|SELECT TOP 10 * FROM [emp]",
            "mysql|SELECT * FROM `emp`"})
    void aPlainStarMasksOnlyTheMaskingColumn(String dialect, String sql) {
        assertThat(starPlan(dialect, sql, "ssn", "dept", "unregistered")).containsOnlyKeys(0);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "SELECT o.*, COUNT(e.dept) AS n FROM org o JOIN emp e ON e.dept = o.org_name GROUP BY o.org_name",
            "SELECT org_name, COUNT(*) AS n FROM org o WHERE EXISTS (SELECT * FROM emp e WHERE e.dept = o.org_name) GROUP BY org_name",
            "SELECT dept AS org_name, COUNT(*) AS n FROM emp GROUP BY dept"})
    void aStatementWhoseStarReadsNoMaskingTableIsLeftAlone(String sql) {
        assertThat(starPlan("postgres", sql, "org_name", "n")).isEmpty();
        assertThat(SensitiveMasker.touchesSensitive(catalogOfTables(), sql, Map.of())).isFalse();
    }

    @Test
    void statementsReadTogetherAreJudgedOneByOne() {
        // 나눠 돈 문장의 본문 — 적재를 읽는 조립의 * 가 조각이 짚은 테이블의 * 로 읽히면 안 된다.
        String fragment = "SELECT dept FROM emp";
        String assembly = "SELECT * FROM load_1";

        assertThat(SensitiveMasker.touchesSensitive(catalogOfTables(),
                fragment + SensitiveMasker.STATEMENT_BREAK + assembly, null)).isFalse();
        assertThat(SensitiveMasker.touchesSensitive(catalogOfTables(),
                "SELECT * FROM emp" + SensitiveMasker.STATEMENT_BREAK + assembly, null)).isTrue();
    }
}
