package com.daquv.quvi.service.sql;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import com.daquv.quvi.dto.query.SqlExecutionOption;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;
import com.daquv.quvi.service.sql.access.AccessDenialGrade;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessShapingFixtures;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.service.sql.analyze.AnalysisFixtures;
import com.daquv.quvi.service.sql.analyze.ExpressionRejection;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 이번 요청자에게 닫힌 semantic table 을 읽는 문장은, 셰이핑 앞의 암호화 표시가 그 문장을 거부하더라도
 * 테이블 거부로 답한다: 고치면 풀리는 문장 오류가 아니라 정책 응답의 등급이고, 사유에 막힌 테이블의 이름(semantic·물리)이 없다.
 * 닫히지 않은 요청자에게는 암호화 표시의 거부가 그대로 나간다. 소스 판정의 거부(semantic table 이름을 싣는다)와, schema 없이
 * 쓴 같은 이름이 한 소스의 두 schema 에 맞는 이름 해소의 거부(후보마다 schema 까지 붙은 물리 이름을 싣는다)도 마찬가지다.
 *
 * Rule: AS-I16
 */
class TableDenialPrecedesEncryptionRefusalTest {

    // 암호화 컬럼의 부분 일치 — 암호화 표시가 물리 이름을 실은 문구로 거부하는 문장이다.
    private static final String LIKE_SQL = "SELECT acct FROM bank_account WHERE acct LIKE '110%'";

    private static final DbSource PROXY = DbSource.builder()
            .id(8L).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.PROXY).databaseName("db").build();

    private static Map<String, Object> manifest() {
        Map<String, Object> column = new LinkedHashMap<>();
        column.put("name", "acct");
        column.put("column", "acct");
        column.put("enc_key", "PA");
        column.put("dec_key", "PD");
        return Map.of("semantic_tables", List.of(Map.of(
                        "name", "account",
                        "node_relation", Map.of("alias", "bank_account"),
                        "columns", List.of(column),
                        "access_rules", List.of(Map.of(
                                "type", "deny",
                                "enforcement", "mandatory",
                                "expression", "{{deptCd}} IN ('1000')")))),
                "expressions", List.of());
    }

    private static AccessShaper shaper() {
        Map<String, Object> manifest = manifest();
        return new AccessShaper(new SemanticLayerLoader(null, null) {
            @Override
            public Map<String, Object> loadSemanticLayer() {
                return manifest;
            }
        }, "postgres");
    }

    private static final String ROUTE_REJECTION = "한 번의 조회로 함께 읽을 수 없는 테이블이 섞였습니다. [account] · [ledger]";

    private static SemanticSqlGateway.Executable runSemantic(RequestAttributes attributes) {
        return runSemantic(attributes, ExecutableSqlFixtures.gatewayAllowingOutsideSemanticSchema());
    }

    private static SemanticSqlGateway.Executable runSemantic(RequestAttributes attributes,
            SemanticSqlGateway gateway) {
        SqlAnalysisService analysis = mock(SqlAnalysisService.class);
        when(analysis.analyze(any(), anyBoolean()))
                .thenReturn(AnalysisFixtures.analyzed().tables("bank_account").rewrittenSql(LIKE_SQL).comparisonSites().build());
        when(analysis.compile(any())).thenReturn(AnalysisFixtures.compiled(1, true, "SELECT"));

        SemanticSqlRequest request = SemanticSqlRequest.builder()
                .sql(LIKE_SQL).userId("u-1").connection(PROXY)
                .option(SqlExecutionOption.EXECUTE).analysis(analysis).accessShaper(shaper())
                .attributes(attributes).build();
        SemanticSqlGateway.Rewritten rewritten = gateway.rewrite(request);
        return rewritten.rejected()
                ? SemanticSqlGateway.Executable.compileRejected(rewritten.rejectReason(), List.of(), null, List.of())
                : gateway.toExecutable(rewritten, request);
    }

    // 한 소스의 두 schema 에 물리 이름이 같은 테이블 — s2 쪽에만 deny 가 있다.
    private static final String SAME_NAME_SQL = "SELECT id FROM orders";

    private static SemanticLayerLoader sameNameAcrossSchemas() {
        Map<String, Object> s1 = Map.of("name", "orders",
                "node_relation", Map.of("alias", "orders", "schema_name", "s1"),
                "columns", List.of(Map.of("name", "id", "column", "id")),
                "access_rules", List.of());
        Map<String, Object> s2 = Map.of("name", "payroll_orders",
                "node_relation", Map.of("alias", "orders", "schema_name", "s2"),
                "columns", List.of(Map.of("name", "id", "column", "id")),
                "access_rules", List.of(Map.of(
                        "type", "deny",
                        "enforcement", "mandatory",
                        "expression", "{{deptCd}} IN ('1000')")));
        Map<String, Object> manifest = Map.of("semantic_tables", List.of(s1, s2), "expressions", List.of());
        return new SemanticLayerLoader(null, null) {
            @Override
            public Map<String, Object> loadSemanticLayer() {
                return manifest;
            }
        };
    }

    private record Gated(SemanticSqlGateway.Rewritten rewritten, SemanticSqlGateway.Executable executable) {
    }

    // 분석기도 셰이퍼도 진짜다 — 이름 해소가 실제로 거부하는 문장을 관문 앞뒤 그대로 지나게 한다. 표면들처럼
    // 이름 해소·소스 판정의 거부를 먼저 읽고, 그것이 없을 때만 뒤쪽으로 넘긴다.
    private static Gated gateSameName(RequestAttributes attributes) {
        SemanticLayerLoader loader = sameNameAcrossSchemas();
        SemanticSqlRequest request = SemanticSqlRequest.builder()
                .sql(SAME_NAME_SQL).userId("u-1").connection(PROXY)
                .option(SqlExecutionOption.EXECUTE)
                .analysis(new SqlAnalysisService(loader, "postgres"))
                .accessShaper(new AccessShaper(loader, "postgres"))
                .attributes(attributes).build();
        SemanticSqlGateway gateway = ExecutableSqlFixtures.gatewayAllowingOutsideSemanticSchema();
        SemanticSqlGateway.Rewritten rewritten = gateway.rewrite(request);
        if (rewritten.rejected() || rewritten.expressionRejection() != null) {
            return new Gated(rewritten, null);
        }
        return new Gated(rewritten, gateway.toExecutable(rewritten, request));
    }

    @SuppressWarnings("unchecked")
    private static PhysicalSqlGateway physicalGateway() {
        SqlAnalysisService analysis = mock(SqlAnalysisService.class);
        when(analysis.compile(any())).thenReturn(AnalysisFixtures.compiled(1, true, "SELECT"));
        SqlServiceFactory factory = mock(SqlServiceFactory.class);
        when(factory.createCompileOnly(anyString())).thenReturn(analysis);
        AccessShapingService shaping = AccessShapingFixtures.sameSource();
        ObjectProvider<AccessShapingService> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(shaping);
        return new PhysicalSqlGateway(factory, provider);
    }

    @Test
    @DisplayName("닫힌 semantic table 을 읽으면 암호화 표시가 거부할 문장이라도 테이블 거부로 답하고, 이름을 싣지 않는다")
    void semanticStatementOnAClosedTableIsRefusedAsTableDenial() {
        SemanticSqlGateway.Executable executable = runSemantic(RequestAttributes.of(Map.of("deptCd", "9000")));

        assertThat(executable.sql()).isNull();
        assertThat(executable.compileError()).isNull();
        assertThat(executable.accessRejected()).isTrue();
        assertThat(executable.accessTableDenied()).isTrue();
        assertThat(AccessDenialGrade.of(executable)).isEqualTo(AccessDenialGrade.ACCESS_COLUMN_DENIED);
        assertThat(executable.deniedColumns()).isEmpty();
        assertThat(executable.accessRejectReason())
                .isEqualTo(AccessShaper.ShapeResult.TABLE_DENIED_REASON)
                .doesNotContain("account");
    }

    @Test
    @DisplayName("열린 요청자에게는 암호화 표시의 거부가 그대로 나간다 — 고치면 풀리는 문장 오류다")
    void semanticStatementOnAnOpenTableKeepsTheEncryptionRefusal() {
        SemanticSqlGateway.Executable executable = runSemantic(RequestAttributes.of(Map.of("deptCd", "1000")));

        assertThat(executable.sql()).isNull();
        assertThat(executable.accessRejected()).isFalse();
        assertThat(executable.compileError()).contains("LIKE");
    }

    @Test
    @DisplayName("닫힌 semantic table 을 읽는 문장은 소스 판정의 거부보다 테이블 거부가 앞서고, 이름을 싣지 않는다")
    void semanticStatementOnAClosedTableIsRefusedAsTableDenialBeforeSourceRouting() {
        SemanticSqlGateway.Executable executable = runSemantic(RequestAttributes.of(Map.of("deptCd", "9000")),
                ExecutableSqlFixtures.gatewayRejectingSourceRoute(ROUTE_REJECTION, "account", "ledger"));

        assertThat(executable.compileError()).isNull();
        assertThat(executable.accessRejected()).isTrue();
        assertThat(executable.accessTableDenied()).isTrue();
        assertThat(AccessDenialGrade.of(executable)).isEqualTo(AccessDenialGrade.ACCESS_COLUMN_DENIED);
        assertThat(executable.accessRejectReason())
                .isEqualTo(AccessShaper.ShapeResult.TABLE_DENIED_REASON)
                .doesNotContain("account", "ledger");
    }

    @Test
    @DisplayName("열린 요청자에게는 소스 판정의 거부가 그대로 나간다")
    void semanticStatementOnAnOpenTableKeepsTheSourceRoutingRefusal() {
        SemanticSqlGateway.Executable executable = runSemantic(RequestAttributes.of(Map.of("deptCd", "1000")),
                ExecutableSqlFixtures.gatewayRejectingSourceRoute(ROUTE_REJECTION, "account", "ledger"));

        assertThat(executable.accessRejected()).isFalse();
        assertThat(executable.compileError()).isEqualTo(ROUTE_REJECTION);
    }

    @Test
    @DisplayName("schema 없이 쓴 같은 이름의 후보 하나가 닫혀 있으면 이름 해소의 거부보다 테이블 거부가 앞서고, 후보 이름을 싣지 않는다")
    void schemaLessSameNameWithAClosedCandidateIsRefusedAsTableDenialBeforeNameResolution() {
        Gated gated = gateSameName(RequestAttributes.of(Map.of("deptCd", "9000")));

        assertThat(gated.rewritten().expressionRejection()).isNull();
        assertThat(gated.rewritten().rejected()).isFalse();
        SemanticSqlGateway.Executable executable = gated.executable();
        assertThat(executable.sql()).isNull();
        assertThat(executable.compileError()).isNull();
        assertThat(executable.accessRejected()).isTrue();
        assertThat(executable.accessTableDenied()).isTrue();
        assertThat(AccessDenialGrade.of(executable)).isEqualTo(AccessDenialGrade.ACCESS_COLUMN_DENIED);
        assertThat(executable.accessRejectReason())
                .isEqualTo(AccessShaper.ShapeResult.TABLE_DENIED_REASON)
                .doesNotContain("s1.orders", "s2.orders", "payroll_orders");
    }

    @Test
    @DisplayName("열린 요청자에게는 이름 해소의 거부가 그대로 나간다 — schema 를 붙이면 풀리는 문장 오류다")
    void schemaLessSameNameForAnOpenRequesterKeepsTheNameResolutionRefusal() {
        Gated gated = gateSameName(RequestAttributes.of(Map.of("deptCd", "1000")));

        assertThat(gated.executable()).isNull();
        assertThat(gated.rewritten().expressionRejection()).isNotNull();
        assertThat(gated.rewritten().expressionRejection().code()).isEqualTo(ExpressionRejection.AMBIGUOUS_TABLE);
    }

    @Test
    @DisplayName("Physical SQL 도 닫힌 semantic table 을 읽으면 암호화 표시의 거부보다 테이블 거부가 앞선다")
    void physicalStatementOnAClosedTableIsRefusedAsTableDenial() {
        // 속성이 안 왔다 — 조건을 채울 값이 없어 닫힌다.
        PhysicalSqlGateway.Shaped shaped = physicalGateway().shaped(LIKE_SQL, PROXY, "u-1",
                SqlExecutionOption.EXECUTE, "test", shaper());

        assertThat(shaped.rejected()).isTrue();
        assertThat(shaped.accessRefusal()).isEqualTo(AccessDenialGrade.ACCESS_COLUMN_DENIED);
        assertThat(shaped.rejectReason())
                .isEqualTo(AccessShaper.ShapeResult.TABLE_DENIED_REASON)
                .doesNotContain("account");
    }
}
