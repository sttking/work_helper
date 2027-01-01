package com.daquv.quvi.service.sql.mask;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.service.sql.analyze.SelectAliasTrace;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 결과 컬럼의 값이 정책 컬럼에서 나오면 함수로 가공돼도 원래 정책명과 함께 대상으로 표시되고, 값이 나오지
 * 않으면(일반 컬럼·조건·COUNT) 표시되지 않는다. 표시된 컬럼에는 늘 정책명이 있다 — {@code mask} 만 있는 표시는 호출자와
 * 합의한 형식에 없다. 정책이 섞이면 Fallback Policy Name, 그것이 없으면 SQL 에 먼저 나온 것의 정책명이다. 정책명은 테이블과 컬럼으로
 * 붙고, 테이블을 단정하지 못하면 정책이 붙은 쪽으로 표시한다. 집합연산의 갈래가 실테이블 {@code *} 라 자리를 맞추지 못하면 그
 * 테이블의 정책명과 다른 갈래의 출처가 모든 결과 컬럼에 든다.
 */
class CallerMaskPolicyTest {

    private static Map<String, Object> element(String column, String policy) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("column", column);
        e.put("mask_policy", policy);
        return e;
    }

    private static List<ColumnHeader> header(String... names) {
        List<ColumnHeader> out = new ArrayList<>();
        for (String n : names) {
            out.add(new ColumnHeader(n, ColumnType.VARCHAR));
        }
        return out;
    }

    @SafeVarargs
    private static Map<String, Object> model(String table, Map<String, Object>... elements) {
        Map<String, Object> model = new LinkedHashMap<>();
        model.put("node_relation", Map.of("alias", table));
        model.put("columns", List.of(elements));
        return model;
    }

    private static Map<String, String> annotate(SensitiveMasker.PolicyCatalog policies, String sql, String... header) {
        return SensitiveMasker.policyAnnotations(policies,
                SelectAliasTrace.extractValueSources(SqlAst.parseOne(sql, Dialect.of("oracle"))), header(header));
    }

    private static SensitiveMasker.PolicyCatalog acnoAndNames() {
        return SensitiveMasker.policyCatalog(Map.of("semantic_tables", List.of(
                model("tb_in", element("rv_acno", "secMaskByLen"), element("rv_dprnm", "secMaskName"),
                        element("cola", null)),
                model("tb_zp", element("pttel_no", "secMaskNumber")))));
    }

    @Test
    void aSameNamedColumnOfAnotherTableDoesNotBorrowThePolicy() {
        SensitiveMasker.PolicyCatalog policies = SensitiveMasker.policyCatalog(Map.of("semantic_tables", List.of(
                model("customer", element("phone", "POL_PHONE")),
                model("agent", element("phone", null)))));

        // 계보가 테이블을 짚으면 그 테이블의 element 를 따른다.
        assertThat(annotate(policies, "SELECT a.phone FROM agent a", "phone")).isEmpty();
        assertThat(annotate(policies, "SELECT c.phone FROM public.CUSTOMER c", "phone"))
                .containsEntry("phone", "POL_PHONE");
        // 테이블을 단정하지 못하면 정책이 붙은 쪽으로 표시한다 — 표시 없이 나가면 호출자가 원본으로 낸다.
        assertThat(annotate(policies, "SELECT phone FROM agent a JOIN customer c ON a.id = c.id", "phone"))
                .containsEntry("phone", "POL_PHONE");
    }

    @Test
    void aProcessedPolicyColumnKeepsItsPolicyWhateverTheAlias() {
        Map<String, String> out = annotate(acnoAndNames(),
                "SELECT NVL(A.RV_ACNO,'-') AS ACNO, SUBSTR(A.RV_ACNO,1,6) AS HEAD, TRIM(A.RV_DPRNM) RV_DPRNM, "
                        + "CASE WHEN A.COLA = '1' THEN A.RV_ACNO ELSE '-' END AS PICKED, MAX(A.RV_ACNO) AS TOP "
                        + "FROM TB_IN A GROUP BY A.COLA",
                "ACNO", "HEAD", "RV_DPRNM", "PICKED", "TOP");
        assertThat(out).containsEntry("ACNO", "secMaskByLen").containsEntry("HEAD", "secMaskByLen")
                .containsEntry("RV_DPRNM", "secMaskName").containsEntry("PICKED", "secMaskByLen")
                .containsEntry("TOP", "secMaskByLen");
    }

    @Test
    void aColumnWhoseValueDoesNotComeFromAPolicyColumnIsNotMarked() {
        // 일반 컬럼을 함수로 감쌈, 정책 컬럼은 조건·COUNT 에만, SL 에 없는 컬럼, CASE 조건에만 정책 컬럼.
        Map<String, String> out = annotate(acnoAndNames(),
                "SELECT NVL(A.COLA,'-') AS COLA, COUNT(A.RV_ACNO) AS RV_CN, A.ETC, "
                        + "CASE WHEN A.RV_ACNO IS NULL THEN 'N' ELSE 'Y' END AS HAS_ACNO "
                        + "FROM TB_IN A WHERE A.RV_ACNO = '1' GROUP BY A.COLA, A.ETC",
                "COLA", "RV_CN", "ETC", "HAS_ACNO");
        assertThat(out).isEmpty();
    }

    @Test
    void unionMergesTheSameSlotOfEveryBranch() {
        Map<String, String> out = annotate(acnoAndNames(),
                "SELECT A.COLA AS K, A.COLA AS V FROM TB_IN A UNION ALL SELECT B.COLA, B.RV_ACNO FROM TB_IN B",
                "K", "V");
        assertThat(out).doesNotContainKey("K").containsEntry("V", "secMaskByLen");
    }

    @Test
    void aStarBranchOfAUnionCountsEveryPolicyOfItsTable() {
        // 실테이블 * 의 갈래는 자리를 맞출 수 없다 — 다른 갈래의 정책 컬럼이 어느 결과 컬럼으로든 나올 수 있고, * 테이블의
        // 정책 컬럼도 그렇다. 첫 갈래만 보면 그 갈래가 판정에서 빠져 정책 컬럼이 표시 없이 원본으로 나간다.
        assertThat(annotate(acnoAndNames(),
                "SELECT * FROM TB_ETC UNION ALL SELECT A.RV_ACNO FROM TB_IN A", "ETC"))
                .containsEntry("ETC", "secMaskByLen");
        assertThat(annotate(acnoAndNames(),
                "SELECT A.COLA FROM TB_IN A UNION ALL SELECT * FROM TB_ZP", "COLA"))
                .containsEntry("COLA", "secMaskNumber");

        SensitiveMasker.PolicyCatalog withFallback = acnoAndNames().withFallback("secMaskEtc");
        assertThat(annotate(withFallback,
                "SELECT A.RV_ACNO FROM TB_IN A UNION ALL SELECT * FROM TB_ZP", "RV_ACNO"))
                .containsEntry("RV_ACNO", "secMaskEtc");
        assertThat(annotate(withFallback,
                "SELECT * FROM TB_ZP UNION ALL SELECT A.RV_ACNO FROM TB_IN A", "PTTEL_NO"))
                .containsEntry("PTTEL_NO", "secMaskEtc");
        // Fallback Policy Name 이 없으면 SQL 에 먼저 나온 것의 정책명이다.
        assertThat(annotate(acnoAndNames(),
                "SELECT A.RV_ACNO FROM TB_IN A UNION ALL SELECT * FROM TB_ZP", "RV_ACNO"))
                .containsEntry("RV_ACNO", "secMaskByLen");
    }

    @Test
    void valuesThroughADerivedTableAndSelectStar() {
        SensitiveMasker.PolicyCatalog policies = acnoAndNames();

        assertThat(annotate(policies,
                "SELECT X.N FROM (SELECT NVL(RV_ACNO,'-') AS N, COLA FROM TB_IN) X", "N"))
                .containsEntry("N", "secMaskByLen");
        // 실테이블의 * 는 결과 컬럼 이름이 곧 물리 컬럼명이다.
        assertThat(annotate(policies, "SELECT * FROM TB_IN", "RV_ACNO", "COLA"))
                .containsEntry("RV_ACNO", "secMaskByLen").doesNotContainKey("COLA");
    }

    @Test
    void valuesThroughAnAliasedCte() {
        // 별칭을 단 CTE 참조를 놓치면 원천이 CTE 안의 별칭 이름(N)이 되고, 표시 없이 원본으로 나간다.
        assertThat(annotate(acnoAndNames(),
                "WITH B AS (SELECT NVL(RV_ACNO,'-') AS N FROM TB_IN) SELECT X.N FROM B X", "N"))
                .containsEntry("N", "secMaskByLen");
        // 문장 머리의 WITH 는 집합 연산에 붙는다 — 놓치면 CTE 이름 B 를 실테이블로 읽는다.
        assertThat(annotate(acnoAndNames(),
                "WITH B AS (SELECT RV_ACNO AS N FROM TB_IN) SELECT N FROM B UNION ALL SELECT COLA FROM TB_IN", "N"))
                .containsEntry("N", "secMaskByLen");
    }

    @Test
    void mixedPoliciesTakeTheFallbackName() {
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("semantic_tables", List.of(
                model("tb_in", element("rv_acno", "secMaskByLen"), element("rv_dprnm", "secMaskName"),
                        element("cola", null)),
                model("tb_zp", element("pttel_no", "secMaskNumber"), element("rv_dprnm", "secMaskNumber"))));
        SensitiveMasker.PolicyCatalog policies = SensitiveMasker.policyCatalog(manifest).withFallback("secMaskEtc");

        Map<String, String> out = annotate(policies,
                "SELECT A.RV_DPRNM || Z.PTTEL_NO AS CONTACT, NVL(A.RV_ACNO,'-') AS ACNO, A.RV_ACNO || A.COLA AS K, "
                        + "RV_DPRNM AS WHO FROM TB_IN A JOIN TB_ZP Z ON A.COLA = Z.COLA",
                "CONTACT", "ACNO", "K", "WHO");
        // 정책이 다른 두 컬럼, 어느 테이블 것인지 모르는 같은 이름 컬럼(정책이 갈림) — Fallback Policy Name.
        assertThat(out).containsEntry("CONTACT", "secMaskEtc").containsEntry("WHO", "secMaskEtc");
        // 정책 컬럼 하나(일반 값이 섞여도) — 원래 정책명.
        assertThat(out).containsEntry("ACNO", "secMaskByLen").containsEntry("K", "secMaskByLen");
        // 같은 자리의 집합연산 갈래가 정책이 다르면 Fallback Policy Name.
        assertThat(annotate(policies,
                "SELECT A.RV_ACNO AS V FROM TB_IN A UNION SELECT Z.PTTEL_NO FROM TB_ZP Z", "V"))
                .containsEntry("V", "secMaskEtc");
    }

    @Test
    void withoutAFallbackMixedPoliciesTakeTheFirstInTheSql() {
        assertThat(annotate(acnoAndNames(),
                "SELECT A.RV_DPRNM || Z.PTTEL_NO AS CONTACT FROM TB_IN A JOIN TB_ZP Z ON A.COLA = Z.COLA", "CONTACT"))
                .containsEntry("CONTACT", "secMaskName");
    }

    @Test
    void everyMarkedColumnCarriesAPolicyName() {
        Map<String, String> out = annotate(acnoAndNames(),
                "SELECT NVL(A.COLA,'-') AS COLA, COUNT(*) AS RV_CN, A.RV_ACNO || '' AS X FROM TB_IN A "
                        + "UNION SELECT B.COLA, 1, B.COLA FROM TB_IN B",
                "COLA", "RV_CN", "X");
        assertThat(out.values()).allSatisfy(v -> assertThat(v).isNotBlank());
        assertThat(out).containsOnlyKeys("X");

        assertThat(SensitiveMasker.policyCatalog(Map.of("semantic_tables", List.of(Map.of(
                "columns", List.of(element("dept", null))))))).isNull();
    }
}
