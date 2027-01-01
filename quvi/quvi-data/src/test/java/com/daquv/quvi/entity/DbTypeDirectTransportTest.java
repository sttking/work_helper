package com.daquv.quvi.entity;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — how a dialect connects directly is declared by the dialect, not by its name: a JDBC driver
 * gives JDBC, an SDK gives that SDK's own transport, so a DB Source of an SDK dialect never falls into the JDBC path.
 *
 * Rule: DB-A3
 */
class DbTypeDirectTransportTest {

    @Test
    @DisplayName("SDK 로 붙는다고 선언한 dialect 는 모두 JDBC 가 아닌 자기 transport 를 갖는다")
    void every_sdk_dialect_has_its_own_transport() {
        List<String> wrong = new ArrayList<>();
        for (DbType type : DbType.values()) {
            DbTransport transport;
            try {
                transport = type.directTransport();
            } catch (IllegalStateException e) {
                wrong.add(type + ": " + e.getMessage());
                continue;
            }
            boolean ok = switch (type.directDriver()) {
                case BUNDLED, RUNTIME -> transport == DbTransport.JDBC;
                case SDK -> transport != null && transport != DbTransport.JDBC && transport != DbTransport.PROXY;
                case NONE -> transport == null;
            };
            if (!ok) {
                wrong.add(type + " → " + transport);
            }
        }
        assertThat(wrong).isEmpty();
    }

    @Test
    @DisplayName("직결 DB Source 의 transport 는 dialect 선언을 따르고, 위임은 dialect 와 무관하게 PROXY 다")
    void connection_transport_follows_the_declaration() {
        assertThat(DbSource.builder().dbType(DbType.BIGQUERY).build().transport()).isEqualTo(DbTransport.BIGQUERY);
        assertThat(DbSource.builder().dbType(DbType.POSTGRESQL).build().transport()).isEqualTo(DbTransport.JDBC);
        assertThat(DbSource.builder().dbType(DbType.BIGQUERY).connectionType(ConnectionType.PROXY).build()
                .transport()).isEqualTo(DbTransport.PROXY);
    }
}
