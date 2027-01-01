package com.daquv.quvi.service.federation;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbTransport;
import com.daquv.quvi.fixture.BeanProviders;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.SqlExecutor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * Purpose: invariant — a DB Source is withheld from federation only by its transport's own answer for reading a typed
 * result, and the refusal carries that answer's reason; the DB and Query Guard are never touched for it.
 *
 * Rule: DB-A3
 */
@ExtendWith(MockitoExtension.class)
class FederationTransportSupportTest {

    @Mock private SqlExecutor sqlExecutor;
    @Mock private FederationSubstrate federationSubstrate;
    @Mock private QueryGuardGateService gate;

    @Test
    @DisplayName("transport 가 타입 있는 읽기를 못 한다고 답한 DB Source 는 그 이유로 거부되고 DB·게이트에 닿지 않는다")
    void delegated_source_is_refused_with_the_transports_reason() {
        DbSource delegated = ConnectionFixtures.createProxyConnection();
        DbTransport.Support answer = delegated.transport().support(DbTransport.Operation.TYPED_FETCH);
        assertThat(answer.available()).isFalse();

        FederationQueryExecutor executor = new FederationQueryExecutor(
                sqlExecutor, federationSubstrate,
                null, null, null, null,
                new LoadLineageRegistry(), BeanProviders.of(gate), BeanProviders.absent());

        assertThatThrownBy(() -> executor.extractAndLoad("wf-transport", "user-1", delegated,
                new FederationQueryExecutor.Extraction(ExecutableSqlFixtures.of("SELECT id FROM orders"), "orders", null),
                null, null))
                .isInstanceOfSatisfying(FederationQueryExecutor.FederationException.class, e -> {
                    assertThat(e.getKind()).isEqualTo(FederationQueryExecutor.FederationException.Kind.EXTRACTION_FAILED);
                    assertThat(e.getMessage()).contains(answer.reason());
                });
        verifyNoInteractions(sqlExecutor, gate);
    }
}
