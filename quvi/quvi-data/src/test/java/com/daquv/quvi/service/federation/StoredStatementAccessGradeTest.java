package com.daquv.quvi.service.federation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.AccessRefusalException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.RefusedBeforeExecutionException;
import com.daquv.quvi.fixture.BeanProviders;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.OutsideSemanticSchemaException;
import com.daquv.quvi.service.sql.SemanticSchemaRefusal;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;

/**
 * Purpose: invariant — the gate every stored statement passes (report refresh and viewer runs, Data Endpoint, event
 * conditions) refuses a table refusal and a column-permission block at the {@code access_column_denied} grade and a
 * rule that could not be applied at {@code access_rejected}, as the query agent, the operator tools and the SQL editor do. Folded
 * into one not-authorized failure, an external agent reads the table refusal as "the endpoint failed to run". A
 * statement that references something outside the semantic schema is no permission refusal: it keeps its own grade
 * ({@code unknown_table}/{@code unknown_column}) and is not a not-authorized failure, since fixing the name lifts it.
 * Either refusal stays a refusal before execution, so a report keeps showing its reason.
 *
 * Rule: AS-I16, SL-I69
 */
class StoredStatementAccessGradeTest {

    private static final String SQL = "SELECT amount FROM sales";
    private static final String CLOSED = "이 요청자에게 닫힌 데이터를 참조해 쿼리를 실행하지 않았습니다.";

    @Test
    void aTableRefusalAnswersAtTheColumnDeniedGrade_andNamesNoTable() {
        AccessRefusalException refusal = refusalOf(refused(CLOSED, List.of(), true));

        assertThat(refusal.getCode()).isEqualTo("access_column_denied");
        assertThat(refusal.getMessage()).isEqualTo(CLOSED).doesNotContain("sales");
        assertThat(refusal).isInstanceOf(RefusedBeforeExecutionException.class);
    }

    @Test
    void aColumnPermissionBlockAnswersAtTheColumnDeniedGrade() {
        AccessRefusalException refusal = refusalOf(
                refused("열람 권한이 없는 컬럼 'amount' 를 참조했습니다.", List.of("amount"), false));

        assertThat(refusal.getCode()).isEqualTo("access_column_denied");
    }

    @Test
    void aRuleThatCouldNotBeAppliedStaysAccessRejected() {
        AccessRefusalException refusal = refusalOf(refused("권한 규칙을 적용하지 못했습니다.", List.of(), false));

        assertThat(refusal.getCode()).isEqualTo("access_rejected");
    }

    @Test
    void anOutsideSemanticSchemaRefusalKeepsItsOwnGrade_notThePermissionOne() {
        SemanticSchemaRefusal outside = new SemanticSchemaRefusal(SemanticSchemaRefusal.UNKNOWN_COLUMN,
                List.of("note"), "semantic schema 에 없는 열을 참조했습니다: note");
        SemanticSqlGateway.Executable executable = new SemanticSqlGateway.Executable(null, null, false, null,
                List.of(), false, false, List.of(), List.of(), List.of(), Set.of(), SQL, List.of(), outside);

        Throwable thrown = catchThrowable(() -> run(executable));

        assertThat(thrown).isInstanceOf(OutsideSemanticSchemaException.class)
                .isNotInstanceOf(AccessRefusalException.class)
                .isInstanceOf(RefusedBeforeExecutionException.class)
                .hasMessage(outside.message());
        OutsideSemanticSchemaException refusal = (OutsideSemanticSchemaException) thrown;
        assertThat(refusal.refusal().code()).isEqualTo("unknown_column");
        assertThat(refusal.getExceptionMessage()).isNotEqualTo(ExceptionMessage.NOT_AUTHORIZED);
    }

    private static SemanticSqlGateway.Executable refused(String reason, List<String> deniedColumns,
            boolean tableDenied) {
        return new SemanticSqlGateway.Executable(null, null, true, reason, deniedColumns, tableDenied, false,
                List.of(), List.of(), List.of(), Set.of(), SQL, List.of());
    }

    private static AccessRefusalException refusalOf(SemanticSqlGateway.Executable executable) {
        AccessRefusalException refusal = catchThrowableOfType(() -> run(executable), AccessRefusalException.class);
        assertThat(refusal).as("권한 거부는 등급이 실린 거부로 나간다").isNotNull();
        return refusal;
    }

    private static void run(SemanticSqlGateway.Executable executable) {
        DbSource connection = ConnectionFixtures.createPostgresConnection();
        SemanticSqlGateway gateway = mock(SemanticSqlGateway.class);
        when(gateway.rewrite(any())).thenReturn(ExecutableSqlFixtures.rewritten(SQL));
        when(gateway.toExecutable(any(), any())).thenReturn(executable);
        FederationQueryExecutor executor = new FederationQueryExecutor(mock(SqlExecutor.class),
                mock(FederationSubstrate.class), null, null, gateway, null, new LoadLineageRegistry(),
                BeanProviders.absent(), BeanProviders.absent());
        executor.executeShapedStreaming(SQL, connection, "wf", "user1", FederationQueryExecutor.REPORT_STREAM_BATCH,
                mock(SqlExecutor.RowBatchHandler.class));
    }
}
