package com.daquv.quvi.service.dbbrowse;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.ExecuteSqlHandler;
import com.daquv.quvi.dto.dbbrowse.SqlExportRequest;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.fixture.BeanProviders;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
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
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.SqlReadOnlyGuard;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import com.daquv.quvi.service.workspace.ReadBudget;
import com.daquv.quvi.service.workspace.TokenEstimator;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.duckdb.DuckDBDriver;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — ExecuteSql, the SQL editor and a stored statement read again mask result rows for the viewer, so a statement naming a column masked for the viewer
 * must not hand out the original value through an error either: a conversion error goes out with its codes only, whether
 * the customer DB or the assembly over stored results raised it. An error that only repeats the statement, and an error
 * of a statement naming no such column, keep the DB's text.
 *
 * Rule: DM-O1
 */
class MaskedColumnErrorCarriesNoDbTextTest {

    private static final String USER = "user1";
    private static final String ORIGINAL = "ORIGINAL-VALUE";
    private static final String CAST_MASKED = "SELECT CAST(ssn AS INTEGER) FROM customer";
    private static final SQLException CONVERSION = new SQLException(
            "ERROR: invalid input syntax for type integer: \"" + ORIGINAL + "\"", "22P02");
    private static final SQLException SYNTAX = new SQLException("ERROR: syntax error at or near \"FORM\"", "42601");
    private static final DbSource CONNECTION = DbSource.builder()
            .id(7L).dbType(DbType.POSTGRESQL).databaseName("db").build();

    private final SqlExecutor executor = mock(SqlExecutor.class);
    private final FederationQueryExecutor federation = mock(FederationQueryExecutor.class);
    private final FederationSubstrate substrate = mock(FederationSubstrate.class);
    private final FederationSqlRunner runner = mock(FederationSqlRunner.class);
    private final AccessShapingService shaping = shaping();
    private final DbBrowseService browse = browse();
    private final AgentSqlService agentSql = agentSql();

    @Test
    void aConversionErrorOfAMaskedColumnGoesOutWithItsCodesOnly() throws Exception {
        databaseRefuses(CONVERSION);

        JsonNode error = executeSql(CAST_MASKED);

        assertThat(error.path("code").asText()).isEqualTo("SQL_EXECUTION_ERROR");
        assertThat(error.path("message").asText()).doesNotContain(ORIGINAL).contains("22P02", "Masking", CAST_MASKED);
    }

    @Test
    void anOracleConversionErrorIsNotTakenForASyntaxError() throws Exception {
        databaseRefuses(new SQLException("ORA-01722: unable to convert string value containing '" + ORIGINAL
                + "' to a number", "42000", 1722));

        assertThat(executeSql(CAST_MASKED).path("message").asText()).doesNotContain(ORIGINAL).contains("1722");
    }

    @Test
    void aSyntaxErrorKeepsTheDbText() throws Exception {
        databaseRefuses(SYNTAX);

        assertThat(executeSql("SELECT ssn FORM customer").path("message").asText()).contains(SYNTAX.getMessage());
    }

    @Test
    void aStatementNamingNoMaskedColumnKeepsTheDbText() throws Exception {
        databaseRefuses(CONVERSION);

        assertThat(executeSql("SELECT CAST(region AS INTEGER) FROM customer").path("message").asText())
                .contains(CONVERSION.getMessage());
    }

    @Test
    void anEditorRunAndItsDownloadCarryNoDbText() {
        databaseRefuses(CONVERSION);

        assertWithoutDbText(catchThrowable(() -> browse.query(USER, null, CAST_MASKED, 100)));
        assertWithoutDbText(catchThrowable(() -> browse.exportQuery(USER,
                new SqlExportRequest(null, CAST_MASKED, "csv"))));
    }

    @Test
    void anEditorRunKeepsTheDbTextThatHoldsNoMaskedValue() {
        databaseRefuses(SYNTAX);
        assertThat(catchThrowable(() -> browse.query(USER, null, "SELECT ssn FORM customer", 100)))
                .hasMessageContaining(SYNTAX.getMessage());

        reset(executor);
        databaseRefuses(CONVERSION);
        assertThat(catchThrowable(() -> browse.query(USER, null, "SELECT CAST(region AS INTEGER) FROM customer", 100)))
                .hasMessageContaining(CONVERSION.getMessage());
    }

    @Test
    void aStoredStatementReadForAPersonCarriesNoDbTextAndAnUnmaskedReadKeepsIt() {
        databaseRefuses(CONVERSION);

        assertWithoutDbText(catchThrowable(() -> browse.prepareStoredStatement(CONNECTION, USER, CAST_MASKED, null, true)
                .read(0, 100, null)));
        assertWithoutDbText(catchThrowable(() -> browse.prepareStoredStatement(CONNECTION, USER, CAST_MASKED, null, true)
                .stream(null)));
        assertThat(catchThrowable(() -> browse.prepareStoredStatement(CONNECTION, USER, CAST_MASKED, null, false)
                .read(0, 100, null))).hasMessageContaining(CONVERSION.getMessage());
    }

    private static void assertWithoutDbText(Throwable thrown) {
        assertThat(thrown).isInstanceOf(StatementRefusedException.class);
        assertThat(thrown.getMessage()).doesNotContain(ORIGINAL).contains("22P02", "Masking");
    }

    @Test
    void aLoadThatFailsOnAMaskedColumnCarriesNoDbText() {
        when(federation.extractAndLoad(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(extractionFailure());

        Throwable thrown = catchThrowable(() -> agentSql.read(statement(CAST_MASKED, null, true), 0, 100, false));

        assertThat(thrown.getMessage()).doesNotContain(ORIGINAL).contains("22P02");
    }

    @Test
    void anAssemblyOverALoadThatReadAMaskedColumnCarriesNoConversionError() throws Exception {
        String sql = "SELECT CAST(x AS INTEGER) FROM t";
        assembledFrom(sql, "SELECT ssn AS x FROM customer", duckDbError("SELECT CAST('" + ORIGINAL + "' AS INTEGER)"));

        Throwable thrown = catchThrowable(() -> agentSql.read(statement(sql, null, false), 0, 100, false));

        assertThat(thrown).isInstanceOfSatisfying(AgentSqlService.Refusal.class,
                r -> assertThat(r.code()).isEqualTo(AgentSqlService.ASSEMBLY_FAILED));
        assertThat(thrown.getMessage()).doesNotContain(ORIGINAL).contains("Conversion Error");
    }

    @Test
    void anAssemblyNameErrorKeepsItsText() throws Exception {
        String sql = "SELECT no_such FROM t";
        String error = duckDbError("SELECT no_such FROM (SELECT 1 AS x) t");
        assembledFrom(sql, "SELECT ssn AS x FROM customer", error);

        assertThat(catchThrowable(() -> agentSql.read(statement(sql, null, false), 0, 100, false)))
                .hasMessage(error).hasMessageContaining("no_such");
    }

    @Test
    void aFederationSqlPieceThatFailsOnAMaskedColumnCarriesNoDbText() {
        String sql = "WITH a AS (" + CAST_MASKED + ") SELECT * FROM a";
        when(runner.prepare(sql, 11L)).thenReturn(Optional.of(new FederationSqlRunner.Prepared(null, Map.of())));
        when(runner.runStreaming(any(), any(), any(), anyString(), anyString(), any(), any())).thenAnswer(inv -> {
            FederationSqlRunner.FragmentGate gate = inv.getArgument(5);
            gate.gate(CAST_MASKED, CONNECTION);
            throw new FederationSqlRunner.ExtractionRefused(CONVERSION.getMessage(), extractionFailure());
        });

        Throwable thrown = catchThrowable(() -> agentSql.read(statement(sql, 11L, false), 0, 100, false));

        assertThat(thrown.getMessage()).doesNotContain(ORIGINAL).contains("22P02");
    }

    private JsonNode executeSql(String sql) throws Exception {
        ExecuteSqlHandler handler = new ExecuteSqlHandler(agentSql, userId -> CONNECTION,
                new ReadBudget(1024, TokenEstimator.fixed(1)));
        AgentState state = new AgentState();
        state.setUserId(USER);
        return JsonMappers.DEFAULT.readTree(handler.execute(state, "ExecuteSql", Map.of("sql", sql))).path("error");
    }

    private void databaseRefuses(SQLException error) {
        when(executor.streamBounded(any(), any(), any(), anyString(), anyString(), any(), any()))
                .thenThrow(new StatementRefusedException("Query Execution Failed: " + error.getMessage(), error));
    }

    private static FederationException extractionFailure() {
        return new FederationException(FederationException.Kind.EXTRACTION_FAILED, CONVERSION.getMessage(),
                new StatementRefusedException(CONVERSION.getMessage(), CONVERSION));
    }

    private void assembledFrom(String sql, String extractionSql, String error) {
        String kept = AgentSqlService.identityScope(AgentSqlService.sessionScope("mcp", "s-1"), USER, 0L,
                RequestAttributes.empty());
        LoadLineageRegistry lineage = new LoadLineageRegistry();
        lineage.recordMasking(kept, "t", extractionSql, Map.of("x", "ssn"),
                List.of(new ColumnHeader("x", ColumnType.VARCHAR)));
        when(substrate.loadedNames(kept)).thenReturn(Set.of("t"));
        when(substrate.lineage()).thenReturn(lineage);
        when(federation.analyzeAssembly(USER, sql))
                .thenReturn(new FederationQueryExecutor.AssemblyPlan(Set.of("t"), Map.of()));
        when(federation.checkAssemblyReadOnly(USER, sql))
                .thenReturn(new SqlReadOnlyGuard.Verdict(null, true, List.of()));
        when(federation.assembleStreaming(any(), any(), any()))
                .thenThrow(new FederationException(FederationException.Kind.ASSEMBLY_FAILED, error));
    }

    // 오류의 머리말로 가르므로 엔진이 실제로 내는 문구로 본다. 앞의 문구는 substrate 가 붙이는 것이다.
    private static String duckDbError(String sql) throws SQLException {
        try (Connection duckDb = new DuckDBDriver().connect("jdbc:duckdb:", new Properties());
             Statement statement = duckDb.createStatement()) {
            Throwable thrown = catchThrowable(() -> {
                try (ResultSet rows = statement.executeQuery(sql)) {
                    rows.next();
                }
            });
            return "DuckDB join 실행 실패: " + thrown.getMessage();
        }
    }

    private static AgentSqlService.Statement statement(String sql, Long versionId, boolean load) {
        return AgentSqlService.Statement.of(CONNECTION, USER, versionId, sql)
                .inScope(AgentSqlService.sessionScope("mcp", "s-1"), load, 8000);
    }

    private static AccessShapingService shaping() {
        AccessShaper shaper = mock(AccessShaper.class);
        when(shaper.userCatalog()).thenReturn(new SensitiveMasker.Catalog(Map.of("ssn", MaskFormat.FULL),
                Set.of("ssn", "region")));
        AccessShapingService shaping = mock(AccessShapingService.class);
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.of(shaper));
        return shaping;
    }

    private DbBrowseService browse() {
        DbSourceService connections = mock(DbSourceService.class);
        when(connections.dbSourceForTurn(anyString(), any())).thenReturn(Optional.of(CONNECTION));
        return new DbBrowseService(connections,
                mock(UniverseSourceViewService.class), mock(SettingService.class), mock(InformationSchemaService.class),
                executor, ExecutableSqlFixtures.passthroughGateway("customer"), mock(PhysicalSqlGateway.class),
                mock(TableRemarkService.class), shaping, mock(ReverseCodeMappingApplier.class));
    }

    private AgentSqlService agentSql() {
        return new AgentSqlService(browse, mock(SettingService.class), BeanProviders.absent(), federation, substrate,
                mock(SqlSourceRouter.class), mock(ReverseCodeMappingApplier.class), shaping,
                mock(DocumentFunctionRunner.class), BeanProviders.of(runner), 30, Clock.systemUTC());
    }
}
