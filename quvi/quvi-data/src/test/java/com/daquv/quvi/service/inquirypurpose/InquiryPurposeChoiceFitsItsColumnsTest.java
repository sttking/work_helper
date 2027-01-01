package com.daquv.quvi.service.inquirypurpose;

import com.daquv.quvi.fixture.AppliedChangelog;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 앱이 받는 길이의 사유와 목적 이름은 byte 로 재는 DBMS 에서도 고른 기록의 칸에 들어간다. 앱은 글자 수로 재므로
 *          changelog 가 만드는 칸은 그 글자 수의 4배(UTF-8 한 글자의 최대 byte) 이상이고, 목적 이름 칸은 넓힌 뒤에도 NOT NULL 이다.
 *          H2 는 글자 수로 재므로 이 대조가 없으면 여기서는 기록되고 byte 로 재는 DBMS 에서만 DB 오류로 깨진다.
 *
 * Rule: IP-I5
 */
class InquiryPurposeChoiceFitsItsColumnsTest {

    private static final int MAX_UTF8_BYTES_PER_CHAR = 4;

    @Test
    void theReasonColumnHoldsTheLongestAcceptedReasonInBytes() throws Exception {
        assertThat(width("REASON")).isGreaterThanOrEqualTo(
                InquiryPurposeService.MAX_REASON_LENGTH * MAX_UTF8_BYTES_PER_CHAR);
    }

    @Test
    void thePurposeNameColumnHoldsTheLongestAcceptedNameInBytesAndStaysNotNull() throws Exception {
        assertThat(width("PURPOSE_NAME")).isGreaterThanOrEqualTo(
                InquiryPurposeService.MAX_NAME_LENGTH * MAX_UTF8_BYTES_PER_CHAR);
        assertThat(nullable("PURPOSE_NAME")).isEqualTo("NO");
    }

    private static int width(String column) throws Exception {
        return Integer.parseInt(read(column, "CHARACTER_MAXIMUM_LENGTH"));
    }

    private static String nullable(String column) throws Exception {
        return read(column, "IS_NULLABLE");
    }

    private static String read(String column, String attribute) throws Exception {
        try (Connection conn = AppliedChangelog.open();
             PreparedStatement st = conn.prepareStatement("SELECT " + attribute + " FROM INFORMATION_SCHEMA.COLUMNS"
                     + " WHERE UPPER(TABLE_NAME) = 'QUVI_INQUIRY_PURPOSE_CHOICE' AND UPPER(COLUMN_NAME) = ?")) {
            st.setString(1, column);
            try (ResultSet rs = st.executeQuery()) {
                assertThat(rs.next()).as("quvi_inquiry_purpose_choice." + column + " 가 changelog 로 생긴다").isTrue();
                return rs.getString(1);
            }
        }
    }
}
