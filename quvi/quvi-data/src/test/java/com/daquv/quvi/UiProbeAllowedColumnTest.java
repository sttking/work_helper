package com.daquv.quvi;

import com.daquv.quvi.fixture.AppliedChangelog;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: boundary — changelog 를 적용한 스키마에서 계정의 UI 점검 허락 칸은 NOT NULL 이고 기본값이 꺼짐(0)이다.
 *          이미 있는 계정 행은 이 칸을 더하는 순간 꺼짐이 되고, 허락은 운영자가 명시해야 서기 때문이다.
 */
class UiProbeAllowedColumnTest {

    @Test
    void theColumnIsNotNullAndDefaultsToOff() throws Exception {
        try (Connection conn = AppliedChangelog.open();
             Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT IS_NULLABLE, COLUMN_DEFAULT FROM INFORMATION_SCHEMA.COLUMNS"
                     + " WHERE UPPER(TABLE_NAME) = 'QUVI_USER' AND UPPER(COLUMN_NAME) = 'UI_PROBE_ALLOWED'")) {
            assertThat(rs.next()).as("quvi_user.ui_probe_allowed 가 changelog 로 생긴다").isTrue();
            assertThat(rs.getString(1)).isEqualTo("NO");
            assertThat(rs.getString(2)).isEqualTo("0");
        }
    }
}
