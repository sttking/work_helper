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
 * Purpose: property — BigQuery 의 행 상한 + offset 읽기는 앞 {@code offset} 행을 건너뛴 뒤 최대 {@code maxRows} 행만
 *          넘기고, 끊겼다는 값은 한도 다음 행이 실제로 있을 때만 참이며 그 행은 넘기지 않는다는 것을 잠근다.
 *          테이블 export 와 paging 이 이 값으로 다음 page 유무를 정한다.
 */
class BigQueryBoundedDrainTest {

    private static final Field FIELD = Field.of("n", LegacySQLTypeName.INTEGER);

    @Test
    @DisplayName("offset 이 결과 행 수보다 크면 헤더만 넘기고 끊기지 않았다고 한다")
    void offsetPastTheEndEmitsOnlyTheHeader() throws Exception {
        AtomicInteger consumed = new AtomicInteger();
        Handler handler = new Handler();

        boolean truncated = BigQueryService.boundedDrain(result(consumed, 3), 5, 10, 2, handler);

        assertThat(truncated).isFalse();
        assertThat(handler.header).extracting(ColumnHeader::name).containsExactly("n");
        assertThat(handler.values()).isEmpty();
    }

    @Test
    @DisplayName("offset 뒤에 정확히 maxRows 행이 남으면 전부 넘기고 끊기지 않았다고 한다")
    void exactlyMaxRowsIsNotTruncated() throws Exception {
        AtomicInteger consumed = new AtomicInteger();
        Handler handler = new Handler();

        boolean truncated = BigQueryService.boundedDrain(result(consumed, 7), 5, 2, 2, handler);

        assertThat(truncated).isFalse();
        assertThat(handler.values()).containsExactly(2L, 3L, 4L, 5L, 6L);
        assertThat(handler.batchSizes).containsExactly(2, 2, 1);
    }

    @Test
    @DisplayName("offset 뒤에 maxRows + 1 행이 있으면 maxRows 행만 넘기고 끊겼다고 하며 그 뒤 page 는 받지 않는다")
    void oneRowPastTheLimitIsTruncatedAndNotEmitted() throws Exception {
        AtomicInteger consumed = new AtomicInteger();
        Handler handler = new Handler();

        boolean truncated = BigQueryService.boundedDrain(result(consumed, Long.MAX_VALUE), 5, 2, 2, handler);

        assertThat(truncated).isTrue();
        assertThat(handler.values()).containsExactly(2L, 3L, 4L, 5L, 6L);
        // offset 2 + 한도 5 + 한도 다음 1행 — 끊긴 걸 안 뒤로는 더 읽지 않는다.
        assertThat(consumed.get()).isEqualTo(8);
    }

    private static final class Handler implements SqlExecutor.RowBatchHandler {
        List<ColumnHeader> header;
        final List<Object[]> rows = new ArrayList<>();
        final List<Integer> batchSizes = new ArrayList<>();

        @Override
        public void onHeader(List<ColumnHeader> columns) {
            header = columns;
        }

        @Override
        public void onBatch(List<Object[]> batch) {
            batchSizes.add(batch.size());
            rows.addAll(batch);
        }

        List<Object> values() {
            return rows.stream().map(r -> r[0]).toList();
        }
    }

    // 소비한 만큼 세는 lazy 결과 — 실제 BigQuery 결과 page fetch 의 축소판.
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
        when(tableResult.iterateAll()).thenReturn(rows);
        return tableResult;
    }

    private static FieldValueList row(long n) {
        return FieldValueList.of(List.of(FieldValue.of(FieldValue.Attribute.PRIMITIVE, String.valueOf(n))), FIELD);
    }
}
