package com.daquv.quvi.service.nl2sql;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.QueryResult;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.TextStoreRepository;
import com.daquv.quvi.service.TextStoreService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — NL2SQL 결과 행은 text_store 가 아니라 결과 행 저장소에 남고, 저장한 순서 그대로 page 로
 *          읽힌다. 한 행이 4000 byte 를 넘어도 그대로 돌아온다. 결과 행 저장소로 옮기기 전에 text_store 에 남은
 *          행도 같은 page 로 읽힌다 — 옮기지 않은 이력이 빈 표로 보이지 않는다.
 *
 * Rule: NR-C22
 */
class ResultRowsLiveOutsideTextStoreTest extends BaseIntegrationTest {

    private static final List<ColumnHeader> N_COLS = List.of(new ColumnHeader("n", ColumnType.INTEGER));

    @Autowired private Nl2sqlResultStorageService storage;
    @Autowired private Nl2sqlResultRowStore rowStore;
    @Autowired private TextStoreService textStoreService;
    @Autowired private TextStoreRepository textStoreRepository;

    @Test
    void rowsComeBackInStoredOrderAndNeverLandInTheTextStore() {
        String workflowId = "wf-rows-order";
        List<Object[]> rows = new ArrayList<>();
        for (int n = 0; n < 12; n++) rows.add(new Object[]{n});
        // DB Source 자리가 없는 항목은 다시 읽을 원천이 없어 행을 전부 남긴다.
        QueryResult item = new QueryResult("SELECT n FROM t", List.of(), new SqlResult(N_COLS, rows));
        item.setExecIndex(0);

        storage.saveItem(workflowId, "u-rows", item);

        assertThat(values(storage.readStoredRows(workflowId, 0, 0, 12)))
                .as("행 번호 10 이 2 앞에 오지 않는다")
                .containsExactly(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11);
        assertThat(values(storage.readStoredRows(workflowId, 0, 9, 5))).containsExactly(9, 10, 11);
        assertThat(textStoreRepository.findFieldNamesWithPrefix(TextStoreEntityType.NL2SQL_RESULT.code(),
                workflowId, "exec:0:row:", PageRequest.of(0, 100))).isEmpty();
    }

    @Test
    void aRowWiderThanOneChunkComesBackWhole() {
        String wide = "가".repeat(3000);   // 9,000 byte — 조각 셋
        assertThat(wide.getBytes(StandardCharsets.UTF_8).length).isGreaterThan(8000);

        rowStore.insert("wf-rows-wide", 0, 0, List.of("[\"a\"]", "[\"" + wide + "\"]", ""));

        assertThat(rowStore.read("wf-rows-wide", 0, 0, 10))
                .containsExactly("[\"a\"]", "[\"" + wide + "\"]", "");
    }

    @Test
    void rowsStoredInTheTextStoreBeforeTheMoveAreStillPaged() {
        String workflowId = "wf-rows-legacy";
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("exec:0:columns", "[{\"name\":\"n\",\"type\":\"INTEGER\"}]");
        for (int n = 0; n < 11; n++) fields.put("exec:0:row:" + n, "[" + n + "]");
        textStoreService.insertBatchFields(TextStoreEntityType.NL2SQL_RESULT, workflowId, fields);

        assertThat(values(storage.readStoredRows(workflowId, 0, 0, 11)))
                .containsExactly(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10);
        assertThat(values(storage.readStoredRows(workflowId, 0, 9, 5))).containsExactly(9, 10);
    }

    private static List<Integer> values(SqlResult result) {
        return result.rows().stream().map(r -> ((Number) r[0]).intValue()).toList();
    }
}
