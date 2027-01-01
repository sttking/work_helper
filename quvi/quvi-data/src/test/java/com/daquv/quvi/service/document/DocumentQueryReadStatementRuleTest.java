package com.daquv.quvi.service.document;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.sql.DesignatedOperator;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.PhysicalSqlGateways;
import com.daquv.quvi.service.sql.SqlExecutor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Purpose: invariant — Document Query 의 읽기는 쓴 그대로의 문장이 그 DB Source 의 statement rule 판정을 받는다. 어기면 고객 DB 로
 * 나가지 않고 문장 갈래의 읽기 실패로 남는다.
 *
 * Rule: SX-C7
 */
class DocumentQueryReadStatementRuleTest {

    private static final DbSource CONNECTION = DbSource.builder().id(10L).dbType(DbType.POSTGRESQL)
            .connectionType(ConnectionType.JDBC).databaseName("db").statementRules("select-star").build();

    private final SqlExecutor executor = mock(SqlExecutor.class);
    private final PhysicalSqlGateway gateway = PhysicalSqlGateways.judgingStatementRules(PhysicalSqlGateways.passthrough());
    private final DocumentQueryReader reader =
            new DocumentQueryReader(null, null, null, null, executor, gateway, mock(DesignatedOperator.class));

    @Test
    @DisplayName("SELECT * 인 문서 본문은 고객 DB 로 나가지 않고 문장 갈래로 실패한다")
    void aStatementBreakingTheRuleStaysOffTheCustomerDb() {
        DocumentReadFailure failure = catchThrowableOfType(
                () -> reader.document(CONNECTION, "SELECT * FROM thread_msg", "curator", List.of("doc_key"),
                        List.<Object>of(7)),
                DocumentReadFailure.class);

        assertThat(failure).isNotNull();
        assertThat(failure.kind()).isEqualTo(DocumentReadFailure.Kind.STATEMENT);
        assertThat(failure.getMessage()).contains("select-star");
        verify(executor, never()).streamBounded(any(), any(), any(), any(), any(), any(), any());
    }
}
