package com.daquv.quvi;

import com.daquv.quvi.fixture.AppliedChangelog;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 정본 저장소에는 값 집합을 거는 CHECK 제약이 없다. 허용 값은 application 의 enum 이 진다.
 * CHECK 는 값이 하나 늘 때마다 떼고 다시 걸어야 하고, 그 "걸려 있나" 를 묻는 방법이 DBMS 마다 달라 매번 갈라진
 * changeset 을 요구한다. 걸어 두면 enum 에 값을 더한 날 운영이 깨진다(2026-06-19, workflow_status 'canceled').
 *
 * Rule: DL-V1
 */
class NoCheckConstraintTest {

    @Test
    void theAppliedSchemaHasNoCheckConstraint() throws Exception {
        List<String> checks = new ArrayList<>();
        try (Connection conn = AppliedChangelog.open();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT TABLE_NAME, CONSTRAINT_NAME FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS "
                   + "WHERE CONSTRAINT_TYPE = 'CHECK'");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                checks.add(rs.getString("TABLE_NAME") + "." + rs.getString("CONSTRAINT_NAME"));
            }
        }

        assertThat(checks).as("changelog 를 끝까지 적용한 schema 의 CHECK 제약").isEmpty();
    }
}
