package com.daquv.quvi.service.sql;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — agent 가 받는 결과 page 에는 binary 가 encode 되어 실리지 않는다. page 는 tool 메시지가 되어
 *          생성 기록·대화 기록으로 text store 에 남으므로, 결과의 byte[] 값은 크기만 적은 표시로 적힌다.
 *
 * Rule: DL-I7
 */
class ResultPageHoldsNoBinaryTest {

    private static final byte[] BYTES = "binary-payload-0123456789".getBytes(StandardCharsets.UTF_8);
    private static final String BASE64 = Base64.getEncoder().encodeToString(BYTES);

    @Test
    void aPageWritesBinaryAsASizeMarker() {
        SqlResult result = new SqlResult(
                List.of(new ColumnHeader("id", ColumnType.INTEGER), new ColumnHeader("payload", ColumnType.VARCHAR)),
                List.<Object[]>of(new Object[]{1, BYTES}));

        String page = ResultPresentation.renderPage(result, 0, 1, 1, PresentationConfig.PRODUCTION);

        assertThat(page)
                .contains("<binary " + BYTES.length + " bytes>")
                .doesNotContain(BASE64);
    }
}
