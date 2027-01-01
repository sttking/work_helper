package com.daquv.quvi.service.sql.access;

import com.daquv.quvi.dto.dbbrowse.SqlExportRequest;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.AccessRefusalException;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.fixture.BeanProviders;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.dbbrowse.DbBrowseService;
import com.daquv.quvi.service.dbbrowse.TableRemarkService;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.federation.FederationSubstrate;
import com.daquv.quvi.service.federation.LoadLineageRegistry;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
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
 * Purpose: invariant — where quvi-data does not know the visible column list, a statement carrying a column Access Rule that
 * dies on the DB's "no such column" is answered at the {@code access_column_denied} grade on every surface that hands
 * rows to a person or an outside agent (SQL editor run and export, stored-statement re-read, the stored-statement path
 * a Data Endpoint runs on), naming the column and the table and carrying the DB's own text — not as an execution
 * failure. The same failure without a column rule stays an execution failure. Where quvi knew the list (a literal one,
 * or one it filled from Request Attributes), the failure is answered at that grade only when the name the DB could not
 * find is one the list hides — a reference shaping could not attribute before execution, such as an unqualified name in
 * a join; any other name is a misspelling and stays an execution failure. The refusal names only the tables that could
 * have hidden the name, and where every such table's list is known it names the column the way the check before
 * execution does — semantic table and column, then the physical name — even when the statement wrote the physical name.
 *
 * Rule: AS-I14
 */
class ColumnDeniedAtExecutionSurfacesTest {

    private static final String SQL = "SELECT salary FROM emp";
    private static final String DB_ERROR = "ERROR: column \"salary\" does not exist";
    private static final AccessShaper.AppliedRule COLUMN_RULE =
            new AccessShaper.AppliedRule("EMP", "column", "{{cols}}", "employee", null);
    /** 목록을 quvi-data 가 아는 규칙 — salary 는 이 테이블의 이름이 아니다. */
    private static final AccessShaper.AppliedRule KNOWN_COLUMN_RULE =
            new AccessShaper.AppliedRule("DEPT", "column", "dept_no, dept_name", "department", null);
    private static final AccessShaper.KnownColumnList KNOWN_LIST =
            new AccessShaper.KnownColumnList(KNOWN_COLUMN_RULE, Map.of("budget", "department.budget (DEPT.budget)"));
    /** 목록을 quvi-data 가 아는 규칙 — 물리 이름 salary 인 semantic column pay 를 가린다. */
    private static final AccessShaper.AppliedRule KNOWN_HIDING_RULE =
            new AccessShaper.AppliedRule("EMP", "column", "emp_no, name", "employee", null);
    private static final String PAY_REFERENCE = "employee.pay (EMP.salary)";
    private static final AccessShaper.KnownColumnList KNOWN_HIDING_LIST = new AccessShaper.KnownColumnList(
            KNOWN_HIDING_RULE, Map.of("salary", PAY_REFERENCE, "pay", PAY_REFERENCE));
    private static final DbSource CONNECTION = ConnectionFixtures.createPostgresConnection();

    @Test
    void editorRunAnswersAtTheColumnDeniedGrade() {
        DbBrowseService browse = browse(List.of(COLUMN_RULE));

        assertColumnDenied(() -> browse.query("user1", null, SQL, 100));
    }

    @Test
    void editorExportAnswersAtTheColumnDeniedGrade() {
        DbBrowseService browse = browse(List.of(COLUMN_RULE));

        assertColumnDenied(() -> browse.exportQuery("user1", new SqlExportRequest(null, SQL, "csv")));
    }

    @Test
    void storedStatementReReadAnswersAtTheColumnDeniedGrade() {
        DbBrowseService browse = browse(List.of(COLUMN_RULE));

        assertColumnDenied(() -> browse.prepareStoredStatement(CONNECTION, "user1", SQL, null, true)
                .read(0, 100, NO_ROWS));
    }

    @Test
    void storedStatementRunOfADataEndpointAnswersAtTheColumnDeniedGrade() {
        FederationQueryExecutor executor = federation(List.of(COLUMN_RULE));

        assertColumnDenied(() -> executor.executeShapedStreaming(SQL, CONNECTION, "wf", "user1",
                FederationQueryExecutor.REPORT_STREAM_BATCH, NO_ROWS));
    }

    @Test
    void withoutAColumnRuleTheSameFailureStaysAnExecutionFailure() {
        DbBrowseService browse = browse(List.of());
        FederationQueryExecutor executor = federation(List.of());

        assertThat(catchThrowable(() -> browse.query("user1", null, SQL, 100)))
                .isInstanceOf(StatementRefusedException.class);
        assertThat(catchThrowable(() -> executor.executeShapedStreaming(SQL, CONNECTION, "wf", "user1",
                FederationQueryExecutor.REPORT_STREAM_BATCH, NO_ROWS)))
                .isInstanceOf(StatementRefusedException.class);
    }

    @Test
    void whereQuviKnewTheListANameItDoesNotHideStaysAnExecutionFailure() {
        DbBrowseService browse = browse(List.of(KNOWN_COLUMN_RULE), List.of(KNOWN_LIST));
        FederationQueryExecutor executor = federation(List.of(KNOWN_COLUMN_RULE), List.of(KNOWN_LIST));

        assertThat(catchThrowable(() -> browse.query("user1", null, SQL, 100)))
                .isInstanceOf(StatementRefusedException.class);
        assertThat(catchThrowable(() -> executor.executeShapedStreaming(SQL, CONNECTION, "wf", "user1",
                FederationQueryExecutor.REPORT_STREAM_BATCH, NO_ROWS)))
                .isInstanceOf(StatementRefusedException.class);
    }

    @Test
    void whereQuviKnewTheListANameItHidesAnswersAtTheColumnDeniedGrade() {
        DbBrowseService browse = browse(List.of(KNOWN_HIDING_RULE), List.of(KNOWN_HIDING_LIST));
        FederationQueryExecutor executor = federation(List.of(KNOWN_HIDING_RULE), List.of(KNOWN_HIDING_LIST));

        assertColumnDenied(() -> browse.query("user1", null, SQL, 100), "'" + PAY_REFERENCE + "'");
        assertColumnDenied(() -> executor.executeShapedStreaming(SQL, CONNECTION, "wf", "user1",
                FederationQueryExecutor.REPORT_STREAM_BATCH, NO_ROWS), "'" + PAY_REFERENCE + "'");
    }

    @Test
    void theRefusalNamesOnlyTheTablesThatCouldHideTheName() {
        DbBrowseService browse = browse(List.of(KNOWN_COLUMN_RULE, COLUMN_RULE), List.of(KNOWN_LIST));

        Throwable thrown = catchThrowable(() -> browse.query("user1", null, SQL, 100));

        assertColumnDenied(() -> {
            throw thrown;
        });
        assertThat(thrown.getMessage()).doesNotContain("department");
    }

    private static void assertColumnDenied(ThrowingCallable call) {
        assertColumnDenied(call, "'salary'");
    }

    private static void assertColumnDenied(ThrowingCallable call, String column) {
        Throwable thrown = catchThrowable(call);

        assertThat(thrown).isInstanceOf(AccessRefusalException.class);
        AccessRefusalException refusal = (AccessRefusalException) thrown;
        assertThat(refusal.getCode()).isEqualTo(AccessDenialGrade.ACCESS_COLUMN_DENIED);
        assertThat(refusal.getMessage()).contains("employee (EMP)", column, DB_ERROR);
    }

    private static SemanticSqlGateway.Executable executable(List<AccessShaper.AppliedRule> rules,
            List<AccessShaper.KnownColumnList> knownLists) {
        return ExecutableSqlFixtures.executable(SQL, !rules.isEmpty(), rules, knownLists);
    }

    private static StatementRefusedException dbRefusal() {
        return new StatementRefusedException("Query Execution Failed: " + DB_ERROR, new SQLException(DB_ERROR));
    }

    private static SemanticSqlGateway gateway(List<AccessShaper.AppliedRule> rules,
            List<AccessShaper.KnownColumnList> knownLists) {
        SemanticSqlGateway gateway = mock(SemanticSqlGateway.class);
        when(gateway.rewrite(any())).thenReturn(ExecutableSqlFixtures.rewritten(SQL));
        SemanticSqlGateway.Executable executable = executable(rules, knownLists);
        when(gateway.toExecutable(any(), any())).thenReturn(executable);
        return gateway;
    }

    private static DbBrowseService browse(List<AccessShaper.AppliedRule> rules) {
        return browse(rules, List.of());
    }

    private static DbBrowseService browse(List<AccessShaper.AppliedRule> rules,
            List<AccessShaper.KnownColumnList> knownLists) {
        DbSourceService connections = mock(DbSourceService.class);
        when(connections.dbSourceForTurn(anyString(), any())).thenReturn(Optional.of(CONNECTION));
        SqlExecutor executor = mock(SqlExecutor.class);
        when(executor.streamBounded(any(), any(), any(), anyString(), anyString(), any(), any()))
                .thenThrow(dbRefusal());
        return new DbBrowseService(connections, mock(UniverseSourceViewService.class), mock(SettingService.class),
                mock(InformationSchemaService.class), executor, gateway(rules, knownLists), mock(PhysicalSqlGateway.class),
                mock(TableRemarkService.class), mock(AccessShapingService.class),
                mock(ReverseCodeMappingApplier.class));
    }

    private static FederationQueryExecutor federation(List<AccessShaper.AppliedRule> rules) {
        return federation(rules, List.of());
    }

    private static FederationQueryExecutor federation(List<AccessShaper.AppliedRule> rules,
            List<AccessShaper.KnownColumnList> knownLists) {
        SqlExecutor executor = mock(SqlExecutor.class);
        when(executor.executeStreaming(any(), any(), anyString(), anyString(), anyInt(), any(), any()))
                .thenThrow(dbRefusal());
        return new FederationQueryExecutor(executor, mock(FederationSubstrate.class), null, null, gateway(rules, knownLists),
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
