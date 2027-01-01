package com.daquv.quvi.service.sql;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.dto.query.SqlExecutionOption;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.sl.VersionSettingService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.service.sql.access.AccessShapingFixtures;
import com.daquv.quvi.service.universe.UniverseService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — 관문이 내는 1차 분석은 이미 semantic 이름이다. agent 가 physical 이름으로 쓴 문장도 참조와 절별
 * 분해의 table·column 이 semantic 이름으로 쓴 같은 문장과 같아, 그 분석을 읽는 표면(대화·조회·Data Endpoint)이 따로 접지
 * 않아도 한 table 이 두 이름으로 갈리지 않는다.
 *
 * Rule: QB-I6
 */
@DisplayName("관문의 1차 분석은 semantic 이름으로 접혀 나온다")
class GatewayFirstPassNamesTest {

    private static final Long VERSION_ID = 9L;
    private static final String USER = "user1";
    private static final String MANIFEST = """
            {"semantic_tables": [{"name": "orders",
              "node_relation": {"alias": "t_ord", "schema_name": "sales"},
              "columns": [{"name": "amount", "column": "ord_amt"}, {"name": "ordered_at", "column": "ord_dt"},
                          {"name": "customer_id", "column": "cust_no"}]},
             {"name": "customers",
              "node_relation": {"alias": "t_cust", "schema_name": "crm"},
              "columns": [{"name": "customer_id", "column": "cust_no"}, {"name": "grade", "column": "grd_cd"}]}],
             "expressions": []}
            """;
    private static final String SEMANTIC =
            "SELECT SUM(amount) AS total FROM orders WHERE ordered_at >= '2026-01-01'";
    private static final String PHYSICAL =
            "SELECT SUM(ord_amt) AS total FROM sales.t_ord WHERE ord_dt >= '2026-01-01'";

    // 두 CTE 가 서로 다른 source 의 table 을 읽는다 — 조각 안의 조건은 조합 문장에 없다.
    private static final String SPLIT = """
            WITH o AS (SELECT cust_no, SUM(ord_amt) AS amt FROM sales.t_ord WHERE ord_dt >= '2026-01-01' GROUP BY cust_no),
                 c AS (SELECT cust_no, grd_cd FROM crm.t_cust WHERE grd_cd = 'G')
            SELECT c.grd_cd, SUM(o.amt) AS total FROM o JOIN c ON CAST(o.cust_no AS VARCHAR) = c.cust_no
            GROUP BY c.grd_cd
            """;

    private static final DbSource CONNECTION = DbSource.builder()
            .id(7L)
            .dbType(DbType.POSTGRESQL)
            .connectionType(ConnectionType.JDBC)
            .databaseName("db")
            .build();

    private SemanticSqlGateway gateway;

    @BeforeEach
    void setUp() {
        SemanticService semanticService = mock(SemanticService.class);
        lenient().when(semanticService.findSemanticLayerJsonByVersionId(VERSION_ID)).thenReturn(MANIFEST);
        SqlSourceRouter router = mock(SqlSourceRouter.class);
        lenient().when(router.route(any(), any(), any())).thenReturn(new SqlSourceRouter.Route(null, List.of(), null));
        gateway = new SemanticSqlGateway(new SqlServiceFactory(), mock(SlVersionService.class), semanticService,
                mock(ExecutionUniverseResolver.class), router,
                new StatementTargetResolver(mock(UniverseService.class), null, null),
                AccessShapingFixtures.sameSource(), mock(VersionSettingService.class));
    }

    @Test
    @DisplayName("physical 이름으로 쓴 문장의 참조·분해가 semantic 이름으로 쓴 것과 같다")
    void physicalNamesReadAsSemanticNames() {
        SemanticSqlGateway.Rewritten physical = rewrite(PHYSICAL);
        SemanticSqlGateway.Rewritten semantic = rewrite(SEMANTIC);

        assertThat(physical.firstPass().getReferences().tables()).containsExactly("orders");
        assertThat(physical.firstPass().getReferences().columnsByTable())
                .isEqualTo(semantic.firstPass().getReferences().columnsByTable());
        JsonNode filter = physical.firstPass().getClauseBreakdown().get("filters").get(0);
        assertThat(filter.get("source_table").asText()).isEqualTo("orders");
        assertThat(filter.get("column").asText()).isEqualTo("ordered_at");
        assertThat(filter).isEqualTo(semantic.firstPass().getClauseBreakdown().get("filters").get(0));
    }

    @Test
    @DisplayName("읽을 때마다 새 분해다 — 한 소비자가 덧붙인 것이 다른 소비자에게 새지 않는다")
    void eachReadIsItsOwnTree() {
        SemanticSqlGateway.Rewritten physical = rewrite(PHYSICAL);

        ((ObjectNode) physical.firstPass().getClauseBreakdown()).put("x", 1);

        assertThat(physical.firstPass().getClauseBreakdown().has("x")).isFalse();
    }

    @Test
    @DisplayName("source 마다 나눠 도는 문장은 쓴 그대로 분해된다 — 조각 안의 조건도 semantic 이름으로 남는다")
    void aStatementSplitAcrossSourcesBreaksDownAsWritten() {
        JsonNode breakdown = gateway.authoredFirstPass(SPLIT, List.of("postgres", "duckdb"), VERSION_ID, USER)
                .getClauseBreakdown();

        // 조각 안의 조건이 조합 문장의 적재표 이름이 아니라 semantic 이름으로, 분해 안에 자리를 얻는다.
        assertThat(breakdown.get("filters"))
                .extracting(f -> f.get("source_table").asText() + "." + f.get("column").asText())
                .containsExactly("orders.ordered_at", "customers.grade");
        // partial 은 CTE 를 품은 이 문장의 분해가 스스로 내는 것이다.
        assertThat(breakdown.get("partial").asBoolean()).isTrue();
    }

    @Test
    @DisplayName("붙여 쓴 schema 는 이름을 접는 데만 쓰이고 분해에 실려 나가지 않는다")
    void theWrittenSchemaDoesNotLeaveWithTheBreakdown() {
        for (String sql : List.of(PHYSICAL, "SELECT x.foo FROM etc.other_tbl x WHERE x.foo = 1")) {
            SemanticSqlGateway.Rewritten rewritten = rewrite(sql);

            assertThat(rewritten.firstPass().getClauseBreakdown().findValues("source_schema")).isEmpty();
        }
    }

    private SemanticSqlGateway.Rewritten rewrite(String sql) {
        SemanticSqlGateway.Rewritten rewritten = gateway.rewrite(SemanticSqlRequest.builder()
                .sql(sql).userId(USER).connection(CONNECTION).versionId(VERSION_ID)
                .option(SqlExecutionOption.EXECUTE).build());
        assertThat(rewritten.rejected()).as(rewritten.rejectReason()).isFalse();
        assertThat(rewritten.firstPass()).isNotNull();
        return rewritten;
    }
}
