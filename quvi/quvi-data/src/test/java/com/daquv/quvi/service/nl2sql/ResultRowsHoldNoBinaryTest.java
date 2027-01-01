package com.daquv.quvi.service.nl2sql;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.QueryResult;
import com.daquv.quvi.dto.query.SqlResult;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 결과 행 저장소에는 binary 가 encode 되어 들어가지 않는다. 결과 행의 byte[] 값은 크기만 적은
 *          표시로 남고, 한 번에 저장하는 길과 spill 로 나눠 붙이는 길이 같다.
 *
 * Rule: DL-I7
 */
class ResultRowsHoldNoBinaryTest extends BaseIntegrationTest {

    private static final List<ColumnHeader> COLS = List.of(
            new ColumnHeader("id", ColumnType.INTEGER), new ColumnHeader("payload", ColumnType.VARCHAR));
    private static final byte[] BYTES = "binary-payload-0123456789".getBytes(StandardCharsets.UTF_8);
    private static final String BASE64 = Base64.getEncoder().encodeToString(BYTES);

    @Autowired private Nl2sqlResultStorageService storage;
    @Autowired private Nl2sqlResultRowStore rowStore;

    @Test
    void aSavedRowStoresBinaryAsASizeMarker() {
        String workflowId = "wf-rows-binary";
        QueryResult item = new QueryResult("SELECT id, payload FROM t", List.of(),
                new SqlResult(COLS, List.<Object[]>of(new Object[]{1, BYTES})));
        item.setExecIndex(0);

        storage.saveItem(workflowId, "u-binary", item);

        assertMarkerOnly(rowStore.read(workflowId, 0, 0, 10));
    }

    @Test
    void aSpilledRowStoresBinaryAsASizeMarker() {
        String workflowId = "wf-rows-binary-spill";
        storage.beginStreamingResult(workflowId, "u-binary", 0);
        storage.saveStreamingHeader(workflowId, 0, COLS);

        storage.appendStreamingRows(workflowId, 0, 0, List.<Object[]>of(new Object[]{1, BYTES}));

        assertMarkerOnly(rowStore.read(workflowId, 0, 0, 10));
    }

    private static void assertMarkerOnly(List<String> stored) {
        assertThat(stored).hasSize(1);
        assertThat(stored.get(0))
                .contains("<binary " + BYTES.length + " bytes>")
                .doesNotContain(BASE64);
    }
}
