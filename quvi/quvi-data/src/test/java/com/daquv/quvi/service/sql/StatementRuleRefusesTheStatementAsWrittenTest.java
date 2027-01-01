package com.daquv.quvi.service.sql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.dto.query.SqlExecutionOption;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.sql.analyze.AnalysisFixtures;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;

/**
 * Purpose: invariant — statement rule 은 이름 해소 <b>이전</b>의 쓴 그대로의 문장을 판정한다(펼쳐진 뒤에는 {@code *} 가 남지 않는다).
 * 사람에게 물을 쓰기도 묻기 전에 같은 판정을 받는다. 거절된 문장은 실행문이 되지 않고, 규칙이 꺼진 DB Source 는 같은 문장을 그대로 보낸다.
 *
 * Rule: SX-C7
 */
class StatementRuleRefusesTheStatementAsWrittenTest {

    private static DbSource source(String rules) {
        return DbSource.builder().id(7L).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .databaseName("db").statementRules(rules).build();
    }

    private static SemanticSqlRequest request(String sql, DbSource connection, SqlAnalysisService analysis) {
        return SemanticSqlRequest.builder().sql(sql).userId("u-1").connection(connection)
                .option(SqlExecutionOption.EXECUTE).analysis(analysis).build();
    }

    private static SqlAnalysisService analysis() {
        SqlAnalysisService analysis = mock(SqlAnalysisService.class);
        when(analysis.analyze(any(), anyBoolean())).thenReturn(
                AnalysisFixtures.analyzed().rewrittenSql("SELECT a, b FROM sales.t_order").comparisonSites().build());
        when(analysis.compile(any())).thenReturn(AnalysisFixtures.compiled(1, true, "SELECT"));
        return analysis;
    }

    @Test
    @DisplayName("규칙이 켜진 DB Source 에서 SELECT * 는 쓴 그대로의 문장에서 거절된다 — 펼쳐진 문장은 남지 않는다")
    void refusedBeforeNamesAreResolved() {
        SqlAnalysisService analysis = analysis();
        SemanticSqlGateway gateway = ExecutableSqlFixtures.gateway();
        SemanticSqlRequest req = request("SELECT * FROM Orders", source("select-star"), analysis);

        SemanticSqlGateway.Rewritten rewritten = gateway.rewrite(req);

        assertThat(rewritten.rejected()).isTrue();
        assertThat(rewritten.rejectReason()).contains("select-star").contains("Name the columns");
        // 분석기가 돌려준 컬럼 목록 문장이 아니라 거절만 남는다 — 이름이 풀린 뒤였다면 `*` 는 이미 컬럼으로 펴져 통과했을 문장이다.
        assertThat(rewritten.sql()).isNull();
    }

    @Test
    @DisplayName("규칙이 꺼진 DB Source 는 같은 문장을 거절하지 않는다 — 기존 배포는 그대로다")
    void offLetsTheSameStatementThrough() {
        SemanticSqlGateway gateway = ExecutableSqlFixtures.gateway();
        SemanticSqlRequest req = request("SELECT * FROM Orders", source(null), analysis());

        assertThat(gateway.rewrite(req).rejected()).isFalse();
    }

    @Test
    @DisplayName("쓰기 안의 SELECT * 는 사람에게 묻기 전에 거절된다")
    void aWriteIsRefusedBeforeAnyoneIsAsked() {
        SemanticSqlGateway gateway = ExecutableSqlFixtures.gateway();
        String write = "INSERT INTO t SELECT * FROM Orders";

        SemanticSqlGateway.Rewritten rewritten = gateway.rewriteWrite(request(write, source("select-star"), analysis()));

        assertThat(rewritten.rejected()).isTrue();
        assertThat(rewritten.rejectReason()).contains("select-star");
        assertThat(gateway.rewriteWrite(request(write, source(null), analysis())).rejected()).isFalse();
    }

    @Test
    @DisplayName("COUNT(*) 는 규칙이 켜져도 거절되지 않는다")
    void countStarPasses() {
        SemanticSqlGateway gateway = ExecutableSqlFixtures.gateway();
        SemanticSqlRequest req = request("SELECT COUNT(*) FROM Orders", source("select-star"), analysis());

        assertThat(gateway.rewrite(req).rejected()).isFalse();
    }
}
