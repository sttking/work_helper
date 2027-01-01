package com.daquv.quvi.agent.nl2sql;

import com.daquv.quvi.dto.query.SqlExecutionOption;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.ConnectionType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 권한 셰이핑 적용 게이트.
 *          적용 여부는 transport(PROXY/JDBC) 무관하게 실행 옵션으로만 정한다:
 *          NO_EXECUTION / EXECUTE = 적용, null = 미적용.
 *          특히 PROXY × EXECUTE = 적용 — 옛 "PROXY 은 NO_EXECUTION 에서만"
 *          게이트가 PROXY 실행 모드에서 권한 조건을 조용히 빠뜨리던 우회의 회귀 잠금
 *          (release/v3.0 은 PR #935, dev 는 same-intent 수정).
 *          (CLAUDE.md `Testing > Test purpose`)
 *
 * Rule: AS-A2, AS-I4
 */
class AccessApplicabilityTest {

    private static DbSource custom() {
        return DbSource.builder().connectionType(ConnectionType.PROXY).build();
    }

    private static DbSource jdbc() {
        return DbSource.builder().connectionType(ConnectionType.JDBC).build();
    }

    @Test
    @DisplayName("PROXY: NO_EXECUTION/EXECUTE 모두 적용 (transport 무관)")
    void custom_appliesInAllExecutionOptions() {
        assertThat(AccessApplicability.appliesTo(custom(), SqlExecutionOption.NO_EXECUTION)).isTrue();
        assertThat(AccessApplicability.appliesTo(custom(), SqlExecutionOption.EXECUTE)).isTrue();
    }

    @Test
    @DisplayName("JDBC: NO_EXECUTION/EXECUTE 모두 적용")
    void jdbc_appliesInAllExecutionOptions() {
        assertThat(AccessApplicability.appliesTo(jdbc(), SqlExecutionOption.NO_EXECUTION)).isTrue();
        assertThat(AccessApplicability.appliesTo(jdbc(), SqlExecutionOption.EXECUTE)).isTrue();
    }

    @Test
    @DisplayName("connection / option null 은 미적용")
    void nulls_notApplied() {
        assertThat(AccessApplicability.appliesTo(null, SqlExecutionOption.EXECUTE)).isFalse();
        assertThat(AccessApplicability.appliesTo(custom(), null)).isFalse();
        assertThat(AccessApplicability.appliesTo(null, null)).isFalse();
    }
}
