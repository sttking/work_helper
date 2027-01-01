package com.daquv.quvi.service.document;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.DocumentQuery;
import com.daquv.quvi.service.sql.DesignatedOperator;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.PhysicalSqlGateways;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — 읽기 관문이 판정을 못 해 막은 읽기는 문장 탓으로 말하지 않는다. 문장이 거부된 것만 사람이 고쳐야 풀리는
 * 실패이고, 판정을 못 한 것은 다시 읽으면 읽힐 수 있는 고객 DB 쪽 실패다.
 *
 * Rule: DOC-I11
 */
class DocumentReadFailureKindTest {

    private final DocumentQuery query = DocumentQuery.builder().id(9L).universeId(1L).name("thread").ref(9L)
            .keyColumns("doc_key").operatorUserId("curator").build();
    private final DocumentQueryReader.Located located = new DocumentQueryReader.Located(query, "SELECT 1",
            DbSource.builder().dbType(DbType.POSTGRESQL).build());
    private final DocumentKey key = new DocumentKey(1L, 9L, List.<Object>of(7));

    @Test
    @DisplayName("관문이 문장을 거부하면 문장 갈래, 판정을 못 했으면 고객 DB 갈래다")
    void anUnjudgedStatementIsNotBlamedOnTheStatement() {
        assertThat(kindWhenGatewayRejects(true)).isEqualTo(DocumentReadFailure.Kind.STATEMENT);
        assertThat(kindWhenGatewayRejects(false)).isEqualTo(DocumentReadFailure.Kind.CUSTOMER_DB);
    }

    private DocumentReadFailure.Kind kindWhenGatewayRejects(boolean blamesStatement) {
        PhysicalSqlGateway gateway = PhysicalSqlGateways.rejecting("거부 사유", blamesStatement);
        DocumentQueryReader reader = new DocumentQueryReader(null, null, null, null, null, gateway,
                mock(DesignatedOperator.class));
        DocumentReadFailure failure = catchThrowableOfType(
                () -> reader.document(located, key), DocumentReadFailure.class);
        assertThat(failure).isNotNull();
        return failure.kind();
    }
}
