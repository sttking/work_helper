package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.AccessRefusalException;
import com.daquv.quvi.service.workspace.TokenEstimator;
import com.daquv.quvi.service.dbbrowse.AgentSqlServiceFixtures;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.dbbrowse.DbBrowseService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.dbbrowse.TableRemarkService;
import com.daquv.quvi.service.workspace.ReadBudget;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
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
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 질의 agent 밖의 실행 표면(agent·MCP 의 ExecuteSql, SQL 편집기의 관문)도 열람 컬럼 제한 위반과 table
 * 거부를 규칙 적용 불가와 다른 등급({@code access_column_denied} / {@code access_rejected})으로 돌려주고, 열 권한이 걸린 실행이
 * "그런 컬럼 없음" 으로 죽으면 같은 정책 등급으로 번역하고 DB 원문을 함께 싣는다. 셋이 같은 권한 오류로 접히면 읽는 쪽이 원인 layer 를
 * 짚지 못하고 같은 SQL 을 고쳐 쓴다.
 *
 * Rule: AS-I14, AS-I16
 */
class ExecuteSqlAccessGradeTest {

    private static final String USER = "u-operator";
    private static final String SQL = "SELECT purchase_amount FROM assets";
    private static final String RAW_DB_ERROR = "ERROR: column \"PURCHASE_AMT_X\" does not exist";
    private static final DbSource CONNECTION = DbSource.builder()
            .id(7L).dbType(DbType.POSTGRESQL).databaseName("db").build();

    @Test
    void deniedColumnAnswersAtTheColumnDeniedGrade() throws Exception {
        JsonNode error = call(rejected("열람 권한이 없는 컬럼 'salary' 를 참조했습니다.", List.of("salary"), false));

        assertThat(error.path("code").asText()).isEqualTo("access_column_denied");
    }

    @Test
    void tableDenialAnswersAtTheColumnDeniedGrade() throws Exception {
        JsonNode error = call(rejected("이 요청자에게 닫힌 데이터를 참조해 쿼리를 실행하지 않았습니다.", List.of(), true));

        assertThat(error.path("code").asText()).isEqualTo("access_column_denied");
    }

    @Test
    void ruleThatCouldNotBeAppliedStaysAccessRejected() throws Exception {
        JsonNode error = call(rejected("필수 규칙을 적용할 수 없습니다.", List.of(), false));

        assertThat(error.path("code").asText()).isEqualTo("access_rejected");
    }

    @Test
    void unknownColumnUnderAColumnRuleIsTranslatedWithTheDbText() throws Exception {
        SemanticSqlGateway.Executable shaped = ExecutableSqlFixtures.executable(SQL, true,
                List.of(new AccessShaper.AppliedRule("ASSETS", "column", "{{cols}}", "assets", null)));

        JsonNode error = call(shaped, new IllegalStateException("query failed", new SQLException(RAW_DB_ERROR)));

        assertThat(error.path("code").asText()).isEqualTo("access_column_denied");
        assertThat(error.path("message").asText()).contains("assets").contains("PURCHASE_AMT_X")
                .contains(RAW_DB_ERROR);
    }

    @Test
    void unknownColumnWithoutAColumnRuleStaysAnExecutionError() throws Exception {
        JsonNode error = call(ExecutableSqlFixtures.executable(SQL),
                new IllegalStateException("query failed", new SQLException(RAW_DB_ERROR)));

        assertThat(error.path("code").asText()).isEqualTo("SQL_EXECUTION_ERROR");
    }

    @Test
    void sqlEditorGateCarriesTheSameGrade() {
        DbBrowseService browse = browse(rejected("필수 규칙을 적용할 수 없습니다.", List.of(), true), null);

        AccessRefusalException refusal = catchThrowableOfType(
                () -> browse.prepareStoredStatement(CONNECTION, USER, SQL, null, true), AccessRefusalException.class);

        assertThat(refusal.getCode()).isEqualTo("access_column_denied");
    }

    private static SemanticSqlGateway.Executable rejected(String reason, List<String> deniedColumns,
                                                          boolean tableDenied) {
        return new SemanticSqlGateway.Executable(ExecutableSqlFixtures.of(SQL), null, true, reason, deniedColumns,
                tableDenied, false, List.of(), List.of(), List.of(), Set.of(), SQL, List.of());
    }

    private static JsonNode call(SemanticSqlGateway.Executable executable) throws Exception {
        return call(executable, null);
    }

    private static JsonNode call(SemanticSqlGateway.Executable executable, RuntimeException executionFailure)
            throws Exception {
        ExecuteSqlHandler handler = new ExecuteSqlHandler(
                AgentSqlServiceFixtures.over(browse(executable, executionFailure)), userId -> CONNECTION,
                new ReadBudget(1024, TokenEstimator.fixed(1)));
        AgentState state = new AgentState();
        state.setUserId(USER);
        JsonNode response = JsonMappers.DEFAULT.readTree(whenSuccess("ExecuteSql", handler.execute(state, "ExecuteSql", Map.of("sql", SQL))));
        assertThat(response.path("success").asBoolean()).isFalse();
        return response.path("error");
    }

    private static DbBrowseService browse(SemanticSqlGateway.Executable executable,
                                          RuntimeException executionFailure) {
        SemanticSqlGateway semantic = mock(SemanticSqlGateway.class);
        when(semantic.rewrite(any())).thenReturn(ExecutableSqlFixtures.rewritten(SQL));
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
