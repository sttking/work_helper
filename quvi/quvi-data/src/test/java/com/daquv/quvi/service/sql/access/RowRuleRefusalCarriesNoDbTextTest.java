package com.daquv.quvi.service.sql.access;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.fixture.BeanProviders;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.dbbrowse.AgentSqlService;
import com.daquv.quvi.service.dbbrowse.DbBrowseService;
import com.daquv.quvi.service.dbbrowse.TableRemarkService;
import com.daquv.quvi.service.document.DocumentFunctionRunner;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.federation.FederationQueryExecutor.FederationException;
import com.daquv.quvi.service.federation.FederationSubstrate;
import com.daquv.quvi.service.federation.LoadLineageRegistry;
import com.daquv.quvi.service.federation.federationsql.FederationSqlRunner;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-12: under a row Access Rule read through a permission table, the DB evaluated the person's
 * CAST before the rule's condition and its conversion error quoted a value from a row outside the person's permission;
 * the SQL editor showed that text as is (#9026). A refusal of a statement carrying a row-narrowing rule reaches the
 * person with SQLState and error code only, a piece of a statement split across DB Sources included, unless it is a syntax or name error (SQLState class 42).
 */
class RowRuleRefusalCarriesNoDbTextTest {

    private static final String SQL = "SELECT * FROM sales WHERE CAST(code AS int) = 1";
    private static final String HIDDEN_VALUE = "VALUE-OUTSIDE-PERMISSION";
    private static final SQLException CONVERSION =
            new SQLException("ERROR: invalid input syntax for type integer: \"" + HIDDEN_VALUE + "\"", "22P02");
    private static final SQLException SYNTAX = new SQLException("ERROR: syntax error at or near \"FORM\"", "42601");
    private static final AccessShaper.AppliedRule ROW_RULE = new AccessShaper.AppliedRule("SALES", "where",
            "region IN (SELECT region FROM perm WHERE user_id = 'user1')", "sales", null);
    private static final AccessShaper.AppliedRule COLUMN_RULE =
            new AccessShaper.AppliedRule("SALES", "column", "region, code", "sales", null);
    private static final DbSource CONNECTION = ConnectionFixtures.createPostgresConnection();

    @Test
    void editorRunUnderARowRuleCarriesNoDbText() {
        Throwable thrown = catchThrowable(() -> browse(List.of(ROW_RULE), CONVERSION).query("user1", null, SQL, 100));

        assertWithoutDbText(thrown);
    }

    @Test
    void storedStatementReReadUnderARowRuleCarriesNoDbText() {
        Throwable thrown = catchThrowable(() -> browse(List.of(ROW_RULE), CONVERSION)
                .prepareStoredStatement(CONNECTION, "user1", SQL, null, true).read(0, 100, NO_ROWS));

        assertWithoutDbText(thrown);
    }

    @Test
    void dataEndpointRunUnderARowRuleCarriesNoDbText() {
        Throwable thrown = catchThrowable(() -> federation(List.of(ROW_RULE), CONVERSION).executeShapedStreaming(SQL,
                CONNECTION, "wf", "user1", FederationQueryExecutor.REPORT_STREAM_BATCH, NO_ROWS));

        assertWithoutDbText(thrown);
    }

    @Test
    void anExecuteSqlPieceUnderARowRuleCarriesNoDbText() {
        assertThat(executeSqlPieceRefused(List.of(ROW_RULE)).getMessage())
                .doesNotContain(HIDDEN_VALUE).contains("22P02");
        assertThat(executeSqlPieceRefused(List.of(COLUMN_RULE)).getMessage()).contains(HIDDEN_VALUE);
    }

    @Test
    void aDbProxyRefusalUnderARowRuleCarriesNoDbTextAndKeepsItsKind() {
        BusinessException proxy = new BusinessException(ExceptionMessage.PROXY_QUERY_FAILED,
                "invalid input syntax for type integer: \"" + HIDDEN_VALUE + "\"");

        BusinessException shown = AccessDenialGrade.withoutRowValues(executable(List.of(ROW_RULE)), proxy);

        assertThat(shown.getExceptionMessage()).isEqualTo(ExceptionMessage.PROXY_QUERY_FAILED);
        assertThat(shown.getMessage()).doesNotContain(HIDDEN_VALUE);
    }

    @Test
    void aSyntaxErrorUnderARowRuleKeepsTheDbText() {
        Throwable thrown = catchThrowable(() -> browse(List.of(ROW_RULE), SYNTAX).query("user1", null, SQL, 100));

        assertThat(thrown).isInstanceOf(StatementRefusedException.class);
        assertThat(thrown.getMessage()).contains("syntax error at or near \"FORM\"");
    }

    @Test
    void withoutARowRuleTheDbTextStays() {
        for (List<AccessShaper.AppliedRule> rules : List.of(List.<AccessShaper.AppliedRule>of(), List.of(COLUMN_RULE))) {
            Throwable thrown = catchThrowable(() -> browse(rules, CONVERSION).query("user1", null, SQL, 100));

            assertThat(thrown).isInstanceOf(StatementRefusedException.class);
            assertThat(thrown.getMessage()).contains(HIDDEN_VALUE);
        }
    }

    private static void assertWithoutDbText(Throwable thrown) {
        assertThat(thrown).isInstanceOf(StatementRefusedException.class);
        assertThat(((StatementRefusedException) thrown).getHttpStatus().is4xxClientError()).isTrue();
        assertThat(thrown.getMessage()).doesNotContain(HIDDEN_VALUE).contains("22P02");
    }

    private static SemanticSqlGateway.Executable executable(List<AccessShaper.AppliedRule> rules) {
        return ExecutableSqlFixtures.executable(SQL, !rules.isEmpty(), rules);
    }

    private static StatementRefusedException dbRefusal(SQLException error) {
        return new StatementRefusedException("Query Execution Failed: " + error.getMessage(), error);
    }

    private static SemanticSqlGateway gateway(List<AccessShaper.AppliedRule> rules) {
        SemanticSqlGateway gateway = mock(SemanticSqlGateway.class);
        when(gateway.rewrite(any())).thenReturn(ExecutableSqlFixtures.rewritten(SQL));
        SemanticSqlGateway.Executable executable = executable(rules);
        when(gateway.toExecutable(any(), any())).thenReturn(executable);
        return gateway;
    }

    private static DbBrowseService browse(List<AccessShaper.AppliedRule> rules, SQLException error) {
        DbSourceService connections = mock(DbSourceService.class);
        when(connections.dbSourceForTurn(anyString(), any())).thenReturn(Optional.of(CONNECTION));
        SqlExecutor executor = mock(SqlExecutor.class);
        when(executor.streamBounded(any(), any(), any(), anyString(), anyString(), any(), any()))
                .thenThrow(dbRefusal(error));
        return new DbBrowseService(connections, mock(UniverseSourceViewService.class), mock(SettingService.class),
                mock(InformationSchemaService.class), executor, gateway(rules), mock(PhysicalSqlGateway.class),
                mock(TableRemarkService.class), mock(AccessShapingService.class),
                mock(ReverseCodeMappingApplier.class));
    }

    /** DB Source 를 걸친 문장의 조각 하나가 관문을 지난 뒤 DB 에 거부됐을 때 ExecuteSql 이 던지는 것. */
    private static Throwable executeSqlPieceRefused(List<AccessShaper.AppliedRule> rules) {
        String sql = "WITH a AS (" + SQL + ") SELECT * FROM a";
        FederationSqlRunner runner = mock(FederationSqlRunner.class);
        when(runner.prepare(sql, 11L)).thenReturn(Optional.of(new FederationSqlRunner.Prepared(null, Map.of())));
        when(runner.runStreaming(any(), any(), any(), anyString(), anyString(), any(), any())).thenAnswer(inv -> {
            FederationSqlRunner.FragmentGate gate = inv.getArgument(5);
            gate.gate(SQL, CONNECTION);
            throw new FederationSqlRunner.ExtractionRefused(CONVERSION.getMessage(), new FederationException(
                    FederationException.Kind.EXTRACTION_FAILED, CONVERSION.getMessage(), dbRefusal(CONVERSION)));
        });
        AgentSqlService agentSql = new AgentSqlService(browse(rules, CONVERSION), mock(SettingService.class),
                BeanProviders.absent(), mock(FederationQueryExecutor.class), mock(FederationSubstrate.class),
                mock(SqlSourceRouter.class), mock(ReverseCodeMappingApplier.class), mock(AccessShapingService.class),
                mock(DocumentFunctionRunner.class), BeanProviders.of(runner), 30);
        return catchThrowable(() -> agentSql.read(AgentSqlService.Statement.of(CONNECTION, "user1", 11L, sql)
                .inScope(AgentSqlService.sessionScope("mcp", "s-1"), false, 8000), 0, 100, false));
    }

    private static FederationQueryExecutor federation(List<AccessShaper.AppliedRule> rules, SQLException error) {
        SqlExecutor executor = mock(SqlExecutor.class);
        when(executor.executeStreaming(any(), any(), anyString(), anyString(), anyInt(), any(), any()))
                .thenThrow(dbRefusal(error));
        return new FederationQueryExecutor(executor, mock(FederationSubstrate.class), null, null, gateway(rules),
                null, new LoadLineageRegistry(), BeanProviders.absent(), BeanProviders.absent());
    }

    private static final SqlExecutor.RowBatchHandler NO_ROWS = new SqlExecutor.RowBatchHandler() {
        @Override
        public void onHeader(List<ColumnHeader> columns) {
        }

        @Override
        public void onBatch(List<Object[]> batch) {
        }
    };
}
