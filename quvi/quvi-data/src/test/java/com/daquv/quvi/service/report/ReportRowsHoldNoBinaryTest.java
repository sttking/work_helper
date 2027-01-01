package com.daquv.quvi.service.report;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.service.TextStoreService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — report 행 칸에는 binary 가 encode 되어 들어가지 않는다. dataset 행의 byte[] 값은 크기만 적은
 *          표시로 남고, dataset 과 함께 저장하는 길과 열어 둔 행 칸에 이어 쓰는 길이 같다.
 *
 * Rule: DL-I7
 */
class ReportRowsHoldNoBinaryTest extends BaseIntegrationTest {

    private static final List<ColumnHeader> COLS = List.of(
            new ColumnHeader("id", ColumnType.INTEGER), new ColumnHeader("payload", ColumnType.VARCHAR));
    private static final byte[] BYTES = "binary-payload-0123456789".getBytes(StandardCharsets.UTF_8);
    private static final String BASE64 = Base64.getEncoder().encodeToString(BYTES);

    @Autowired private ReportDataStorageService storage;
    @Autowired private TextStoreService textStoreService;

    @Test
    void aSavedDatasetRowStoresBinaryAsASizeMarker() {
        Long reportId = 43_000L;
        DatasetInfo ds = new DatasetInfo();
        ds.setLabel("binary");
        ds.setRows(new SqlResult(COLS, List.<Object[]>of(new Object[]{1, BYTES})), null);
        ds.setColumnMetadata("[]");

        storage.saveDatasets(reportId, List.of(ds));

        assertMarkerOnly(textStoreService.read(
                TextStoreEntityType.CUSTOM_REPORT_DATA, String.valueOf(reportId), "ds:0:row:0"));
    }

    @Test
    void anAppendedRowStoresBinaryAsASizeMarker() {
        String ref = storage.openRows();

        storage.appendRows(ref, 0, List.<Object[]>of(new Object[]{1, BYTES}));

        assertMarkerOnly(textStoreService.read(TextStoreEntityType.CUSTOM_REPORT_DATA_ROWS, ref, "row:0"));
    }

    private static void assertMarkerOnly(String stored) {
        assertThat(stored)
                .contains("<binary " + BYTES.length + " bytes>")
                .doesNotContain(BASE64);
    }
}
