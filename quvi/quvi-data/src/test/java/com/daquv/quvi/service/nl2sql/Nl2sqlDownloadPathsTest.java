package com.daquv.quvi.service.nl2sql;

import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.service.download.DownloadLinkSigner;
import java.time.Clock;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.dto.nl2sql.Nl2sqlResponse;
import com.daquv.quvi.dto.nl2sql.Nl2sqlSqlItem;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 응답 항목은 행이 결과 저장소에 남았으면 inline 이든 lazy 든 그 행 전부를 받는 자리 둘을
 *          싣는다 — 사람이 여는 서명 링크(그 항목·그 형식 하나만 열린다)와 호출 시스템이 부르는 REST 경로. 남지 않았으면
 *          싣지 않는다 — 내려받기는 저장된 항목만 답하므로 답하지 못할 자리를 광고하지 않는다. 소스가 앞 행만 준 항목도
 *          싣지 않는다 — 받은 행은 전체가 아니라 어느 자리로 열어도 거부된다.
 *
 * Rule: NR-C18
 */
class Nl2sqlDownloadPathsTest {

    private static final int THRESHOLD = 1000;

    private static final DownloadLinkSigner SIGNER = new DownloadLinkSigner(new byte[32], Clock.systemUTC());

    private final Nl2sqlResultRefBuilder builder = builder();

    private static Nl2sqlResultRefBuilder builder() {
        Nl2sqlResultRefBuilder b = new Nl2sqlResultRefBuilder(SIGNER, new PublicBaseUrl("https://quvi.example.com/"));
        ReflectionTestUtils.setField(b, "thresholdRows", THRESHOLD);
        ReflectionTestUtils.setField(b, "defaultPageSize", THRESHOLD);
        return b;
    }

    // 링크가 여는 대상 — 바깥 주소 아래 /files/rows/ 의 서명을 같은 서명기로 읽는다.
    private static Optional<String> opens(String link) {
        String prefix = "https://quvi.example.com/files/rows/";
        assertThat(link).startsWith(prefix);
        return SIGNER.verify(link.substring(prefix.length()))
                .filter(c -> DownloadLinkSigner.KIND_ROWS.equals(c.kind()))
                .map(c -> c.workflowId() + "#" + c.index() + "#" + c.format());
    }

    private static Nl2sqlSqlItem withRows(int index, int rows, boolean stored) {
        List<Object[]> data = new ArrayList<>(rows);
        for (int r = 0; r < rows; r++) {
            data.add(new Object[]{r});
        }
        return Nl2sqlSqlItem.builder().index(index).executableSql("SELECT " + index)
                .carrier(new SqlResult(List.of(new ColumnHeader("n", ColumnType.INTEGER)), data))
                .rowCount(rows).rowsStored(stored).build();
    }

    private List<Nl2sqlSqlItem> apply(Nl2sqlSqlItem... items) {
        Nl2sqlResponse response = Nl2sqlResponse.builder().workflowId("wf-dl")
                .sqls(new ArrayList<>(List.of(items))).build();
        builder.apply(response);
        return response.getSqls();
    }

    @Test
    void storedItemsCarryLinksAndPaths_whetherInlineOrLazy() {
        Nl2sqlSqlItem spilled = Nl2sqlSqlItem.builder().index(0).executableSql("SELECT 0")
                .lazy(true).rowsStored(true).rowCount(50_000).build();

        List<Nl2sqlSqlItem> items = apply(spilled, withRows(1, 10, true));

        assertThat(items.get(0).getResult().ref()).isNotNull();
        assertThat(items.get(0).getResult().downloads().paths())
                .isEqualTo(new Nl2sqlSqlItem.Files("/workflow/wf-dl/sqls/0/rows.csv", "/workflow/wf-dl/sqls/0/rows.xlsx"));
        assertThat(opens(items.get(0).getResult().downloads().links().csv())).contains("wf-dl#0#csv");
        assertThat(opens(items.get(0).getResult().downloads().links().xlsx())).contains("wf-dl#0#xlsx");
        assertThat(items.get(1).getResult().rows()).hasSize(10);
        assertThat(opens(items.get(1).getResult().downloads().links().csv())).contains("wf-dl#1#csv");
    }

    @Test
    void anItemTheSourceCutKeepsItsRowPathButCarriesNoDownloads() {
        Nl2sqlSqlItem cut = Nl2sqlSqlItem.builder().index(0).executableSql("SELECT 0")
                .lazy(true).rowsStored(true).more(true).rowCount(500).build();

        List<Nl2sqlSqlItem> items = apply(cut);

        assertThat(items.get(0).getResult().ref()).isNotNull();
        assertThat(items.get(0).getResult().hasMore()).isTrue();
        assertThat(items.get(0).getResult().downloads()).isNull();
    }

    @Test
    void itemsWhoseRowsWereNotStored_orThatFailed_carryNone() {
        Nl2sqlSqlItem failed = Nl2sqlSqlItem.builder().index(1).executableSql("SELECT x")
                .error(new Nl2sqlSqlItem.Error("compile_failed", "syntax")).build();

        List<Nl2sqlSqlItem> items = apply(withRows(0, 10, false), failed);

        assertThat(items.get(0).getResult().rows()).hasSize(10);
        assertThat(items.get(0).getResult().downloads()).isNull();
        assertThat(items.get(1).getResult()).isNull();
    }
}
