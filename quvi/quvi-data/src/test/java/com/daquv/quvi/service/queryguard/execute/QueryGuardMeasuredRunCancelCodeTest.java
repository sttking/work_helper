package com.daquv.quvi.service.queryguard.execute;

import com.daquv.quvi.entity.DbType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 측정 실행이 vendor code 1013 을 dialect 와 상관없이 캡이 끊은 것으로 읽어, SQL Server 에서 FROM 의 같은
 * 노출 이름 오류로 시작도 안 한 문장이 캡 값의 timeout 으로 남던 문제(야간 재검증이 SAFE 를 강등시키고 느린 증거를 심는다).
 * 1013 이 취소인 것은 Oracle 뿐이다.
 */
class QueryGuardMeasuredRunCancelCodeTest {

    @Test
    @DisplayName("Oracle 의 1013 과 어느 dialect 든 SQLSTATE 57014 는 캡이 끊은 것이다")
    void oracleCancelAndQueryCanceledState_areCut() {
        assertThat(QueryGuardExecuteService.isQueryCancel(
                new SQLException("ORA-01013: user requested cancel of current operation", "72000", 1013), DbType.ORACLE))
                .isTrue();
        assertThat(QueryGuardExecuteService.isQueryCancel(
                new SQLException("canceling statement due to statement timeout", "57014"), DbType.POSTGRESQL)).isTrue();
    }

    @Test
    @DisplayName("Oracle 이 아닌 dialect 의 1013 은 캡이 끊은 것이 아니다")
    void vendorCode1013OffOracle_isNotCut() {
        assertThat(QueryGuardExecuteService.isQueryCancel(new SQLException(
                "The objects \"orders\" and \"orders\" in the FROM clause have the same exposed names.", "S0001", 1013),
                DbType.MSSQL)).isFalse();
        assertThat(QueryGuardExecuteService.isQueryCancel(
                new SQLException("Can't get status of './data/t1' (errno: 2)", "HY000", 1013), DbType.MYSQL)).isFalse();
    }
}
