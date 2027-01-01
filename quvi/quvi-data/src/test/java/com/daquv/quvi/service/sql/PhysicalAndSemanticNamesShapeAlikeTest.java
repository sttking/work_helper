package com.daquv.quvi.service.sql;

import com.daquv.quvi.dto.query.SqlExecutionOption;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 감싼 테이블(semantic 이름 ≠ 물리 이름)에 행·열·deny 규칙이 걸려 있을 때, 그 테이블을 semantic 이름으로
 * 쓰든 물리 이름으로 쓰든(schema 없이·schema 를 붙여·대소문자를 달리·인용해) 셰이핑된 문장과 판정이 같다. 다른 schema 의 같은
 * 이름은 그 테이블이 아니다. 결과 헤더만 쓴 이름을 따른다.
 *
 * <p>분석기·셰이퍼·관문 모두 진짜다 — 이름 해소와 셰이핑이 서로 다른 색인으로 테이블을 찾으면 한쪽 철자에서만 규칙이 빠진다.
 *
 * 분석기가 실패해 이름이 풀리지 않은 원문이 뒤로 가도 deny·열 판정은 semantic 이름으로 같은 테이블에 걸린다.
 *
 * Rule: SL-I2, AS-I19
 */
@DisplayName("semantic 이름과 물리 이름 — 같은 셰이핑, 같은 판정")
class PhysicalAndSemanticNamesShapeAlikeTest {

    private static final Map<String, Object> MANIFEST = Map.of(
            "semantic_tables", List.of(Map.of(
                    "name", "Orders",
                    "node_relation", Map.of("alias", "t_order", "schema_name", "sales"),
                    "columns", List.of(
                            Map.of("name", "amount", "column", "amt"),
                            Map.of("name", "dept", "column", "dept_cd"),
                            Map.of("name", "note", "column", "memo")),
                    "access_rules", List.of(
                            Map.of("type", "where", "enforcement", "mandatory", "expression", "dept_cd = 'D1'"),
                            Map.of("type", "column", "enforcement", "mandatory", "expression", "amt, dept_cd"),
                            Map.of("type", "deny", "enforcement", "mandatory", "expression", "{{grade}} IN ('A')")))),
            "expressions", List.of());

    private static final DbSource JDBC = DbSource.builder()
            .id(7L).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC).databaseName("db").build();
    private static final RequestAttributes ALLOWED = RequestAttributes.of(Map.of("grade", "A"));
    private static final RequestAttributes DENIED = RequestAttributes.of(Map.of("grade", "B"));

    private static SemanticSqlGateway.Executable run(String sql, RequestAttributes attributes) {
        return run(sql, attributes, false);
    }

    /** @param analyzerFails 분석기가 실패해 이름 해소 없이 원문이 그대로 뒤로 가는 경로 */
    private static SemanticSqlGateway.Executable run(String sql, RequestAttributes attributes, boolean analyzerFails) {
        SemanticLayerLoader loader = new SemanticLayerLoader(null, null) {
            @Override
            public Map<String, Object> loadSemanticLayer() {
                return MANIFEST;
            }
        };
        SqlAnalysisService analysis = new SqlAnalysisService(loader, "postgres");
        if (analyzerFails) {
            SqlAnalysisService real = analysis;
            analysis = mock(SqlAnalysisService.class);
            when(analysis.analyze(any(), anyBoolean())).thenThrow(new IllegalStateException("analyzer down"));
            when(analysis.compile(any())).thenAnswer(inv -> real.compile(inv.getArgument(0)));
        }
        SemanticSqlRequest request = SemanticSqlRequest.builder()
                .sql(sql)
                .userId("u-1")
                .attributes(attributes)
                .connection(JDBC)
                .option(SqlExecutionOption.EXECUTE)
                .dialect("postgres")
                .analysis(analysis)
                .accessShaper(new AccessShaper(loader, "postgres"))
                .build();
        SemanticSqlGateway gateway = ExecutableSqlFixtures.gateway();
        return gateway.toExecutable(gateway.rewrite(request), request);
    }

    private static final String SHAPED = "SELECT amt FROM (SELECT amt, dept_cd FROM sales.t_order WHERE (dept_cd = 'D1'))"
            + " t_order WHERE dept_cd > 'A'";

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
            "SELECT amt FROM t_order WHERE dept_cd > 'A'",
            "SELECT amt FROM sales.t_order WHERE dept_cd > 'A'",
            "SELECT AMT FROM T_ORDER WHERE DEPT_CD > 'A'",
            "SELECT amt FROM \"t_order\" WHERE dept_cd > 'A'"})
    @DisplayName("물리 이름으로 쓴 문장은 semantic 이름으로 쓴 문장과 같은 셰이핑을 받는다 — 헤더 별칭만 다르다")
    void physicalSpellingsShapeLikeTheSemanticOne(String physical) {
        SemanticSqlGateway.Executable semantic = run("SELECT amount FROM Orders WHERE dept > 'A'", ALLOWED);
        SemanticSqlGateway.Executable written = run(physical, ALLOWED);

        assertThat(semantic.sql().sql()).isEqualTo(SHAPED.replace("SELECT amt FROM (", "SELECT amt AS amount FROM ("));
        // 인용·대소문자는 쓴 철자가 남는다 — 같은 테이블이고 같은 규칙이다.
        assertThat(written.sql().sql().replace("\"", "")).isEqualToIgnoringCase(SHAPED);
        assertThat(written.accessRules()).hasSameSizeAs(semantic.accessRules());
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"SELECT note FROM Orders", "SELECT memo FROM t_order", "SELECT o.memo FROM sales.t_order o"})
    @DisplayName("열 권한이 가린 열은 어느 철자로 써도 같은 열로 거부된다")
    void hiddenColumnIsDeniedAlike(String sql) {
        SemanticSqlGateway.Executable executable = run(sql, ALLOWED);

        assertThat(executable.accessRejected()).isTrue();
        assertThat(executable.deniedColumns()).containsExactly("Orders.note (t_order.memo)");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"SELECT amount FROM Orders", "SELECT amt FROM t_order", "SELECT amt FROM sales.t_order",
            "SELECT AMT FROM T_ORDER"})
    @DisplayName("deny 는 어느 철자로 써도 같은 테이블 거부다")
    void denyAppliesAlike(String sql) {
        SemanticSqlGateway.Executable executable = run(sql, DENIED);

        assertThat(executable.accessTableDenied()).isTrue();
        assertThat(executable.sql()).isNull();
    }

    @Test
    @DisplayName("다른 schema 의 같은 이름은 그 테이블이 아니다 — semantic schema 밖으로 거부된다")
    void wrongSchemaIsAnotherTable() {
        SemanticSqlGateway.Executable executable = run("SELECT amt FROM archive.t_order", ALLOWED);

        assertThat(executable.sql()).isNull();
        assertThat(executable.semanticSchemaRefusal().code()).isEqualTo(SemanticSchemaRefusal.UNKNOWN_TABLE);
        assertThat(executable.semanticSchemaRefusal().names()).containsExactly("archive.t_order");
    }

    @Test
    @DisplayName("분석기가 실패해 semantic 이름이 풀리지 않은 채 온 문장도 같은 deny·열 판정을 받는다")
    void rawFallbackKeepsDenyAndColumnVerdicts() {
        SemanticSqlGateway.Executable denied = run("SELECT amount FROM Orders", DENIED, true);
        SemanticSqlGateway.Executable hidden = run("SELECT note FROM Orders", ALLOWED, true);
        SemanticSqlGateway.Executable shaped = run("SELECT amount FROM Orders", ALLOWED, true);

        assertThat(denied.accessTableDenied()).isTrue();
        assertThat(hidden.accessRejected()).isTrue();
        assertThat(hidden.deniedColumns()).containsExactly("Orders.note (t_order.memo)");
        // 원문은 semantic 이름 그대로라 DB 에서는 돌지 않지만, 규칙은 model 이름으로 찾아 걸린다.
        assertThat(shaped.sql().sql()).isEqualTo(
                "SELECT amount FROM (SELECT amt, dept_cd FROM Orders WHERE (dept_cd = 'D1')) Orders");
    }
}
