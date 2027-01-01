package com.daquv.quvi.service.nl2sql;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.dto.nl2sql.Nl2sqlResponse;
import com.daquv.quvi.dto.nl2sql.Nl2sqlSqlItem;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.service.download.DownloadLinkSigner;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.LargeFieldTruncator;
import com.fasterxml.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 결과 행은 WS frame 의 발신 절단에 기대어 실리지 않는다. 행 수가 임계 안이어도 넓은 행이라
 *          글자 예산을 넘으면, 저장된 항목은 행 경로(lazy)로 나가고 저장되지 못한 항목은 행 없이 실패 항목으로 나간다 —
 *          어느 쪽이든 응답은 절단 없이 frame 에 든다. 좁은 결과는 전처럼 inline 이다.
 *
 * Rule: WT-C2
 */
class Nl2sqlInlineRowsSizeBudgetTest {

    private static final int THRESHOLD = 1000;
    private static final int FRAME = 1048576;
    private static final ObjectMapper MAPPER = JsonMappers.DATE_AS_STRING;

    private final Nl2sqlResultRefBuilder builder = builder();

    private static Nl2sqlResultRefBuilder builder() {
        Nl2sqlResultRefBuilder b = new Nl2sqlResultRefBuilder(new DownloadLinkSigner(new byte[32], Clock.systemUTC()), new PublicBaseUrl(""));
        ReflectionTestUtils.setField(b, "thresholdRows", THRESHOLD);
        ReflectionTestUtils.setField(b, "defaultPageSize", THRESHOLD);
        ReflectionTestUtils.setField(b, "frameSize", FRAME);
        return b;
    }

    // 900행 × 60자 20 column — 행 수는 임계 안, 직렬화하면 1MB 를 넘는다.
    private static Nl2sqlSqlItem wide(int index, boolean stored) {
        String cell = "가".repeat(60);
        List<ColumnHeader> columns = new ArrayList<>();
        for (int c = 0; c < 20; c++) {
            columns.add(new ColumnHeader("c" + c, ColumnType.VARCHAR));
        }
        List<Object[]> data = new ArrayList<>();
        for (int r = 0; r < 900; r++) {
            Object[] row = new Object[20];
            Arrays.fill(row, cell);
            data.add(row);
        }
        return Nl2sqlSqlItem.builder().index(index).executableSql("SELECT " + index)
                .carrier(new SqlResult(columns, data)).rowCount(900).rowsStored(stored).build();
    }

    private static Nl2sqlSqlItem narrow(int index, boolean stored) {
        List<Object[]> data = new ArrayList<>();
        for (int r = 0; r < 900; r++) {
            data.add(new Object[]{r});
        }
        return Nl2sqlSqlItem.builder().index(index).executableSql("SELECT " + index)
                .carrier(new SqlResult(List.of(new ColumnHeader("n", ColumnType.INTEGER)), data))
                .rowCount(900).rowsStored(stored).build();
    }

    private Nl2sqlResponse apply(Nl2sqlSqlItem... items) {
        Nl2sqlResponse response = Nl2sqlResponse.builder().workflowId("wf-size")
                .sqls(new ArrayList<>(List.of(items))).build();
        builder.apply(response);
        return response;
    }

    // WS 최종 frame 처럼 body 에 응답을 싸서 발신 절단을 거친다.
    private static String sent(Nl2sqlResponse response) throws Exception {
        String json = MAPPER.writeValueAsString(Map.of("type", "result", "body", response));
        return LargeFieldTruncator.capJsonToFrame(json, MAPPER, FRAME);
    }

    @Test
    void wideStoredRowsGoLazy_andTheReplyIsNotTruncated() throws Exception {
        Nl2sqlResponse r = apply(wide(0, true));

        Nl2sqlSqlItem item = r.getSqls().get(0);
        assertThat(item.getResult().rows()).isNull();
        assertThat(item.getResult().ref().href()).isEqualTo("/workflow/wf-size/sqls/0/rows");
        assertThat(item.getResult().rowCount()).isEqualTo(900);
        assertThat(item.getResult().downloads()).isNotNull();
        assertThat(sent(r)).doesNotContain("\"truncated\"");
    }

    @Test
    void wideRowsThatWereNeverStoredFailTheItem_insteadOfRidingTheFrame() throws Exception {
        Nl2sqlResponse r = apply(wide(0, false));

        Nl2sqlSqlItem item = r.getSqls().get(0);
        assertThat(item.isSuccess()).isFalse();
        assertThat(item.getError().code()).isEqualTo(Nl2sqlResultRefBuilder.TOO_LARGE_CODE);
        assertThat(item.getResult()).isNull();
        assertThat(sent(r)).doesNotContain("\"truncated\"");
    }

    @Test
    void narrowRowsStillInline() {
        Nl2sqlResponse r = apply(narrow(0, true));

        Nl2sqlSqlItem item = r.getSqls().get(0);
        assertThat(item.getResult().rows()).hasSize(900);
        assertThat(item.getResult().ref()).isNull();
    }

    @Test
    void rowsThatWereNeverStoredTakeTheSizeBudgetBeforeStoredOnes() {
        Nl2sqlSqlItem unstored = wide(0, false);
        unstored.setCarrier(new SqlResult(unstored.getCarrier().columns(), unstored.getCarrier().rows().subList(0, 300)));
        unstored.setRowCount(300);
        Nl2sqlSqlItem stored = wide(1, true);
        stored.setCarrier(new SqlResult(stored.getCarrier().columns(), stored.getCarrier().rows().subList(0, 300)));
        stored.setRowCount(300);

        Nl2sqlResponse r = apply(unstored, stored);

        assertThat(r.getSqls().get(0).getResult().rows()).as("행 경로가 답하지 못하는 항목은 inline").hasSize(300);
        assertThat(r.getSqls().get(1).getResult().ref()).as("남은 예산에 들지 않는 저장 항목은 lazy").isNotNull();
    }
}
