package com.daquv.quvi.service.sql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;

/**
 * Purpose: invariant — 사람이 쓴 물리 문장도 그 문장이 나갈 DB Source 의 statement rule 로 쓴 그대로 판정받는다. 거절은 문장 탓이고,
 * 규칙이 꺼진 DB Source 와 COUNT(*) 는 거절되지 않는다.
 *
 * Rule: SX-C7
 */
class StatementRuleJudgesPersonWrittenPhysicalStatementsTest {

    private final PhysicalSqlGateway gateway = new PhysicalSqlGateway(null, null);

    private static DbSource source(String rules) {
        return DbSource.builder().id(7L).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .databaseName("db").statementRules(rules).build();
    }

    @Test
    @DisplayName("규칙이 켜진 DB Source 에서 SELECT * 는 거절되고, 그 거절은 문장 탓이다")
    void selectStarIsRefusedAsTheStatementsFault() {
        assertThatThrownBy(() -> gateway.requireStatementRule("SELECT * FROM dict", source("select-star")))
                .isInstanceOfSatisfying(PhysicalSqlGateway.Rejected.class, rejected -> {
                    assertThat(rejected.blamesTheStatement()).isTrue();
                    assertThat(rejected.getMessage()).contains("select-star");
                });
    }

    @Test
    @DisplayName("규칙이 꺼진 DB Source 와 COUNT(*) 는 통과한다")
    void offAndCountStarPass() {
        assertThatCode(() -> gateway.requireStatementRule("SELECT * FROM dict", source(null))).doesNotThrowAnyException();
        assertThatCode(() -> gateway.requireStatementRule("SELECT COUNT(*) FROM dict", source("select-star")))
                .doesNotThrowAnyException();
    }
}
