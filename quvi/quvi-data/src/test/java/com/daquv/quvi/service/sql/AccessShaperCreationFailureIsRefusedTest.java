package com.daquv.quvi.service.sql;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.dto.query.SqlExecutionOption;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.analyze.AnalysisFixtures;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Semantic Layer Version 이 있는데 Access Rule 셰이퍼를 만들지 못하면 규칙이 있는지 알 수 없으니
 * 있는 쪽으로 보고 거부한다. 규칙이 걸리지 않은 SQL 이 그대로 실행되지 않는다.
 */
class AccessShaperCreationFailureIsRefusedTest {

    private static final String SQL = "SELECT amt FROM sales.t_order";

    private static final DbSource CONNECTION = DbSource.builder()
            .id(7L)
            .dbType(DbType.POSTGRESQL)
            .connectionType(ConnectionType.JDBC)
            .databaseName("db")
            .build();

    @Test
    @DisplayName("셰이퍼를 만들지 못하면 원본 SQL 로 내려가지 않고 거부한다")
    void unbuildableShaperRefusesInsteadOfRunningUnshaped() {
        SqlServiceFactory factory = mock(SqlServiceFactory.class);
        when(factory.createAccessShaper(any(String.class), any(SemanticLayerLoader.class)))
                .thenThrow(new IllegalStateException("manifest 를 읽지 못함"));

        SqlAnalysisService analysis = mock(SqlAnalysisService.class);
        when(analysis.analyze(any(), anyBoolean()))
                .thenReturn(AnalysisFixtures.analyzed().rewrittenSql(SQL).comparisonSites().build());
        when(analysis.compile(any())).thenReturn(AnalysisFixtures.compiled(1, true, "SELECT"));

        SemanticSqlGateway gateway = ExecutableSqlFixtures.gatewayWith(factory);
        SemanticSqlRequest request = SemanticSqlRequest.builder()
                .sql(SQL).userId("u-1").connection(CONNECTION)
                .option(SqlExecutionOption.EXECUTE).analysis(analysis).build();

        SemanticSqlGateway.Executable executable = gateway.toExecutable(gateway.rewrite(request), request);

        assertThat(executable.rejected()).isTrue();
        assertThat(executable.sql()).isNull();
        assertThat(executable.accessRejected()).isTrue();
        assertThat(executable.rejectReason()).isEqualTo(AccessShapingService.SHAPING_FAILED_REASON);
        assertThat(executable.accessRules()).isEqualTo(List.of());
    }
}
