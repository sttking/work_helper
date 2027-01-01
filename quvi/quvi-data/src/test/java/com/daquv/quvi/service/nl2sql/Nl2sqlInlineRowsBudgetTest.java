package com.daquv.quvi.service.nl2sql;

import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.service.download.DownloadLinkSigner;
import java.time.Clock;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.dto.nl2sql.Nl2sqlResponse;
import com.daquv.quvi.dto.nl2sql.Nl2sqlSqlItem;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 한 응답에 inline 으로 싣는 행의 합은 turn 전체에서 임계 이하다. 마지막 항목부터 앞으로 채우고,
 *          합이 임계를 넘는 항목부터 앞은 전부 lazy(행 경로)다. 이미 저장소에만 있는(spill) 항목도 행 수를 합에 더한다.
 *          유일한 예외는 행을 저장하지 못한 항목 — 행 경로가 답하지 못하므로 inline 으로 남지만, 합에는 더한다.
 *
 * Rule: NR-C17, NR-I5
 */
class Nl2sqlInlineRowsBudgetTest {

    private static final int THRESHOLD = 1000;

    private final Nl2sqlResultRefBuilder builder = builder();

    private static Nl2sqlResultRefBuilder builder() {
        Nl2sqlResultRefBuilder b = new Nl2sqlResultRefBuilder(new DownloadLinkSigner(new byte[32], Clock.systemUTC()), new PublicBaseUrl(""));
        ReflectionTestUtils.setField(b, "thresholdRows", THRESHOLD);
        ReflectionTestUtils.setField(b, "defaultPageSize", THRESHOLD);
        return b;
    }

    private static Nl2sqlSqlItem stored(int index, int rows) {
        List<Object[]> data = new ArrayList<>(rows);
        for (int r = 0; r < rows; r++) {
            data.add(new Object[]{r});
        }
        return Nl2sqlSqlItem.builder().index(index).executableSql("SELECT " + index)
                .carrier(new SqlResult(List.of(new ColumnHeader("n", ColumnType.INTEGER)), data))
                .rowCount(rows).rowsStored(true).build();
    }

    private static Nl2sqlSqlItem spilled(int index, int totalRows) {
        return Nl2sqlSqlItem.builder().index(index).executableSql("SELECT " + index)
                .lazy(true).rowsStored(true).rowCount(totalRows).build();
    }

    private Nl2sqlResponse apply(Nl2sqlSqlItem... items) {
        Nl2sqlResponse response = Nl2sqlResponse.builder().workflowId("wf-budget")
                .sqls(new ArrayList<>(List.of(items))).build();
        builder.apply(response);
        return response;
    }

    private static boolean inline(Nl2sqlSqlItem item) {
        return item.getResult() != null && item.getResult().rows() != null;
    }

    private static boolean lazy(Nl2sqlSqlItem item) {
        return item.getResult() != null && item.getResult().ref() != null;
    }

    @Test
    void lastItemsFillTheBudgetFirst_andEverythingBeforeTheOverflowIsLazy() {
        Nl2sqlResponse r = apply(stored(0, 10), stored(1, 400), stored(2, 300), stored(3, 500));

        List<Nl2sqlSqlItem> items = r.getSqls();
        assertThat(inline(items.get(3))).isTrue();
        assertThat(inline(items.get(2))).isTrue();
        assertThat(lazy(items.get(1))).as("합이 임계를 넘는 항목").isTrue();
        assertThat(lazy(items.get(0))).as("넘은 항목보다 앞은 작아도 lazy").isTrue();
        assertThat(items.get(1).getResult().ref().href()).isEqualTo("/workflow/wf-budget/sqls/1/rows");
        assertThat(items.get(1).getResult().rowCount()).isEqualTo(400);
    }

    @Test
    void aSpilledItemAddsItsRowsToTheSum_soEveryItemBeforeItIsLazy() {
        Nl2sqlResponse r = apply(stored(0, 10), spilled(1, 5_000));

        List<Nl2sqlSqlItem> items = r.getSqls();
        assertThat(lazy(items.get(1))).isTrue();
        assertThat(items.get(1).getResult().rowCount()).isEqualTo(5_000);
        assertThat(lazy(items.get(0))).as("spill 항목에서 합이 임계를 넘었으니 앞은 작아도 lazy").isTrue();
    }

    @Test
    void failedAndRowlessItemsCarryNoResult_andSpendNothing() {
        Nl2sqlSqlItem failed = Nl2sqlSqlItem.builder().index(0).executableSql("SELECT x")
                .error(new Nl2sqlSqlItem.Error("compile_failed", "syntax")).build();
        Nl2sqlSqlItem noRows = Nl2sqlSqlItem.builder().index(1).executableSql("SELECT 1").build();
        Nl2sqlResponse r = apply(stored(0, 10), failed, noRows, stored(3, THRESHOLD - 10));

        List<Nl2sqlSqlItem> items = r.getSqls();
        assertThat(items.get(1).getResult()).isNull();
        assertThat(items.get(2).getResult()).isNull();
        assertThat(inline(items.get(3))).isTrue();
        assertThat(inline(items.get(0))).as("실패·행 없는 항목은 합에 더하지 않는다").isTrue();
    }

    @Test
    void rowsThatWereNeverStoredStayInline_theRowPathCouldNotServeThem() {
        Nl2sqlSqlItem unstored = stored(0, 600);
        unstored.setRowsStored(false);

        Nl2sqlResponse r = apply(unstored, stored(1, 600));

        assertThat(inline(r.getSqls().get(0))).isTrue();
        assertThat(inline(r.getSqls().get(1))).isTrue();
    }

    @Test
    void anUnstoredItemOverTheThresholdStaysInline_butEveryItemBeforeItIsLazy() {
        Nl2sqlSqlItem unstored = stored(1, THRESHOLD + 200);
        unstored.setRowsStored(false);

        Nl2sqlResponse r = apply(stored(0, 10), unstored);

        assertThat(inline(r.getSqls().get(1))).as("행 경로가 답하지 못하므로 inline").isTrue();
        assertThat(lazy(r.getSqls().get(0))).as("합은 그 항목에서 넘었다").isTrue();
    }

    @Test
    void inlineRowSumNeverExceedsTheThreshold_andInlineItemsFollowEveryLazyOne() {
        Random random = new Random(20260927L);
        for (int trial = 0; trial < 300; trial++) {
            int n = 1 + random.nextInt(8);
            Nl2sqlSqlItem[] items = new Nl2sqlSqlItem[n];
            for (int i = 0; i < n; i++) {
                items[i] = random.nextInt(5) == 0 ? spilled(i, 1 + random.nextInt(5000))
                        : stored(i, random.nextInt(700));
            }

            List<Nl2sqlSqlItem> out = apply(items).getSqls();

            int inlineSum = 0;
            int lastLazyStored = -1;
            int firstInline = Integer.MAX_VALUE;
            for (int i = 0; i < out.size(); i++) {
                Nl2sqlSqlItem item = out.get(i);
                assertThat(inline(item) ^ lazy(item)).as("항목마다 inline 이거나 lazy 둘 중 하나").isTrue();
                if (inline(item)) {
                    inlineSum += item.getResult().rows().size();
                    assertThat(item.getResult().rows()).hasSize(item.getRowCount());
                    firstInline = Math.min(firstInline, i);
                } else if (!item.isLazy()) {
                    lastLazyStored = i;
                }
            }
            assertThat(inlineSum).isLessThanOrEqualTo(THRESHOLD);
            int suffixSum = 0;
            for (int i = out.size() - 1; i >= 0; i--) {
                suffixSum += out.get(i).getRowCount();
                if (inline(out.get(i))) {
                    assertThat(suffixSum).as("inline 항목부터 끝까지의 행 합(spill 포함)은 임계 이하").isLessThanOrEqualTo(THRESHOLD);
                }
            }
            assertThat(lastLazyStored).as("임계로 lazy 가 된 항목은 inline 항목보다 앞에만 있다")
                    .isLessThan(firstInline == Integer.MAX_VALUE ? Integer.MAX_VALUE : firstInline);
        }
    }
}
