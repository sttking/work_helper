package com.daquv.quvi.service.sql;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.google.cloud.bigquery.Field;
import com.google.cloud.bigquery.FieldValue;
import com.google.cloud.bigquery.FieldValueList;
import com.google.cloud.bigquery.LegacySQLTypeName;
import com.google.cloud.bigquery.Schema;
import com.google.cloud.bigquery.TableResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-10-19 미리보기: 첫 page 만 남기는 채팅 결과(1,662만 행)의 행 수를 세려고 BigQuery 결과
 *          page 를 끝까지 받아 85분이 걸렸다. 받는 쪽이 더 받지 않겠다고 하면 BigQuery 가 이미 센 전체 행 수와
 *          결과의 마지막 행만 받고 멈추며, 마지막 행을 못 읽으면 끝까지 흘린다는 것을 잠근다.
 */
class BigQueryStreamStopsWhenCountedTest {

    private static final Field FIELD = Field.of("n", LegacySQLTypeName.INTEGER);
    private static final long TOTAL = 1_000_000;
    private static final int TAIL = 3;

    @Test
    @DisplayName("더 받지 않겠다고 하면 남은 행을 받지 않고 전체 행 수와 마지막 행만 받는다")
    void stopsAndHandsOverTheCountAndTheLastRows() throws Exception {
        AtomicInteger consumed = new AtomicInteger();
        Handler handler = new Handler(20);

        BigQueryService.drainAll(result(consumed), 10, handler,
                (start, size) -> start == TOTAL - TAIL && size == TAIL ? rows(TOTAL - TAIL, TAIL) : null);

        assertThat(consumed.get()).isEqualTo(20);
        assertThat(handler.received).isEqualTo(20);
        assertThat(handler.skippedTotal).isEqualTo(TOTAL);
        assertThat(handler.lastRows).extracting(r -> r[0]).containsExactly(TOTAL - 3, TOTAL - 2, TOTAL - 1);
    }

    @Test
    @DisplayName("마지막 행을 읽지 못하면 멈추지 않고 끝까지 흘린다")
    void readsToTheEndWhenTheLastRowsAreUnavailable() throws Exception {
        AtomicInteger consumed = new AtomicInteger();
        Handler handler = new Handler(20);

        BigQueryService.drainAll(result(consumed, 50), 10, handler, (start, size) -> null);

        assertThat(consumed.get()).isEqualTo(50);
        assertThat(handler.received).isEqualTo(50);
        assertThat(handler.skippedTotal).isNull();
    }

    /** 앞 {@code wanted} 행까지 받고 그 뒤로는 더 받지 않겠다고 하는 받는 쪽. */
    private static final class Handler implements SqlExecutor.RowBatchHandler {
        private final int wanted;
        int received;
        Long skippedTotal;
        List<Object[]> lastRows;

        Handler(int wanted) {
            this.wanted = wanted;
        }

        @Override
        public void onHeader(List<ColumnHeader> columns) {
        }

        @Override
        public void onBatch(List<Object[]> batch) {
            received += batch.size();
        }

        @Override
        public boolean wantsMore() {
            return received < wanted;
        }

        @Override
        public int tailRows() {
            return TAIL;
        }

        @Override
        public void onRestSkipped(long totalRows, List<Object[]> rows) {
            skippedTotal = totalRows;
            lastRows = rows;
        }
    }

    private static TableResult result(AtomicInteger consumed) {
        return result(consumed, TOTAL);
    }

    // page 를 받는 만큼 세는 lazy 결과 — 실제 BigQuery 결과 page fetch 의 축소판.
    private static TableResult result(AtomicInteger consumed, long total) {
        Iterable<FieldValueList> rows = () -> new Iterator<>() {
            @Override
            public boolean hasNext() {
                return consumed.get() < total;
            }

            @Override
            public FieldValueList next() {
                return row(consumed.getAndIncrement());
            }
        };
        TableResult tableResult = mock(TableResult.class);
        when(tableResult.getSchema()).thenReturn(Schema.of(FIELD));
        when(tableResult.getTotalRows()).thenReturn(total);
        when(tableResult.iterateAll()).thenReturn(rows);
        return tableResult;
    }

    private static List<FieldValueList> rows(long from, int size) {
        List<FieldValueList> out = new ArrayList<>();
        for (long n = from; n < from + size; n++) {
            out.add(row(n));
        }
        return out;
    }

    private static FieldValueList row(long n) {
        return FieldValueList.of(List.of(FieldValue.of(FieldValue.Attribute.PRIMITIVE, String.valueOf(n))), FIELD);
    }
}
