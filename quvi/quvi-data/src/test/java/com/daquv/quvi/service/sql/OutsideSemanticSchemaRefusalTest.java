package com.daquv.quvi.service.sql;

import com.daquv.quvi.dto.query.SqlExecutionOption;
import com.daquv.quvi.dto.query.ExecutionRewrite;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import com.daquv.quvi.service.sql.access.AccessShaper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Version 이 거부로 둔(기본) 동안, semantic schema 밖의 테이블이나 열(숨긴 열·한 번도 import 하지 않은
 * 물리 열)을 짚은 문장은 SELECT·WHERE·JOIN 의 ON·USING·ORDER BY·서브쿼리·테이블 함수와 LATERAL VIEW 의 인자 어디에 있든
 * 실행문이 되지 않는다. 테이블 함수·LATERAL·APPLY 는 별칭의 열 목록이나 안쪽 블록이 밝힌 이름만 내므로, 그 옆에 한정자 없이 쓴
 * 숨긴 열도 마찬가지다. {@code *} 는 semantic 열로만 펴지고, SELECT 항목이 아닌 {@code t.*} 와 괄호로 묶은 조인·PIVOT 의 별칭에 붙인 {@code *} 는 거부된다. 그 별칭으로 한정한 숨긴 열도, PIVOT·UNPIVOT 절 안에 쓴 숨긴 열도 거부된다. 숨긴 열과 오타는 같은 문구로 거부된다. database 를 비운 semantic table 은 연결의 database 의 테이블이라 다른 database 의 같은 이름은 밖이다. 허용으로 두면 그 열이 실행되지만, 숨긴 열에 남은 Masking·암호화 값은 걸린다.
 * 열 권한은 설정과 무관하게 걸리고, semantic 열을 가린 것은 권한 거부이지 이 거부가 아니다. 방언의 의사 컬럼은 열이 아니다.
 * 편 {@code *} 는 이름 해소의 하나로 변형 목록에 남는다 — 쓴 {@code *} 가 앵커, 편 열 목록이 결과다.
 *
 * <p>관문은 진짜를 쓴다 — 분석기·셰이퍼·manifest 가 실제로 돈다.
 *
 * Rule: SL-I6, SL-I69, SX-C4
 */
@DisplayName("semantic schema 밖 참조 — 실행 전 거부")
class OutsideSemanticSchemaRefusalTest {

    private static Map<String, Object> element(String name, String column) {
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("name", name);
        element.put("column", column);
        return element;
    }

    private static Map<String, Object> manifest() {
        // 숨긴 열 note 에는 INCLUDED 시절의 Masking·암호화 값이 남아 있다.
        Map<String, Object> hidden = element("secret_note", "note");
        hidden.put("visibility", "EXCLUDED");
        hidden.put("enc_key", "PA");
        hidden.put("mask_level", "HIDE_FROM_USERS");
        hidden.put("mask_format", "FULL");
        return Map.of(
                "semantic_tables", List.of(
                        Map.of("name", "Orders",
                                "node_relation", Map.of("alias", "t_order", "schema_name", "sales"),
                                "columns", List.of(element("amount", "amt"), element("status", "ord_stat"),
                                        element("customer", "cust_id")),
                                "inactive_columns", List.of(hidden)),
                        Map.of("name", "Customers",
                                "node_relation", Map.of("alias", "t_cust", "schema_name", "sales"),
                                "columns", List.of(element("id", "cust_id"), element("name", "cust_nm")),
                                "access_rules", List.of(Map.of("type", "column", "enforcement", "mandatory",
                                        "expression", "cust_id")))),
                "expressions", List.of());
    }

    private static final DbSource JDBC = DbSource.builder()
            .id(7L).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC).databaseName("db").build();
    private static final DbSource PROXY = DbSource.builder()
            .id(8L).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.PROXY).databaseName("db").build();
    private static final DbSource ORACLE = DbSource.builder()
            .id(9L).dbType(DbType.ORACLE).connectionType(ConnectionType.JDBC).databaseName("db").build();

    private static final DbSource MSSQL = DbSource.builder()
            .id(10L).dbType(DbType.MSSQL).connectionType(ConnectionType.JDBC).databaseName("db").build();

    private static SemanticLayerLoader loader(Map<String, Object> manifest) {
        return new SemanticLayerLoader(null, null) {
            @Override
            public Map<String, Object> loadSemanticLayer() {
                return manifest;
            }
        };
    }

    /** 숨긴 열의 물리 이름 cust_nm 이, 다른 물리 열을 감싼 INCLUDED 열의 semantic 이름과 같다. */
    private static Map<String, Object> collidingManifest() {
        Map<String, Object> hidden = element("old_name", "cust_nm");
        hidden.put("visibility", "EXCLUDED");
        return Map.of(
                "semantic_tables", List.of(
                        Map.of("name", "Members",
                                "node_relation", Map.of("alias", "t_member", "schema_name", "sales"),
                                "columns", List.of(element("id", "mem_id"), element("cust_nm", "disp_nm")),
                                "inactive_columns", List.of(hidden))),
                "expressions", List.of());
    }

    private static SemanticSqlGateway.Executable run(SemanticSqlGateway gateway, DbSource connection,
                                                     String dialect, String sql) {
        return run(manifest(), gateway, connection, dialect, sql);
    }

    private static SemanticSqlGateway.Executable run(Map<String, Object> manifest, SemanticSqlGateway gateway,
                                                     DbSource connection, String dialect, String sql) {
        SemanticSqlRequest request = SemanticSqlRequest.builder()
                .sql(sql)
                .userId("u-1")
                .connection(connection)
                .option(SqlExecutionOption.EXECUTE)
                .dialect(dialect)
                .analysis(new SqlAnalysisService(loader(manifest), dialect))
                .accessShaper(new AccessShaper(loader(manifest), dialect))
                .build();
        SemanticSqlGateway.Rewritten rewritten = gateway.rewrite(request);
        assertThat(rewritten.rejected()).as(sql).isFalse();
        return gateway.toExecutable(rewritten, request);
    }

    private static SemanticSqlGateway.Executable rejecting(String sql) {
        return run(ExecutableSqlFixtures.gateway(), JDBC, "postgres", sql);
    }

    private static SemanticSqlGateway.Executable allowing(DbSource connection, String sql) {
        return run(ExecutableSqlFixtures.gatewayAllowingOutsideSemanticSchema(), connection, "postgres", sql);
    }

    @Nested
    @DisplayName("거부 모드")
    class Rejecting {

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {
                "SELECT note FROM t_order",
                "SELECT Orders.secret_note FROM Orders",
                "SELECT amt FROM t_order WHERE raw_flag = 'Y'",
                "SELECT o.amt FROM t_order o JOIN t_cust c ON o.note = c.cust_id",
                "SELECT amt FROM t_order ORDER BY note",
                "SELECT amt FROM t_order WHERE cust_id IN (SELECT cust_id FROM t_cust WHERE raw_flag = 'Y')",
                "SELECT amount FROM Orders o WHERE EXISTS (SELECT 1 FROM t_cust c WHERE c.cust_id = o.note)",
                "WITH x AS (SELECT note FROM t_order) SELECT * FROM x",
                "SELECT o.amt FROM t_order o JOIN t_cust c USING (note)",
                "SELECT o.amt FROM t_order o JOIN (SELECT 'abc' AS note) d USING (note)",
                "SELECT o.amt FROM (t_order o JOIN t_cust c ON o.note = c.cust_id)",
                "SELECT o.amt FROM t_order o CROSS JOIN UNNEST(o.note) AS u(v)",
                "SELECT o.amt FROM t_order o, UNNEST(note) AS u(v)",
                "SELECT note FROM t_order CROSS JOIN UNNEST(ARRAY[1]) AS u(v)",
                "SELECT note FROM t_order CROSS JOIN UNNEST(ARRAY[1]) AS u",
                "SELECT note FROM t_order, generate_series(1, 3)",
                "SELECT note FROM t_order, generate_series(1, 3) AS g",
                "SELECT note FROM t_order o, LATERAL (SELECT o.amt AS one) x",
                "SELECT amt FROM t_order WHERE EXISTS (SELECT 1 FROM UNNEST(ARRAY[1]) AS u(v) WHERE note = 'x')"})
        @DisplayName("숨긴 열·import 하지 않은 열을 어디에 써도 실행문이 되지 않는다")
        void outsideColumnNeverBecomesExecutable(String sql) {
            SemanticSqlGateway.Executable executable = rejecting(sql);

            assertThat(executable.sql()).isNull();
            assertThat(executable.rejected()).isTrue();
            assertThat(executable.semanticSchemaRefusal().code()).isEqualTo(SemanticSchemaRefusal.UNKNOWN_COLUMN);
            assertThat(executable.accessRejected()).isFalse();
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {
                "SELECT * FROM orders orders",
                "SELECT orders.amt FROM orders AS orders",
                "SELECT amt FROM orders WHERE EXISTS (SELECT 1 FROM t_cust orders)",
                "SELECT amt FROM orders CROSS JOIN (SELECT 1 AS one) orders"})
        @DisplayName("별칭과 접어서 같아 쓰인 그대로 남은 이름은 물리 테이블이다 — semantic table 로 받아 주지 않는다")
        void semanticNameLeftAsWrittenBesideItsAliasIsAPhysicalTable(String sql) {
            SemanticSqlGateway.Executable executable = rejecting(sql);

            assertThat(executable.sql()).as(sql).isNull();
            assertThat(executable.semanticSchemaRefusal().code()).isEqualTo(SemanticSchemaRefusal.UNKNOWN_TABLE);
            assertThat(executable.semanticSchemaRefusal().names()).containsExactly("orders");
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {
                "SELECT amount FROM orders o",
                "SELECT orders.amount FROM Orders AS orders",
                "SELECT amt FROM t_order AS t_order",
                "SELECT amt FROM t_order AS orders"})
        @DisplayName("별칭이 semantic 이름·물리 이름과 같아도 읽는 테이블이 semantic table 이면 통과한다")
        void aliasEqualToANameOfTheTableItReadsPasses(String sql) {
            assertThat(rejecting(sql).semanticSchemaRefusal()).as(sql).isNull();
        }

        @Test
        @DisplayName("LATERAL VIEW 가 펴는 숨긴 열도 실행문이 되지 않는다")
        void outsideColumnInLateralViewNeverBecomesExecutable() {
            SemanticSqlGateway.Executable executable = run(ExecutableSqlFixtures.gateway(), JDBC, "databricks",
                    "SELECT o.amt, e.v FROM t_order o LATERAL VIEW explode(o.note) e AS v");

            assertThat(executable.sql()).isNull();
            assertThat(executable.semanticSchemaRefusal().names()).containsExactly("note");
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {
                "databricks|SELECT note FROM t_order o LATERAL VIEW explode(o.amt) e AS v",
                "databricks|SELECT note FROM t_order o LATERAL VIEW explode(o.amt) e",
                "tsql|SELECT note FROM t_order o CROSS APPLY (SELECT o.amt AS one) x",
                "tsql|SELECT note FROM t_order o CROSS APPLY STRING_SPLIT(o.ord_stat, ',') s"})
        @DisplayName("LATERAL VIEW·APPLY 가 낼 수 없는 숨긴 열을 한정자 없이 읽어도 실행문이 되지 않는다")
        void bareOutsideColumnBesideLateralViewOrApplyNeverBecomesExecutable(String dialectAndSql) {
            String[] parts = dialectAndSql.split("\\|", 2);
            SemanticSqlGateway.Executable executable = run(ExecutableSqlFixtures.gateway(), JDBC, parts[0], parts[1]);

            assertThat(executable.sql()).as(parts[1]).isNull();
            assertThat(executable.semanticSchemaRefusal().names()).containsExactly("note");
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {
                "databricks|SELECT amt, v FROM t_order o LATERAL VIEW explode(o.amt) e AS v",
                "tsql|SELECT amt, one FROM t_order o CROSS APPLY (SELECT o.amt AS one) x",
                "tsql|SELECT amt, s.value FROM t_order o CROSS APPLY STRING_SPLIT(o.ord_stat, ',') s"})
        @DisplayName("LATERAL VIEW·APPLY 가 내는 이름과 그 별칭으로 쓴 열은 통과한다")
        void namesALateralViewOrApplyReturnsPass(String dialectAndSql) {
            String[] parts = dialectAndSql.split("\\|", 2);
            SemanticSqlGateway.Executable executable = run(ExecutableSqlFixtures.gateway(), JDBC, parts[0], parts[1]);

            assertThat(executable.semanticSchemaRefusal()).as(parts[1]).isNull();
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {
                "SELECT cust_nm FROM t_member",
                "SELECT m.cust_nm FROM t_member m",
                "SELECT mem_id FROM Members WHERE cust_nm = 'x'"})
        @DisplayName("숨긴 열의 물리 이름은 같은 이름의 semantic 이름이 있어도 숨긴 열이다")
        void hiddenPhysicalNameIsNotCapturedBySemanticName(String sql) {
            SemanticSqlGateway.Executable executable =
                    run(collidingManifest(), ExecutableSqlFixtures.gateway(), JDBC, "postgres", sql);

            assertThat(executable.sql()).isNull();
            assertThat(executable.semanticSchemaRefusal().code()).isEqualTo(SemanticSchemaRefusal.UNKNOWN_COLUMN);
            assertThat(executable.semanticSchemaRefusal().names()).containsExactly("cust_nm");
        }

        @Test
        @DisplayName("Semantic Layer 에 없는 테이블도 밖이다")
        void outsideTableNeverBecomesExecutable() {
            SemanticSqlGateway.Executable executable = rejecting("SELECT a.id FROM t_audit a JOIN t_order o ON 1 = 1");

            assertThat(executable.sql()).isNull();
            assertThat(executable.semanticSchemaRefusal().code()).isEqualTo(SemanticSchemaRefusal.UNKNOWN_TABLE);
            assertThat(executable.semanticSchemaRefusal().names()).containsExactly("t_audit");
        }

        @Test
        @DisplayName("database 를 비운 semantic table 은 연결의 database 의 것이라, 다른 database 의 같은 이름 테이블은 밖이다")
        void sameNamedTableInAnotherDatabaseIsRefused() {
            SemanticSqlGateway.Executable executable = run(ExecutableSqlFixtures.gateway(), MSSQL, "tsql",
                    "SELECT amt FROM OtherDb.sales.t_order");

            assertThat(executable.sql()).isNull();
            assertThat(executable.semanticSchemaRefusal().code()).isEqualTo(SemanticSchemaRefusal.UNKNOWN_TABLE);
            assertThat(executable.semanticSchemaRefusal().names()).containsExactly("OtherDb.sales.t_order");
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {
                "SELECT amt FROM db.sales.t_order",
                "SELECT amt FROM DB.sales.t_order",
                "SELECT amt FROM sales.t_order"})
        @DisplayName("연결의 database 를 적은 것과 비운 것은 같은 테이블이다")
        void spelledOutDefaultDatabasePasses(String sql) {
            assertThat(run(ExecutableSqlFixtures.gateway(), MSSQL, "tsql", sql).semanticSchemaRefusal()).isNull();
            assertThat(run(ExecutableSqlFixtures.gateway(), MSSQL, "tsql", sql).sql()).isNotNull();
        }

        @Test
        @DisplayName("위임 연결의 Database 칸은 표시용 이름일 수 있어 적힌 database 와 견주지 않는다")
        void proxyDatabaseLabelIsNotCompared() {
            assertThat(run(ExecutableSqlFixtures.gateway(), PROXY, "postgres",
                    "SELECT amt FROM real_db.sales.t_order").semanticSchemaRefusal()).isNull();
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {
                "SELECT * FROM ((SELECT 1 AS one) d JOIN t_audit a ON 1 = 1)",
                "SELECT j.* FROM ((SELECT 1 AS one) d JOIN t_audit a ON 1 = 1) AS j",
                "SELECT * FROM ((VALUES (1)) v(one) JOIN t_audit a ON 1 = 1)",
                "SELECT * FROM (LATERAL (SELECT 1 AS one) d JOIN t_audit a ON 1 = 1)",
                "SELECT * FROM ((t_cust c JOIN (SELECT 1 AS one) d ON 1 = 1) JOIN t_audit a ON 1 = 1)",
                "SELECT c.cust_id FROM t_cust c JOIN ((SELECT 1 AS one) d JOIN t_audit a ON 1 = 1) ON 1 = 1"})
        @DisplayName("FROM 괄호 안에서 파생 테이블이나 또 다른 묶음 뒤에 이은 테이블도 판정한다")
        void outsideTableJoinedAfterADerivedTableInParenthesesIsRefused(String sql) {
            SemanticSqlGateway.Executable executable = rejecting(sql);

            assertThat(executable.sql()).as(sql).isNull();
            assertThat(executable.semanticSchemaRefusal().code()).isEqualTo(SemanticSchemaRefusal.UNKNOWN_TABLE);
            assertThat(executable.semanticSchemaRefusal().names()).containsExactly("t_audit");
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {
                "note|SELECT o.note FROM ((SELECT 1 AS one) d JOIN t_order o ON 1 = 1)",
                "note|SELECT o.amt FROM ((SELECT 1 AS one) d JOIN t_order o ON o.note = 'x')",
                "note|SELECT o.amt FROM ((SELECT 'x' AS note) d JOIN t_order o USING (note))",
                "j.*|SELECT j.* FROM ((SELECT 1 AS one) d JOIN t_order o ON 1 = 1) AS j"})
        @DisplayName("파생 테이블 뒤에 이은 semantic table 의 숨긴 열은 거부된다")
        void hiddenColumnJoinedAfterADerivedTableInParenthesesIsRefused(String nameAndSql) {
            String[] parts = nameAndSql.split("\\|", 2);
            SemanticSqlGateway.Executable executable = rejecting(parts[1]);

            assertThat(executable.sql()).as(parts[1]).isNull();
            assertThat(executable.semanticSchemaRefusal().code()).isEqualTo(SemanticSchemaRefusal.UNKNOWN_COLUMN);
            assertThat(executable.semanticSchemaRefusal().names()).containsExactly(parts[0]);
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {
                "t_audit|SELECT o.amt FROM (t_order o JOIN t_order p ON EXISTS (SELECT 1 FROM t_audit))",
                "note|SELECT o.amt FROM (t_order o JOIN t_order p ON o.amt IN (SELECT note FROM t_order))",
                "t_audit|SELECT c.cust_id FROM t_cust c JOIN (t_order o JOIN t_order p"
                        + " ON EXISTS (SELECT 1 FROM t_audit)) ON 1 = 1",
                "note|SELECT o.amt FROM ((t_order o JOIN t_order p ON o.amt IN (SELECT note FROM t_order))"
                        + " JOIN t_order q ON 1 = 1)",
                "note|SELECT o.amt FROM ((SELECT 1 AS one) d JOIN t_order o"
                        + " ON o.amt IN (SELECT 1 UNION SELECT note FROM t_order))"})
        @DisplayName("괄호로 묶은 조인의 ON 에 든 서브쿼리도 판정한다")
        void outsideReferenceInASubqueryOfAParenthesizedJoinOnIsRefused(String nameAndSql) {
            String[] parts = nameAndSql.split("\\|", 2);
            SemanticSqlGateway.Executable executable = rejecting(parts[1]);

            assertThat(executable.sql()).as(parts[1]).isNull();
            assertThat(executable.semanticSchemaRefusal().names()).containsExactly(parts[0]);
        }

        @Test
        @DisplayName("괄호로 묶은 조인의 ON 에 든 서브쿼리가 semantic 열만 읽으면 통과한다")
        void semanticSubqueryInAParenthesizedJoinOnPasses() {
            assertThat(rejecting("SELECT o.amt FROM (t_order o JOIN t_order p"
                    + " ON o.cust_id IN (SELECT c.cust_id FROM t_cust c WHERE c.cust_id = p.cust_id))").sql())
                    .isNotNull();
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {
                "postgres|t_audit|SELECT 1 FROM generate_series(1, (SELECT count(*) FROM t_audit)) g",
                "postgres|note|SELECT o.amt FROM t_order o"
                        + " JOIN generate_series(1, (SELECT max(note) FROM t_order)) g ON 1 = 1",
                "postgres|note|SELECT o.amt FROM t_order o, generate_series(1, (SELECT max(note) FROM t_order)) g",
                "postgres|note|SELECT o.amt FROM t_order o,"
                        + " LATERAL generate_series(1, (SELECT max(note) FROM t_order)) g",
                "postgres|t_audit|SELECT o.amt FROM (t_order o"
                        + " JOIN generate_series(1, (SELECT count(*) FROM t_audit)) g ON 1 = 1)",
                "tsql|note|SELECT o.amt FROM t_order o"
                        + " CROSS APPLY STRING_SPLIT((SELECT max(note) FROM t_order), ',') s",
                "databricks|note|SELECT o.amt FROM t_order o"
                        + " LATERAL VIEW explode((SELECT collect_list(note) FROM t_order)) e AS v",
                "clickhouse|t_audit|SELECT o.amt FROM t_order o ARRAY JOIN (SELECT groupArray(id) FROM t_audit) AS a"})
        @DisplayName("테이블 함수의 인자와 LATERAL VIEW·ARRAY JOIN 이 펴는 식에 든 서브쿼리도 판정한다")
        void outsideReferenceInASubqueryOfATableFunctionArgumentIsRefused(String dialectNameAndSql) {
            String[] parts = dialectNameAndSql.split("\\|", 3);
            SemanticSqlGateway.Executable executable = run(ExecutableSqlFixtures.gateway(), JDBC, parts[0], parts[2]);

            assertThat(executable.sql()).as(parts[2]).isNull();
            assertThat(executable.semanticSchemaRefusal().names()).containsExactly(parts[1]);
        }

        @Test
        @DisplayName("테이블 함수의 인자에 든 서브쿼리가 semantic 열만 읽으면 통과한다")
        void semanticSubqueryInATableFunctionArgumentPasses() {
            assertThat(rejecting("SELECT o.amt FROM t_order o"
                    + " JOIN generate_series(1, (SELECT max(amt) FROM t_order)) g ON 1 = 1").sql()).isNotNull();
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {
                "t_audit|SELECT o.amt, x.* FROM t_order o CROSS APPLY (t_audit x JOIN t_order y ON 1 = 1)",
                "t_audit|SELECT o.amt FROM t_order o OUTER APPLY (t_order x JOIN t_audit y ON 1 = 1)",
                "t_audit|SELECT o.amt FROM t_order o CROSS APPLY (t_audit x)",
                "note|SELECT x.note FROM t_order o CROSS APPLY (t_order x JOIN t_order y ON 1 = 1)",
                "note|SELECT note FROM t_order o CROSS APPLY (t_order x JOIN t_order y ON 1 = 1)",
                "note|SELECT o.amt FROM t_order o CROSS APPLY (t_order x JOIN t_order y ON x.note = 'x')",
                "note|SELECT o.amt FROM t_order o CROSS APPLY (t_order x JOIN t_order y"
                        + " ON x.amt IN (SELECT note FROM t_order))",
                "note|SELECT o.amt FROM t_order o CROSS APPLY (t_order x CROSS APPLY STRING_SPLIT(x.note, ',') s)",
                "j.*|SELECT j.* FROM t_order o CROSS APPLY (t_order x JOIN t_order y ON 1 = 1) AS j"})
        @DisplayName("APPLY 의 우변이 괄호로 묶은 조인이면 그 안쪽 테이블과 열도 판정한다")
        void outsideReferenceInAParenthesizedJoinUnderApplyIsRefused(String nameAndSql) {
            String[] parts = nameAndSql.split("\\|", 2);
            SemanticSqlGateway.Executable executable = run(ExecutableSqlFixtures.gateway(), JDBC, "tsql", parts[1]);

            assertThat(executable.sql()).as(parts[1]).isNull();
            assertThat(executable.semanticSchemaRefusal().names()).containsExactly(parts[0]);
        }

        @Test
        @DisplayName("APPLY 의 우변에 괄호로 묶은 semantic table 은 semantic 열만 읽으면 통과하고 * 도 semantic 열로 펴진다")
        void semanticColumnsInAParenthesizedJoinUnderApplyPass() {
            String from = " FROM t_order o CROSS APPLY (t_order x JOIN t_order y ON x.cust_id = o.cust_id)";

            assertThat(run(ExecutableSqlFixtures.gateway(), JDBC, "tsql", "SELECT o.amt, y.ord_stat" + from).sql())
                    .isNotNull();
            assertThat(run(ExecutableSqlFixtures.gateway(), JDBC, "tsql", "SELECT x.*" + from).sql().sql())
                    .startsWith("SELECT x.amt, x.ord_stat, x.cust_id FROM ");
        }

        @Test
        @DisplayName("파생 테이블 뒤에 이은 semantic table 의 * 는 semantic 열로 펴지고 열 권한도 걸린다")
        void starOverAGroupHeadedByADerivedTableExpands() {
            assertThat(rejecting("SELECT * FROM ((SELECT 1 AS one) d JOIN t_order o ON 1 = 1)").sql().sql())
                    .startsWith("SELECT d.*, o.amt, o.ord_stat, o.cust_id FROM ((SELECT 1 AS one) d JOIN sales.t_order o");
            assertThat(rejecting("SELECT * FROM ((SELECT 1 AS one) d JOIN t_cust c ON 1 = 1)").sql().sql())
                    .contains("JOIN (SELECT cust_id FROM sales.t_cust) c");
            assertThat(rejecting("SELECT j.one FROM ((SELECT 1 AS one) d JOIN t_order o ON 1 = 1) AS j").sql())
                    .isNotNull();
        }

        @Test
        @DisplayName("* 와 t.* 는 semantic 열로 펴진다 — 숨긴 열은 실리지 않는다")
        void starExpandsToSemanticColumnsOnly() {
            assertThat(rejecting("SELECT * FROM t_order").sql().sql())
                    .isEqualTo("SELECT amt, ord_stat, cust_id FROM sales.t_order");
            assertThat(rejecting("SELECT o.*, c.cust_id FROM Orders o JOIN t_cust c ON o.customer = c.cust_id")
                    .sql().sql()).startsWith("SELECT o.amt, o.ord_stat, o.cust_id, c.cust_id FROM sales.t_order o");
            assertThat(rejecting("SELECT * FROM t_order o, (SELECT 1 AS one) d").sql().sql())
                    .startsWith("SELECT o.amt, o.ord_stat, o.cust_id, d.* FROM");
        }

        @Test
        @DisplayName("편 * 와 t.* 는 변형 목록에 이름 해소로 남는다 — 쓴 자리가 앵커, 편 열이 결과")
        void spelledStarIsListedAsResolveNames() {
            assertThat(rejecting("SELECT * FROM t_order").rewrites())
                    .contains(ExecutionRewrite.sl("*", "amt, ord_stat, cust_id", "Orders"));
            assertThat(rejecting("SELECT o.*, c.cust_id FROM Orders o JOIN t_cust c ON o.customer = c.cust_id")
                    .rewrites()).contains(ExecutionRewrite.sl("o.*", "o.amt, o.ord_stat, o.cust_id", "Orders"));
            assertThat(rejecting("SELECT * FROM t_cust").rewrites())
                    .noneMatch(r -> "*".equals(r.from()));
        }

        @Test
        @DisplayName("열 투영 뷰가 씌워질 테이블의 * 는 펴지 않는다 — 뷰가 이미 semantic 열로 좁힌다")
        void starOverAColumnProjectedTableIsLeftToTheView() {
            assertThat(rejecting("SELECT * FROM t_cust").sql().sql())
                    .isEqualTo("SELECT * FROM (SELECT cust_id FROM sales.t_cust) t_cust");
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {
                "SELECT row_to_json(o.*) FROM t_order o",
                "SELECT CAST((o.*) AS text) AS v FROM t_order o",
                "SELECT COUNT(DISTINCT o.*) FROM t_order o",
                "SELECT o.amt FROM t_order o WHERE row_to_json(o.*) IS NOT NULL",
                "SELECT o.amt FROM t_order o ORDER BY row_to_json(o.*)",
                "SELECT c.cust_id FROM t_cust c JOIN t_order o ON row_to_json(o.*) IS NOT NULL",
                "SELECT (SELECT row_to_json(o.*)) AS v FROM t_order o",
                "SELECT j.v FROM t_order o CROSS JOIN json_each_text(row_to_json(o.*)) AS j(k, v)"})
        @DisplayName("SELECT 항목이 아닌 t.* 는 숨긴 열까지 읽는다 — 쓴 그대로의 이름으로 거부된다")
        void qualifiedStarThatIsNotASelectItemIsRefused(String sql) {
            SemanticSqlGateway.Executable executable = rejecting(sql);

            assertThat(executable.sql()).as(sql).isNull();
            assertThat(executable.semanticSchemaRefusal().code()).isEqualTo(SemanticSchemaRefusal.UNKNOWN_COLUMN);
            assertThat(executable.semanticSchemaRefusal().names()).containsExactly("o.*");
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {
                "SELECT COUNT(o.*) FROM t_order o",
                "SELECT row_to_json(d.*) FROM (SELECT amt FROM t_order) d",
                "WITH x AS (SELECT * FROM t_order) SELECT row_to_json(x.*) FROM x",
                "SELECT row_to_json(c.*) FROM t_cust c"})
        @DisplayName("행만 세는 COUNT(t.*), 문장이 정의한 소스와 열 투영 뷰가 씌워질 테이블의 t.* 는 어디에 써도 통과한다")
        void qualifiedStarThatReadsNoOutsideColumnPasses(String sql) {
            SemanticSqlGateway.Executable executable = rejecting(sql);

            assertThat(executable.semanticSchemaRefusal()).as(sql).isNull();
            assertThat(executable.sql()).as(sql).isNotNull();
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {
                "SELECT j.* FROM (t_order o JOIN t_cust c ON o.cust_id = c.cust_id) AS j",
                "SELECT row_to_json(j.*) FROM (t_order o JOIN t_cust c ON o.cust_id = c.cust_id) AS j",
                "SELECT (SELECT row_to_json(j.*)) AS v FROM (t_order o JOIN t_cust c ON o.cust_id = c.cust_id) AS j",
                "SELECT j.* FROM (t_cust j JOIN t_order o ON o.cust_id = j.cust_id) AS j"})
        @DisplayName("괄호로 묶은 조인의 별칭에 붙인 * 는 안쪽 테이블의 숨긴 열까지 읽는다 — 쓴 그대로의 이름으로 거부된다")
        void starOfAParenthesizedJoinAliasIsRefused(String sql) {
            SemanticSqlGateway.Executable executable = rejecting(sql);

            assertThat(executable.sql()).as(sql).isNull();
            assertThat(executable.semanticSchemaRefusal().code()).isEqualTo(SemanticSchemaRefusal.UNKNOWN_COLUMN);
            assertThat(executable.semanticSchemaRefusal().names()).containsExactly("j.*");
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {
                "SELECT p.* FROM t_order PIVOT (SUM(amt) FOR ord_stat IN ([A], [B])) AS p",
                "SELECT c.cust_id, p.* FROM t_cust c JOIN t_order PIVOT (SUM(amt) FOR ord_stat IN ([A], [B])) AS p"
                        + " ON 1 = 1"})
        @DisplayName("PIVOT 의 별칭에 붙인 * 는 집계하지 않은 숨긴 열까지 읽는다 — 쓴 그대로의 이름으로 거부된다")
        void starOfAPivotAliasIsRefused(String sql) {
            SemanticSqlGateway.Executable executable =
                    run(manifest(), ExecutableSqlFixtures.gateway(), JDBC, "tsql", sql);

            assertThat(executable.sql()).as(sql).isNull();
            assertThat(executable.semanticSchemaRefusal().code()).isEqualTo(SemanticSchemaRefusal.UNKNOWN_COLUMN);
            assertThat(executable.semanticSchemaRefusal().names()).containsExactly("p.*");
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {
                "tsql|SELECT j.note FROM (t_order o JOIN t_order c ON o.cust_id = c.cust_id) AS j",
                "tsql|SELECT j.amt FROM (t_order o JOIN t_cust c ON o.cust_id = c.cust_id) AS j WHERE j.note = 'x'",
                "tsql|SELECT (SELECT j.note) AS v FROM (t_order o JOIN t_cust c ON o.cust_id = c.cust_id) AS j",
                "tsql|SELECT p.note FROM t_order PIVOT (SUM(amt) FOR ord_stat IN ([A], [B])) AS p",
                "tsql|SELECT p.A FROM t_order PIVOT (SUM(amt) FOR ord_stat IN ([A], [B])) AS p ORDER BY p.note",
                "bigquery|SELECT p.note FROM t_order PIVOT (SUM(amt) FOR cust_id IN (2023, -1)) AS p",
                "tsql|SELECT j.note FROM (t_order UNPIVOT (val FOR col IN (amt, cust_id)) AS u"
                        + " JOIN t_cust c ON 1 = 1) AS j",
                "tsql|SELECT u.note FROM t_order UNPIVOT (val FOR col IN (amt, cust_id)) AS u",
                "databricks|SELECT p.note FROM t_order PIVOT (SUM(amt) AS total FOR ord_stat IN ('A' AS a)) AS p"})
        @DisplayName("괄호로 묶은 조인·PIVOT 의 별칭으로 한정한 숨긴 열도 그 아래 테이블의 열이다 — 거부된다")
        void hiddenColumnQualifiedByAGroupingAliasIsRefused(String dialectAndSql) {
            String[] parts = dialectAndSql.split("\\|", 2);
            SemanticSqlGateway.Executable executable =
                    run(manifest(), ExecutableSqlFixtures.gateway(), JDBC, parts[0], parts[1]);

            assertThat(executable.sql()).as(parts[1]).isNull();
            assertThat(executable.semanticSchemaRefusal().code()).isEqualTo(SemanticSchemaRefusal.UNKNOWN_COLUMN);
            assertThat(executable.semanticSchemaRefusal().names()).containsExactly("note");
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {
                "tsql|SELECT p.A FROM t_order PIVOT (MAX(note) FOR ord_stat IN ([A], [B])) AS p",
                "tsql|SELECT p.A FROM t_order PIVOT (SUM(amt) FOR note IN ([A], [B])) AS p",
                "tsql|SELECT u.val FROM t_order UNPIVOT (val FOR col IN (note, amt)) AS u",
                "tsql|SELECT u.val FROM (t_order o JOIN t_cust c ON o.cust_id = c.cust_id)"
                        + " UNPIVOT (val FOR col IN (note, amt)) AS u",
                "databricks|SELECT p.a_total FROM t_order PIVOT (MAX(note) AS total FOR ord_stat IN ('A' AS a)) AS p",
                "tsql|SELECT u.val FROM t_order PIVOT (SUM(amt) FOR ord_stat IN ([A], [B])) AS p"
                        + " UNPIVOT (val FOR col IN (A, note)) AS u"})
        @DisplayName("PIVOT·UNPIVOT 절 안에 쓴 숨긴 열도 그 자리 테이블의 열이다 — 집계 인자·FOR 열·UNPIVOT 의 IN 목록 어디든 거부된다")
        void hiddenColumnInsideAPivotClauseIsRefused(String dialectAndSql) {
            String[] parts = dialectAndSql.split("\\|", 2);
            SemanticSqlGateway.Executable executable =
                    run(manifest(), ExecutableSqlFixtures.gateway(), JDBC, parts[0], parts[1]);

            assertThat(executable.sql()).as(parts[1]).isNull();
            assertThat(executable.semanticSchemaRefusal().code()).isEqualTo(SemanticSchemaRefusal.UNKNOWN_COLUMN);
            assertThat(executable.semanticSchemaRefusal().names()).containsExactly("note");
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {
                "tsql|SELECT u.val FROM t_order PIVOT (SUM(amt) FOR ord_stat IN ([A], [B])) AS p"
                        + " UNPIVOT (val FOR col IN (A, B)) AS u",
                "tsql|SELECT u.val, u.cust_nm FROM (t_order o JOIN t_cust c ON o.cust_id = c.cust_id)"
                        + " UNPIVOT (val FOR col IN (amt, ord_stat)) AS u"})
        @DisplayName("이어 붙인 UNPIVOT 이 앞선 PIVOT 이 만든 열을 접거나, 묶은 조인의 semantic 열을 접으면 통과한다")
        void madeOrSemanticColumnInsideAPivotClausePasses(String dialectAndSql) {
            String[] parts = dialectAndSql.split("\\|", 2);
            SemanticSqlGateway.Executable executable =
                    run(manifest(), ExecutableSqlFixtures.gateway(), JDBC, parts[0], parts[1]);

            assertThat(executable.semanticSchemaRefusal()).as(parts[1]).isNull();
            assertThat(executable.sql()).as(parts[1]).isNotNull();
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {
                "tsql|SELECT j.amt, j.cust_nm FROM (t_order o JOIN t_cust c ON o.cust_id = c.cust_id) AS j",
                "tsql|SELECT p.A, p.B, p.cust_id FROM t_order PIVOT (SUM(amt) FOR ord_stat IN ([A], [B])) AS p",
                "tsql|SELECT u.val, u.col, u.ord_stat FROM t_order UNPIVOT (val FOR col IN (amt, cust_id)) AS u",
                "databricks|SELECT p.a_total, p.cust_id FROM t_order"
                        + " PIVOT (SUM(amt) AS total FOR ord_stat IN ('A' AS a)) AS p",
                "snowflake|SELECT p.\"'A'\", p.cust_id FROM t_order PIVOT (SUM(amt) FOR ord_stat IN ('A', 'B')) AS p",
                "bigquery|SELECT p._2023, p.minus_1, p._1_point_0 FROM t_order"
                        + " PIVOT (SUM(amt) FOR cust_id IN (2023, -1, 1.0)) AS p",
                "tsql|SELECT j.val, j.cust_nm FROM (t_order UNPIVOT (val FOR col IN (amt, cust_id)) AS u"
                        + " JOIN t_cust c ON 1 = 1) AS j",
                "tsql|SELECT k.A FROM ((t_order PIVOT (SUM(amt) FOR ord_stat IN ([A], [B])) AS p"
                        + " JOIN t_cust c ON 1 = 1) AS j JOIN t_cust z ON 1 = 1) AS k"})
        @DisplayName("그 별칭으로 한정한 semantic 열과 PIVOT·UNPIVOT 이 만든 열은 통과한다")
        void semanticOrMadeColumnQualifiedByAGroupingAliasPasses(String dialectAndSql) {
            String[] parts = dialectAndSql.split("\\|", 2);
            SemanticSqlGateway.Executable executable =
                    run(manifest(), ExecutableSqlFixtures.gateway(), JDBC, parts[0], parts[1]);

            assertThat(executable.semanticSchemaRefusal()).as(parts[1]).isNull();
            assertThat(executable.sql()).as(parts[1]).isNotNull();
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {
                "SELECT COUNT(j.*) FROM (t_order o JOIN t_cust c ON o.cust_id = c.cust_id) AS j",
                "SELECT j.amt FROM (t_order o JOIN t_cust c ON o.cust_id = c.cust_id) AS j",
                "SELECT j.* FROM (t_cust c JOIN (SELECT amt FROM t_order) d ON 1 = 1) AS j",
                "SELECT p.* FROM (SELECT amt, ord_stat FROM t_order) d PIVOT (SUM(amt) FOR ord_stat IN ([A], [B])) AS p"})
        @DisplayName("묶인 소스가 문장이 정의한 것이거나 열 투영 뷰로 좁혀지면 그 별칭의 * 도 통과한다 — 행만 세는 COUNT 도 같다")
        void starOfAGroupingAliasThatReadsNoOutsideColumnPasses(String sql) {
            SemanticSqlGateway.Executable executable =
                    run(manifest(), ExecutableSqlFixtures.gateway(), JDBC, "tsql", sql);

            assertThat(executable.semanticSchemaRefusal()).as(sql).isNull();
            assertThat(executable.sql()).as(sql).isNotNull();
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {
                "WITH x AS (SELECT amt AS total FROM t_order) SELECT total FROM x ORDER BY total",
                "SELECT amount AS a FROM Orders ORDER BY a",
                "SELECT d.one FROM (SELECT 1 AS one) d",
                "SELECT amt FROM t_order o WHERE EXISTS (SELECT 1 FROM t_cust c WHERE c.cust_id = o.cust_id)",
                "SELECT COUNT(*) FROM t_order"})
        @DisplayName("문장이 정의한 이름은 판정하지 않는다")
        void statementDefinedNamesPass(String sql) {
            assertThat(rejecting(sql).semanticSchemaRefusal()).isNull();
            assertThat(rejecting(sql).sql()).isNotNull();
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {
                "SELECT o.amt FROM t_order o JOIN t_cust c USING (cust_id)",
                "SELECT o.amt FROM t_order o JOIN (SELECT 1 AS cust_id) d USING (cust_id)",
                "SELECT o.amt FROM (t_order o JOIN t_cust c ON o.cust_id = c.cust_id)",
                "SELECT o.amt, u.v FROM t_order o CROSS JOIN UNNEST(ARRAY[o.amt]) AS u(v)",
                "SELECT amt, v FROM t_order CROSS JOIN UNNEST(ARRAY[amt]) AS u(v)",
                "SELECT amt, u, ordinality FROM t_order CROSS JOIN UNNEST(ARRAY[amt]) WITH ORDINALITY AS u",
                "SELECT amt, n, g.n FROM t_order, generate_series(1, 3) AS g(n)",
                "SELECT amt, one FROM t_order o, LATERAL (SELECT o.amt AS one) x"})
        @DisplayName("FROM 안에서 semantic 열만 짚으면 통과한다")
        void semanticColumnsInFromPass(String sql) {
            assertThat(rejecting(sql).semanticSchemaRefusal()).as(sql).isNull();
        }

        @Test
        @DisplayName("숨긴 열과 오타는 같은 문구로 거부된다 — 쓴 이름만 다르다")
        void hiddenAndTypoAreRefusedAlike() {
            SemanticSchemaRefusal hidden = rejecting("SELECT note FROM t_order").semanticSchemaRefusal();
            SemanticSchemaRefusal typo = rejecting("SELECT nnote FROM t_order").semanticSchemaRefusal();

            assertThat(hidden.code()).isEqualTo(typo.code());
            assertThat(hidden.names()).containsExactly("note");
            assertThat(typo.names()).containsExactly("nnote");
            assertThat(hidden.message().replace("'note'", "'?'")).isEqualTo(typo.message().replace("'nnote'", "'?'"));
            assertThat(hidden.message()).contains("not in the semantic schema");
        }

        @Test
        @DisplayName("열 권한이 가린 semantic 열은 권한 거부다 — 이 거부와 다른 등급이다")
        void columnPermissionIsADifferentGrade() {
            SemanticSqlGateway.Executable executable = rejecting("SELECT cust_nm FROM t_cust");

            assertThat(executable.semanticSchemaRefusal()).isNull();
            assertThat(executable.accessRejected()).isTrue();
            assertThat(executable.deniedColumns()).containsExactly("Customers.name (t_cust.cust_nm)");
        }

        @Test
        @DisplayName("방언의 의사 컬럼은 열이 아니다")
        void pseudoColumnPasses() {
            SemanticSqlGateway.Executable executable = run(ExecutableSqlFixtures.gateway(), ORACLE, "oracle",
                    "SELECT amt FROM t_order WHERE ROWNUM <= 10");

            assertThat(executable.semanticSchemaRefusal()).isNull();
            assertThat(executable.sql().sql()).contains("ROWNUM <= 10");
        }
    }

    @Nested
    @DisplayName("허용 모드")
    class Allowing {

        @Test
        @DisplayName("밖의 열도 실행되고 * 는 펴지 않는다")
        void outsideColumnRuns() {
            assertThat(allowing(JDBC, "SELECT note FROM t_order").sql()).isNotNull();
            assertThat(allowing(JDBC, "SELECT * FROM t_order").sql().sql()).isEqualTo("SELECT * FROM sales.t_order");
        }

        @Test
        @DisplayName("숨긴 열에 남은 암호화 키는 그 열의 조건값을 감싼다")
        void leftoverEncryptionKeyStillWraps() {
            SemanticSqlGateway.Executable executable = allowing(PROXY, "SELECT amt FROM t_order WHERE note = 'abc'");

            assertThat(executable.sql().sql()).contains("'{{enc.PA:abc}}'");
        }

        @Test
        @DisplayName("숨긴 열에 남은 Masking 값은 결과 Masking 사전에 실린다")
        void leftoverMaskingStillApplies() {
            SensitiveMasker.Catalog catalog = SensitiveMasker.userCatalog(manifest());

            assertThat(catalog).isNotNull();
            assertThat(catalog.sensitive()).containsKey("note");
        }

        @Test
        @DisplayName("열 권한은 설정과 무관하게 걸린다")
        void columnPermissionStillApplies() {
            SemanticSqlGateway.Executable executable = allowing(JDBC, "SELECT cust_nm FROM t_cust");

            assertThat(executable.accessRejected()).isTrue();
            assertThat(executable.sql()).isNull();
        }
    }
}
