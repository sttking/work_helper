package com.daquv.quvi.entity;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 저장된 비밀번호를 다시 묻는 것은 비밀번호가 실제로 가는 곳이 바뀔 때뿐이다. 직결 Salesforce 에서
 * database 칸(JWT bearer 의 사용자 이름)만 바꾼 수정과 직결 BigQuery 의 어떤 칸 수정도 다시 묻지 않고,
 * host·port 를 바꾸면 여전히 묻는다.
 * Rule: DB-C2
 */
class DbSourceSameTargetTest {

    private static DbSource salesforce(String host, String databaseName) {
        return DbSource.builder().dbType(DbType.SALESFORCE).connectionType(ConnectionType.JDBC)
                .host(host).databaseName(databaseName).build();
    }

    private static DbSource postgres(String host, int port, String databaseName) {
        return DbSource.builder().dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .host(host).port(port).databaseName(databaseName).build();
    }

    @Test
    void salesforceJwtUserChangeKeepsTheStoredPassword() {
        assertThat(salesforce("org.example", null).sameTarget(salesforce("org.example", "user1@example.com"))).isTrue();
        assertThat(salesforce("org.example", "user1@example.com").sameTarget(salesforce("org.example", "user2@example.com")))
                .isTrue();
    }

    @Test
    void salesforceHostChangeAsksForThePasswordAgain() {
        assertThat(salesforce("org.example", "user1@example.com")
                .sameTarget(salesforce("other.example", "user1@example.com"))).isFalse();
    }

    @Test
    void bigQueryKeyFileNameGoesNowhere() {
        DbSource stored = DbSource.builder().dbType(DbType.BIGQUERY).connectionType(ConnectionType.JDBC)
                .databaseName("project-a").build();
        DbSource edited = DbSource.builder().dbType(DbType.BIGQUERY).connectionType(ConnectionType.JDBC)
                .host("x").port(1).databaseName("project-b").build();

        assertThat(stored.sameTarget(edited)).isTrue();
    }

    @Test
    void movingBetweenTransportsOrDialectsAsksAgain() {
        DbSource salesforce = salesforce("org.example", null);
        DbSource proxied = salesforce("org.example", null);
        proxied.setConnectionType(ConnectionType.PROXY);

        assertThat(salesforce.sameTarget(proxied)).isFalse();
        assertThat(postgres("db1", 5432, "sales").sameTarget(salesforce("db1", "sales"))).isFalse();
    }

    @Test
    void aJdbcDatabaseHostPortOrNameChangeAsksAgain() {
        DbSource stored = postgres("db1", 5432, "sales");

        assertThat(stored.sameTarget(postgres("db1", 5432, "sales"))).isTrue();
        assertThat(stored.sameTarget(postgres("db2", 5432, "sales"))).isFalse();
        assertThat(stored.sameTarget(postgres("db1", 5433, "sales"))).isFalse();
        assertThat(stored.sameTarget(postgres("db1", 5432, "other"))).isFalse();
    }
}
