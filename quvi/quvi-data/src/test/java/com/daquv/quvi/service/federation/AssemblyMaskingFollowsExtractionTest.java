package com.daquv.quvi.service.federation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlExecutionOption;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlRequest;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.analyze.SqlAnalyzer;
import com.daquv.quvi.service.sql.mask.MaskedValueRegistry;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import org.junit.jupiter.api.Test;

/**
 * Purpose: invariant — 적재 위의 조립 결과 컬럼은 물리 컬럼으로 판정한다. 추출에서 별칭만 붙여 실은 Masking 컬럼은 그 형식으로,
 * 가공식으로 실은 Masking 컬럼은 평문 컬럼 이름을 달았어도 통째로 가려지고, 조립 문장이 Masking 컬럼 이름을 짚지 않아도 그렇다.
 * 조립 문장이 {@code *} 로 읽은 컬럼도 이름이 아니라 그 적재의 되짚기로 판정한다. 추출이 {@code *} 로 실은 컬럼은 제 물리 컬럼으로
 * 되짚혀 평문 컬럼은 그대로 나가고, 그 옆의 가공식은 통째로 가려진다. Masking 컬럼에 닿지 않은 추출 위의 조립은 가리지 않는다.
 *
 * <p>추출·조립 문장은 실제 분석기로 읽는다 — 손으로 넣은 되짚기로는 분석기 → 적재 기록 → 판정의 계약이 잠기지 않는다.
 *
 * Rule: DM-I5, FED-I13.1
 */
class AssemblyMaskingFollowsExtractionTest {

    private static final String WF = "wf-1";
    private static final String LOAD = "cust_1";
    private static final String OTHER = "cust_2";

    private static final SensitiveMasker.Catalog CATALOG = new SensitiveMasker.Catalog(
            Map.of("ssn", MaskFormat.LAST4), Set.of("ssn", "name", "nick_name", "region"));

    private final LoadLineageRegistry registry = new LoadLineageRegistry();

    private void extract(String sql, String... loadedColumns) {
        extractInto(LOAD, sql, loadedColumns);
    }

    private void extractInto(String load, String sql, String... loadedColumns) {
        SqlAnalyzer.Analysis a = SqlAnalyzer.analyze(sql, "postgres", null, false);
        List<ColumnHeader> columns = new ArrayList<>();
        for (String c : loadedColumns) {
            columns.add(new ColumnHeader(c, ColumnType.VARCHAR));
        }
        registry.recordMasking(WF, load, sql, a.maskingAliasTrace(), columns);
    }

    private LoadLineageRegistry.MaskingTrace assembly(String sql) {
        SqlAnalyzer.Analysis a = SqlAnalyzer.analyze(sql, "duckdb", null, false);
        return registry.toMasking(WF, sql, a.maskingAliasTrace(), a.selectSourceTables(), Set.of(LOAD, OTHER));
    }

    private static List<ColumnHeader> headers(String... names) {
        List<ColumnHeader> out = new ArrayList<>();
        for (String n : names) {
            out.add(new ColumnHeader(n, ColumnType.VARCHAR));
        }
        return out;
    }

    private Map<Integer, MaskFormat> plan(String assemblySql, String... resultColumns) {
        LoadLineageRegistry.MaskingTrace masking = assembly(assemblySql);
        return SensitiveMasker.newBatchMasker(CATALOG, assemblySql, masking.aliasTrace(), masking.reach())
                .columnPlan(headers(resultColumns));
    }

    @Test
    void aMaskingColumnRenamedAtExtractionIsMaskedWithItsFormat() {
        extract("SELECT c.ssn AS id_no, c.name FROM customer c", "id_no", "name");

        assertThat(plan("SELECT id_no, name FROM cust_1", "id_no", "name"))
                .isEqualTo(Map.of(0, MaskFormat.LAST4));
    }

    @Test
    void aMaskingColumnTransformedAtExtractionIsMaskedWhole() {
        extract("SELECT SUBSTR(c.ssn, 1, 6) AS birth, c.name FROM customer c", "birth", "name");

        assertThat(plan("SELECT birth, name FROM cust_1", "birth", "name"))
                .isEqualTo(Map.of(0, MaskFormat.FULL));
    }

    @Test
    void aTransformedColumnNamedLikeAPlaintextColumnIsMaskedWhole() {
        extract("SELECT COALESCE(c.nick_name, c.ssn) AS nick_name FROM customer c", "nick_name");

        assertThat(plan("SELECT nick_name FROM cust_1", "nick_name"))
                .isEqualTo(Map.of(0, MaskFormat.FULL));
    }

    @Test
    void aStarOverATransformedColumnNamedLikeTheMaskingColumnIsMaskedWhole() {
        extract("SELECT c.ssn || 'XXXXX' AS ssn, c.name FROM customer c", "ssn", "name");

        for (String sql : List.of("SELECT * FROM cust_1", "SELECT t.* FROM cust_1 t",
                "WITH w AS (SELECT * FROM cust_1) SELECT * FROM w",
                "SELECT * FROM (SELECT * FROM cust_1) x")) {
            assertThat(plan(sql, "ssn", "name")).as(sql).isEqualTo(Map.of(0, MaskFormat.FULL));
        }
    }

    @Test
    void aStarKeepsTheFormatOfAColumnLoadedAsItIs() {
        extract("SELECT c.ssn, c.ssn AS id_no, c.name FROM customer c", "ssn", "id_no", "name");

        assertThat(plan("SELECT * FROM cust_1", "ssn", "id_no", "name"))
                .isEqualTo(Map.of(0, MaskFormat.LAST4, 1, MaskFormat.LAST4));
    }

    @Test
    void aStarColumnThatTwoLoadsCarryFromDifferentPlacesIsMaskedWhole() {
        extract("SELECT c.ssn, c.region FROM customer c", "ssn", "region");
        extractInto(OTHER, "SELECT c.name AS ssn, c.region FROM customer c", "ssn", "region");

        assertThat(plan("SELECT * FROM cust_1 a JOIN cust_2 b USING (region)", "region", "ssn", "ssn"))
                .isEqualTo(Map.of(1, MaskFormat.FULL, 2, MaskFormat.FULL));
        assertThat(plan("SELECT a.*, b.* EXCLUDE (ssn) FROM cust_1 a JOIN cust_2 b USING (region)",
                "region", "ssn", "region")).isEqualTo(Map.of(1, MaskFormat.LAST4));
        assertThat(plan("SELECT a.*, b.ssn FROM cust_1 a JOIN cust_2 b USING (region)", "region", "ssn", "ssn"))
                .as("이름을 적은 평문 컬럼 뒤에 * 가 낸 Masking 컬럼이 숨지 않는다")
                .isEqualTo(Map.of(1, MaskFormat.FULL, 2, MaskFormat.FULL));
    }

    @Test
    void aStarWhoseNamesAreReboundIsMaskedWhole() {
        extract("SELECT c.ssn, c.name FROM customer c", "ssn", "name");

        assertThat(plan("SELECT * REPLACE (ssn || 'XXXX' AS ssn) FROM cust_1", "ssn", "name"))
                .containsEntry(0, MaskFormat.FULL);
        assertThat(plan("WITH w(nick_name, ssn) AS (SELECT ssn, name FROM cust_1) SELECT * FROM w",
                "nick_name", "ssn")).isEqualTo(Map.of(0, MaskFormat.FULL, 1, MaskFormat.FULL));
    }

    @Test
    void anAssemblyOverAnExtractionThatTouchedNoMaskingColumnIsNotMasked() {
        extract("SELECT c.name, c.region FROM customer c", "name", "region");

        assertThat(plan("SELECT region, COUNT(*) AS n FROM cust_1 GROUP BY region", "region", "n")).isEmpty();
    }

    /** 추출을 진짜 관문에 지나게 한다 — {@code *} 를 펴는 것도, 적재에 남길 되짚기를 내는 것도 관문이다. */
    private void extractThroughGate(SemanticSqlGateway gateway, String sql, String... loadedColumns) {
        Map<String, Object> manifest = Map.of("semantic_tables", List.of(Map.of("name", "customer",
                "node_relation", Map.of("alias", "customer"),
                "columns", Stream.of("ssn", "name", "nick_name", "region")
                        .map(c -> Map.of("name", c, "column", c)).toList())), "expressions", List.of());
        SemanticLayerLoader loader = new SemanticLayerLoader(null, null) {
            @Override
            public Map<String, Object> loadSemanticLayer() {
                return manifest;
            }
        };
        SemanticSqlRequest request = SemanticSqlRequest.builder().sql(sql).userId("u-1")
                .connection(ConnectionFixtures.createPostgresConnection()).option(SqlExecutionOption.EXECUTE)
                .dialect("postgres").analysis(new SqlAnalysisService(loader, "postgres"))
                .accessShaper(new AccessShaper(loader, "postgres")).build();
        SemanticSqlGateway.Rewritten rewritten = gateway.rewrite(request);
        SemanticSqlGateway.Executable executable = gateway.toExecutable(rewritten, request);
        assertThat(executable.rejected()).as(sql).isFalse();
        registry.recordMasking(WF, LOAD, executable.sql().sql(), executable.loadMaskingTrace(rewritten),
                headers(loadedColumns));
    }

    @Test
    void aPlainColumnTheExtractionLoadedWithAStarIsNotMasked() {
        for (SemanticSqlGateway gateway : List.of(ExecutableSqlFixtures.gateway(),
                ExecutableSqlFixtures.gatewayAllowingOutsideSemanticSchema())) {
            for (String sql : List.of("SELECT * FROM customer", "SELECT c.* FROM customer c",
                    "WITH w AS (SELECT * FROM customer) SELECT * FROM w")) {
                extractThroughGate(gateway, sql, "ssn", "name", "nick_name", "region");

                assertThat(plan("SELECT name, ssn AS id_no FROM cust_1", "name", "id_no")).as(sql)
                        .isEqualTo(Map.of(1, MaskFormat.LAST4));
                assertThat(plan("SELECT * FROM cust_1", "ssn", "name", "nick_name", "region")).as(sql)
                        .isEqualTo(Map.of(0, MaskFormat.LAST4));
            }
        }
    }

    @Test
    void anExpressionBesideTheStarOfAnExtractionIsMaskedWhole() {
        extractThroughGate(ExecutableSqlFixtures.gateway(),
                "SELECT c.*, SUBSTR(c.ssn, 1, 6) AS birth, c.ssn || 'X' AS nick_name FROM customer c",
                "ssn", "name", "nick_name", "region", "birth");

        assertThat(plan("SELECT name, birth, nick_name FROM cust_1", "name", "birth", "nick_name"))
                .isEqualTo(Map.of(1, MaskFormat.FULL, 2, MaskFormat.FULL));
    }

    @Test
    void aStarOfAnExtractionThatReplacesAValueIsMaskedWhole() {
        extractThroughGate(ExecutableSqlFixtures.gatewayAllowingOutsideSemanticSchema(),
                "SELECT * REPLACE (ssn AS name) FROM customer", "ssn", "name", "nick_name", "region");

        assertThat(plan("SELECT name FROM cust_1", "name")).isEqualTo(Map.of(0, MaskFormat.FULL));
    }

    @Test
    void theStoredVerdictOfTheAssemblyMasksTheSameColumns() {
        extract("SELECT SUBSTR(c.ssn, 1, 6) AS birth, c.name FROM customer c", "birth", "name");
        String sql = "SELECT birth, name FROM cust_1";
        LoadLineageRegistry.MaskingTrace masking = assembly(sql);
        MaskedValueRegistry book = new MaskedValueRegistry();
        book.newBatchMasker(WF, CATALOG, sql, masking.aliasTrace(), masking.reach());

        book.recordStatement(WF, sql, headers("birth", "name"));

        assertThat(book.judgementsOf(WF).get(sql).plan()).isEqualTo(Map.of(0, MaskFormat.FULL));
        assertThat(book.columnPlanOf(WF, sql, headers("birth", "name"))).isEqualTo(Map.of(0, MaskFormat.FULL));
        assertThat(book.holdsSensitive(WF)).isTrue();
    }

    @Test
    void theReachStoredWithTheResultJudgesTheAssemblyAgainWithoutTheConditionValues() {
        // 다음 turn 은 지난 조립 결과의 표본을 저장된 라인리지와 reach 로 다시 판정한다 — 이 turn 과 같은 컬럼이 가려져야 하고,
        // 남기는 reach 에는 추출 문장의 조건값이 없어야 한다.
        extract("SELECT SUBSTR(c.ssn, 1, 6) AS birth, c.name FROM customer c WHERE c.region = 'Seoul-17'",
                "birth", "name");
        String sql = "SELECT birth, name FROM cust_1";
        LoadLineageRegistry.MaskingTrace masking = assembly(sql);
        MaskedValueRegistry book = new MaskedValueRegistry();
        book.newBatchMasker(WF, CATALOG, sql, masking.aliasTrace(), masking.reach());

        String stored = SensitiveMasker.reachNames(book.reachOf(WF, sql));

        assertThat(stored).doesNotContain("seoul").doesNotContain("17");
        assertThat(SensitiveMasker.newBatchMasker(CATALOG, sql, book.lineageOf(WF, sql), stored)
                .columnPlan(headers("birth", "name"))).isEqualTo(Map.of(0, MaskFormat.FULL));
        assertThat(SensitiveMasker.newBatchMasker(CATALOG, sql, book.lineageOf(WF, sql), null)
                .columnPlan(headers("birth", "name")))
                .as("reach 없이는 조립 문장이 Masking 컬럼을 짚지 않아 가공한 컬럼이 원본으로 나간다").isEmpty();
    }
}
