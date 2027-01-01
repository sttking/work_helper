package com.daquv.quvi;

import com.daquv.quvi.fixture.AppliedChangelog;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 쓰기는 DB Source 마다 꺼짐이 기본이다: changelog 를 적용한 스키마에서 그 칸은 NOT NULL 이고 기본값이
 * 꺼짐(0)이라, 칸이 더해지는 순간 이미 있는 DB Source 는 모두 꺼진 채다.
 *
 * Rule: DB-C10
 */
class DbSourceWritesColumnTest {

    @Test
    void theColumnIsNotNullAndDefaultsToOff() throws Exception {
        try (Connection conn = AppliedChangelog.open();
             Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT IS_NULLABLE, COLUMN_DEFAULT FROM INFORMATION_SCHEMA.COLUMNS"
                     + " WHERE UPPER(TABLE_NAME) = 'QUVI_DB_CONNECTIONS' AND UPPER(COLUMN_NAME) = 'WRITES_ENABLED'")) {
            assertThat(rs.next()).as("quvi_db_connections.writes_enabled 가 changelog 로 생긴다").isTrue();
            assertThat(rs.getString(1)).isEqualTo("NO");
            assertThat(rs.getString(2)).isEqualTo("0");
        }
    }
}
