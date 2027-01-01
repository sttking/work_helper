package com.daquv.quvi.service.sql;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.dto.query.SqlExecutionOption;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sl.SqlTableResolver;
import com.daquv.quvi.service.sl.manifest.ActiveMainManifestCache;
import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;
import com.daquv.quvi.service.sql.access.AccessDenialGrade;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessShapingFixtures;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.universe.UniverseService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — 소스 판정이 거부하는 문장에 이번 요청자에게 닫힌 semantic table 이 끼어 있으면, 그 table 이 호출자의
 * 연결이 아닌 다른 DB Source 의 것이어도 이름 없는 테이블 거부로 답한다. 닫힌 table 이 거부 문장에 이름이 실릴 것이 아니면
 * 소스 판정의 거부가 그대로 나간다.
 *
 * Rule: AS-I16
 */
class ClosedTableOnAnotherSourceIsNotNamedTest {

    private static final Long VERSION_ID = 9L;
    private static final Long SOURCE_A = 101L;
    private static final Long SOURCE_B = 102L;
    private static final RequestAttributes CLOSED = RequestAttributes.of(Map.of("deptCd", "9000"));
    private static final RequestAttributes OPEN = RequestAttributes.of(Map.of("deptCd", "1000"));

    private static final String MIXED_SQL = "SELECT c.id FROM cust c JOIN payroll p ON p.cust_id = c.id";

    // 호출자의 연결은 소스 A 다. deny 는 소스 B 의 semantic table 에만 있다.
    private static final DbSource CONNECTION_A = DbSource.builder()
            .id(1L).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.PROXY).databaseName("db").build();

    private static Map<String, Object> table(String name, String physical, Long source, boolean deny) {
        return Map.of("name", name,
                "universe_source_id", source,
                "node_relation", Map.of("alias", physical),
                "columns", List.of(Map.of("name", "id", "column", "id"),
                        Map.of("name", "cust_id", "column", "cust_id")),
                "access_rules", deny ? List.of(Map.of("type", "deny", "enforcement", "mandatory",
                        "expression", "{{deptCd}} IN ('1000')")) : List.of());
    }

    private static final Map<String, Object> MANIFEST = Map.of("semantic_tables", List.of(
            table("cust", "T_CUST", SOURCE_A, false),
            table("payroll", "T_PAYROLL", SOURCE_B, true),
            table("stock", "T_STOCK", SOURCE_B, false),
            table("branch_a", "T_BRANCH", SOURCE_A, false),
            table("branch_b", "T_BRANCH", SOURCE_B, true)), "expressions", List.of());

    private static SemanticTable entity(String name, String physical, Long source) {
        SemanticTable table = mock(SemanticTable.class);
        lenient().when(table.getName()).thenReturn(name);
        lenient().when(table.getTableName()).thenReturn(physical);
        lenient().when(table.getUniverseSourceId()).thenReturn(source);
        return table;
    }

    // 분석기·셰이퍼·소스 판정 모두 진짜다.
    private static SemanticSqlGateway.Executable run(String sql, RequestAttributes attributes) {
        List<SemanticTable> entities = List.of(entity("branch_a", "T_BRANCH", SOURCE_A),
                entity("branch_b", "T_BRANCH", SOURCE_B), entity("cust", "T_CUST", SOURCE_A),
                entity("payroll", "T_PAYROLL", SOURCE_B), entity("stock", "T_STOCK", SOURCE_B));
        SemanticTableRepository repository = mock(SemanticTableRepository.class);
        lenient().when(repository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(entities);
        SqlSourceRouter router = new SqlSourceRouter(new SqlTableResolver(repository,
                mock(LayerVersionRepository.class), new ActiveMainManifestCache()));
        ExecutionUniverseResolver resolver = mock(ExecutionUniverseResolver.class);
        lenient().when(resolver.bindingOf(any(), any())).thenReturn(SOURCE_A);
        lenient().when(resolver.bindingOf(any(), any(), any())).thenReturn(SOURCE_A);

        SemanticLayerLoader loader = new SemanticLayerLoader(null, null) {
            @Override
            public Map<String, Object> loadSemanticLayer() {
                return MANIFEST;
            }
        };
        SemanticSqlGateway gateway = new SemanticSqlGateway(mock(SqlServiceFactory.class),
                mock(SlVersionService.class), null, resolver, router,
                new StatementTargetResolver(mock(UniverseService.class), null, null),
                AccessShapingFixtures.sameSource(null, null, null, resolver), null);
        return gateway.prepare(SemanticSqlRequest.builder()
                .sql(sql).userId("u-1").connection(CONNECTION_A).versionId(VERSION_ID).followsSource(true)
                .option(SqlExecutionOption.EXECUTE).attributes(attributes)
                .analysis(new SqlAnalysisService(loader, "postgres"))
                .accessShaper(new AccessShaper(loader, "postgres")).build());
    }

    private static void assertNamelessTableDenial(SemanticSqlGateway.Executable executable) {
        assertThat(executable.sql()).isNull();
        assertThat(executable.compileError()).isNull();
        assertThat(executable.accessTableDenied()).isTrue();
        assertThat(AccessDenialGrade.of(executable)).isEqualTo(AccessDenialGrade.ACCESS_COLUMN_DENIED);
        assertThat(executable.rejectReason()).isEqualTo(AccessShaper.ShapeResult.TABLE_DENIED_REASON);
    }

    @Test
    @DisplayName("다른 DB Source 의 닫힌 semantic table 을 섞은 문장은 이름 없는 테이블 거부로 답한다")
    void closedTableOnAnotherSourceIsRefusedWithoutItsName() {
        assertNamelessTableDenial(run(MIXED_SQL, CLOSED));
    }

    @Test
    @DisplayName("열린 요청자에게는 소스가 섞였다는 거부가 그대로 나간다")
    void openRequesterKeepsTheMixedSourceRefusal() {
        SemanticSqlGateway.Executable executable = run(MIXED_SQL, OPEN);

        assertThat(executable.accessRejected()).isFalse();
        assertThat(executable.compileError()).contains("[cust]", "[payroll]");
    }

    @Test
    @DisplayName("문장이 짚지 않은 semantic table 이 닫혀 있는 것은 소스가 섞였다는 거부를 바꾸지 않는다")
    void closedTableTheStatementDoesNotNameChangesNothing() {
        SemanticSqlGateway.Executable executable =
                run("SELECT c.id FROM cust c JOIN stock s ON s.cust_id = c.id", CLOSED);

        assertThat(executable.accessRejected()).isFalse();
        assertThat(executable.compileError()).contains("[cust]", "[stock]");
    }

    @Test
    @DisplayName("여러 DB Source 에 있는 물리 이름의 후보 하나가 닫혀 있으면 후보 이름을 늘어놓는 거부 대신 테이블 거부로 답한다")
    void closedCandidateOfASharedPhysicalNameIsNotNamed() {
        assertThat(run("SELECT id FROM T_BRANCH", OPEN).compileError()).contains("branch_a", "branch_b");
        assertNamelessTableDenial(run("SELECT id FROM T_BRANCH", CLOSED));
    }
}
