package com.daquv.quvi.service.anomaly;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * Purpose: invariant — 저장된 SQL 은 그 DB Source 의 방언으로 쓰여 있다. 서로 다른 테이블 규칙이 PostgreSQL 이 아닌 DBMS 의 문장에서도
 * 테이블을 읽어야 한다. 한 방언으로만 읽으면 다른 DBMS 의 문장은 모두 "테이블 없음"이 되어 그 규칙이 조용히 멈춘다.
 */
class AnomalyWatchTablesAcrossDialectsTest {

    @Test
    void tablesAreReadFromMySqlAndOracleAndSqlServerStatementsToo() {
        assertThat(AnomalyWatchService.tablesOf("SELECT `a` FROM `orders` o JOIN `items` i ON o.id = i.order_id"))
                .containsExactlyInAnyOrder("orders", "items");
        assertThat(AnomalyWatchService.tablesOf(
                "SELECT employee_id FROM employees START WITH manager_id IS NULL CONNECT BY PRIOR employee_id = manager_id"))
                .containsExactly("employees");
        assertThat(AnomalyWatchService.tablesOf("SELECT TOP 10 [a] FROM [dbo].[orders]")).containsExactly("orders");
    }

    @Test
    void aStatementNoDialectReadsIsDistinguishedFromOneWithoutTables() {
        assertThat(AnomalyWatchService.parseTables("이건 SQL 이 아니다 ((")).isEmpty();
        assertThat(AnomalyWatchService.parseTables("SELECT 1")).contains(Set.of());
    }
}
