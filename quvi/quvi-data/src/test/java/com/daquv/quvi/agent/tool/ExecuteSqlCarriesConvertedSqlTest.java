package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.service.workspace.TokenEstimator;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.dbbrowse.AgentSqlServiceFixtures;
import com.daquv.quvi.service.dbbrowse.DbBrowseService;
import com.daquv.quvi.service.dbbrowse.TableRemarkService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.workspace.ReadBudget;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — agent·MCP 의 ExecuteSql 이 DB 거절이나 읽기 전용 판정으로 실패하면, 오류 문구에 이름 해소·Code Mapping
 * 으로 바뀐 셰이핑 전 본문이 실린다. 셰이핑된 본문(Access Rule 의 조건)은 싣지 않고, 대신 Access Rule 이 들어갔다는 사실과 그
 * 이름표를 알리며 그 본문을 실제로 돈 문장이라 하지 않는다. DB 에 닿지 못한 실패에는 본문을 붙이지 않는다.
 *
 * Rule: AS-I9, CM-C13
 */
class ExecuteSqlCarriesConvertedSqlTest {

    private static final String USER = "u-operator";
    private static final String AUTHORED = "SELECT amount FROM 주문 WHERE 상태 = '정상'";
    private static final String CONVERTED = "SELECT amount FROM orders WHERE status = '01'";
    private static final String SHAPED = "SELECT amount FROM (SELECT * FROM orders WHERE dept = 'D-1') orders "
            + "WHERE status = '01'";
    private static final String RAW_DB_ERROR = "ERROR: column \"amount\" does not exist";
    private static final DbSource CONNECTION = DbSource.builder()
            .id(7L).dbType(DbType.POSTGRESQL).databaseName("db").build();

    @Test
    void dbRejectionCarriesTheConvertedSqlButNotTheShapedOne() throws Exception {
        JsonNode error = call(shaped(), new StatementRefusedException(RAW_DB_ERROR, new SQLException(RAW_DB_ERROR, "42703")));

        assertThat(error.path("code").asText()).isEqualTo("SQL_EXECUTION_ERROR");
        assertThat(error.path("message").asText()).contains(RAW_DB_ERROR).contains(CONVERTED)
                .doesNotContain("dept = ");
    }

    @Test
    void dbRejectionOfAShapedStatementSaysAnAccessRuleWasAdded() throws Exception {
        String permissionTableError = "ERROR: relation \"dept_grants\" does not exist";

        JsonNode error = call(shaped(), new StatementRefusedException(permissionTableError,
                new SQLException(permissionTableError, "42P01")));

        assertThat(error.path("message").asText()).contains(permissionTableError).contains(CONVERTED)
                .contains("An Access Rule was added")
                .contains("[{\"table\":\"orders\",\"type\":\"where\",\"description\":\"소속 부서만\"}]")
                .doesNotContain("SQL as it ran").doesNotContain("dept = ");
    }

    @Test
    void dbRejectionOfAnUnshapedStatementMentionsNoAccessRule() throws Exception {
        SemanticSqlGateway.Executable unshaped = new SemanticSqlGateway.Executable(ExecutableSqlFixtures.of(CONVERTED),
                null, false, null, List.of(), false, false, List.of(), List.of(), List.of(), Set.of(), CONVERTED,
                List.of());

        JsonNode error = call(unshaped, new StatementRefusedException(RAW_DB_ERROR, new SQLException(RAW_DB_ERROR, "42703")));

        assertThat(error.path("message").asText()).contains("SQL as it ran").contains(CONVERTED)
                .doesNotContain("Access Rule");
    }

    @Test
    void compileFailureCarriesTheConvertedSql() throws Exception {
        SemanticSqlGateway.Executable compileRejected = new SemanticSqlGateway.Executable(null,
                "SELECT 문 하나만 실행할 수 있습니다.", false, null, List.of(), false, false, List.of(), List.of(),
                List.of(), Set.of(), CONVERTED, List.of());

        JsonNode error = call(compileRejected, null);

        assertThat(error.path("message").asText()).contains("SELECT 문 하나만").contains(CONVERTED);
    }

    @Test
    void connectionFailureCarriesNoSql() throws Exception {
        JsonNode error = call(shaped(), new BusinessException(ExceptionMessage.DB_CONNECTION_FAILED, "connect refused"));

        assertThat(error.path("message").asText()).doesNotContain(CONVERTED);
    }

    private static SemanticSqlGateway.Executable shaped() {
        return new SemanticSqlGateway.Executable(ExecutableSqlFixtures.of(SHAPED), null, false, null, List.of(), false,
                true, List.of(),
                List.of(new AccessShaper.AppliedRule("orders", "where", "dept = {{dept}}", "orders", "소속 부서만")),
                List.of(), Set.of(), CONVERTED, List.of());
    }

    private static JsonNode call(SemanticSqlGateway.Executable executable, RuntimeException executionFailure)
            throws Exception {
        ExecuteSqlHandler handler = new ExecuteSqlHandler(
                AgentSqlServiceFixtures.over(browse(executable, executionFailure)), userId -> CONNECTION,
                new ReadBudget(1024, TokenEstimator.fixed(1)));
        AgentState state = new AgentState();
        state.setUserId(USER);
        JsonNode response = JsonMappers.DEFAULT.readTree(whenSuccess("ExecuteSql", handler.execute(state, "ExecuteSql", Map.of("sql", AUTHORED))));
        assertThat(response.path("success").asBoolean()).isFalse();
        return response.path("error");
    }

    private static DbBrowseService browse(SemanticSqlGateway.Executable executable,
                                          RuntimeException executionFailure) {
        SemanticSqlGateway semantic = mock(SemanticSqlGateway.class);
        when(semantic.rewrite(any())).thenReturn(ExecutableSqlFixtures.rewritten(CONVERTED, "orders"));
        when(semantic.toExecutable(any(), any())).thenReturn(executable);

        SqlExecutor executor = mock(SqlExecutor.class);
        if (executionFailure != null) {
            when(executor.streamBounded(any(), any(), any(), anyString(), anyString(), any(), any()))
                    .thenThrow(executionFailure);
        }

        AccessShapingService shaping = mock(AccessShapingService.class);
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.empty());

        return new DbBrowseService(mock(DbSourceService.class), mock(UniverseSourceViewService.class),
                mock(SettingService.class), mock(InformationSchemaService.class), executor,
                semantic, mock(PhysicalSqlGateway.class), mock(TableRemarkService.class), shaping,
                mock(ReverseCodeMappingApplier.class));
    }
}
