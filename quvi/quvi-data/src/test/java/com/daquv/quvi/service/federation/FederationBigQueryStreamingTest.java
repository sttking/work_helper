package com.daquv.quvi.service.federation;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.fixture.BeanProviders;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.service.sql.FederationRead;
import com.daquv.quvi.service.sql.SqlExecutor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — BigQuery 추출도 <b>한 번의 읽기를 적재와 조회로 갈라 먹인다</b>. 한도를 넘어도
 *          사라지는 것은 적재뿐이고 조회 결과는 성립한다 — 예전엔 이 소스만 tee 가 없어 빈 결과를
 *          저장했다.
 *
 * <p>Purpose: invariant — 넘칠 것이 <b>읽기 전에 확정된</b> 적재는 시작하지 않는다. BigQuery 는
 * 결과 행 수를 iterate 전에 보고하므로, 한도만큼 넣었다 되지우는 대신 적재 sink 를 아예 안 연다
 * (= substrate Connection 도 안 연다). JDBC 커서는 이 판단을 못 하므로 의도된 비대칭이다.
 *
 * <p>(CLAUDE.md `Testing > Test purpose`)
 *
 * Rule: FED-C4, FED-I10, FED-I11.4
 */
@ExtendWith(MockitoExtension.class)
class FederationBigQueryStreamingTest {

    private static final String WORKFLOW = "wf-bq";
    private static final String USER = "user-1";
    private static final String SCAN = "SELECT product_name FROM products";
    private static final int MAX_ROWS = 100;

    @Mock private SqlExecutor sqlExecutor;
    @Mock private FederationSubstrate federationSubstrate;

    private DbSource bigQuery;
    private FederationSliceSink loadSink;

    @BeforeEach
    void setUp() {
        bigQuery = ConnectionFixtures.createConnection(1L, DbType.BIGQUERY);
        loadSink = mock(FederationSliceSink.class);
        lenient().when(federationSubstrate.getSliceMaxRows()).thenReturn(MAX_ROWS);
        lenient().when(federationSubstrate.openSliceSink(anyString(), anyString()))
                .thenReturn(loadSink);
    }

    private FederationQueryExecutor executor() {
        return new FederationQueryExecutor(
                sqlExecutor, federationSubstrate,
                null, null, null, null,
                new LoadLineageRegistry(), BeanProviders.absent(), BeanProviders.absent());
    }

    private static FederationQueryExecutor.Extraction extraction() {
        return new FederationQueryExecutor.Extraction(
                ExecutableSqlFixtures.of(SCAN), "products", null);
    }

    /**
     * BigQuery 읽기 핸들 fake — job 이 끝나 스키마·행 수를 이미 아는 상태를 흉내낸다.
     *
     * @param reportedRows BigQuery 가 보고하는 전체 행 수(iterate 전에 안다)
     * @param actualRows   실제로 흘려보낼 행 수
     */
    private static FederationRead read(long reportedRows, int actualRows) {
        List<ColumnHeader> columns = List.of(new ColumnHeader("product_name", ColumnType.VARCHAR));
        return new FederationRead() {
            @Override
            public List<ColumnHeader> columns() {
                return columns;
            }

            @Override
            public long totalRows() {
                return reportedRows;
            }

            @Override
            public long streamTo(int batchSize, FederationSliceSink sink) {
                try {
                    sink.open(columns);
                    List<Object[]> batch = new ArrayList<>();
                    for (int i = 0; i < actualRows; i++) {
                        batch.add(new Object[]{"p" + i});
                        if (batch.size() >= batchSize) {
                            sink.accept(batch);
                            batch = new ArrayList<>();
                        }
                    }
                    if (!batch.isEmpty()) {
                        sink.accept(batch);
                    }
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                return actualRows;
            }

            // 일반 조회 경로의 흉내 — 받는 쪽이 그만 받겠다고 하면 남은 page 를 받지 않고 BigQuery 가 센 행 수만 넘긴다.
            @Override
            public void drainTo(int batchSize, SqlExecutor.RowBatchHandler handler) {
                try {
                    handler.onHeader(columns);
                    List<Object[]> batch = new ArrayList<>();
                    for (int i = 0; i < actualRows; i++) {
                        batch.add(new Object[]{"p" + i});
                        if (batch.size() >= batchSize) {
                            handler.onBatch(batch);
                            batch = new ArrayList<>();
                            if (!handler.wantsMore()) {
                                handler.onRestSkipped(reportedRows, List.of());
                                return;
                            }
                        }
                    }
                    if (!batch.isEmpty()) {
                        handler.onBatch(batch);
                    }
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }
        };
    }

    /** 조회 갈래 — 흘러온 행을 세기만 한다(durable store 자리). {@code enough} 행을 받으면 그만 받는다(0 이면 끝까지). */
    private static final class CountingView implements SqlExecutor.RowBatchHandler {
        private final List<ColumnHeader> header = new ArrayList<>();
        private final int enough;
        private int rows;
        private long skippedTotal = -1;

        CountingView() {
            this(0);
        }

        CountingView(int enough) {
            this.enough = enough;
        }

        @Override
        public boolean wantsMore() {
            return enough == 0 || rows < enough;
        }

        @Override
        public void onRestSkipped(long total, List<Object[]> lastRows) {
            skippedTotal = total;
        }

        @Override
        public void onHeader(List<ColumnHeader> columns) {
            header.addAll(columns);
        }

        @Override
        public void onBatch(List<Object[]> batch) {
            rows += batch.size();
        }
    }

    @Test
    @DisplayName("한도 이내 — 적재되고, 같은 읽기가 조회 갈래로도 흐른다")
    void withinLimit_loadsAndFeedsViewSink() throws Exception {
        when(sqlExecutor.openBigQueryFederationRead(eq(ExecutableSqlFixtures.of(SCAN)), any(), any())).thenReturn(read(30, 30));
        CountingView view = new CountingView();

        FederationQueryExecutor.LoadedSlice loaded = executor().extractAndLoad(
                WORKFLOW, USER, bigQuery, extraction(), null, view);

        assertThat(loaded.loaded()).isTrue();
        assertThat(loaded.rowCount()).isEqualTo(30);
        verify(loadSink).open(any());
        // 조회 갈래도 같은 30행을 받았다 — 예전엔 이 소스만 빈 결과가 저장됐다.
        assertThat(view.rows).isEqualTo(30);
        assertThat(view.header).extracting(ColumnHeader::name).containsExactly("product_name");
    }

    @Test
    @DisplayName("읽기 전에 초과가 확정되면 적재를 시작조차 안 한다 — 조회 결과는 그대로 성립")
    void knownOverflow_neverOpensLoadSink() {
        // BigQuery 가 보고한 행 수가 이미 한도를 넘는다.
        when(sqlExecutor.openBigQueryFederationRead(eq(ExecutableSqlFixtures.of(SCAN)), any(), any()))
                .thenReturn(read(MAX_ROWS + 500, MAX_ROWS + 500));
        CountingView view = new CountingView();

        FederationQueryExecutor.LoadedSlice loaded = executor().extractAndLoad(
                WORKFLOW, USER, bigQuery, extraction(), null, view);

        assertThat(loaded.loaded()).isFalse();
        assertThat(loaded.rowCount()).isEqualTo(MAX_ROWS + 500);   // 하한이 아니라 실수
        assertThat(loaded.refusalReason()).contains("products");
        // 적재 표를 만들지도, substrate Connection 을 열지도 않았다.
        verify(federationSubstrate, never()).openSliceSink(anyString(), anyString());
        // 그러나 조회는 전량 성립한다 — 사라지는 것은 적재뿐이다.
        assertThat(view.rows).isEqualTo(MAX_ROWS + 500);
    }

    @Test
    @DisplayName("한도 초과가 스트리밍 중에 드러나도 조회는 끝까지 받는다")
    void overflowDuringStream_stillFeedsViewToEnd() {
        // 보고 행 수는 한도 안인데 실제로는 넘게 흘러온다(보고 값이 틀린 경우).
        when(sqlExecutor.openBigQueryFederationRead(eq(ExecutableSqlFixtures.of(SCAN)), any(), any()))
                .thenReturn(read(MAX_ROWS - 1, MAX_ROWS + 250));
        CountingView view = new CountingView();

        FederationQueryExecutor.LoadedSlice loaded = executor().extractAndLoad(
                WORKFLOW, USER, bigQuery, extraction(), null, view);

        assertThat(loaded.loaded()).isFalse();
        assertThat(view.rows).isEqualTo(MAX_ROWS + 250);
        // 사전 판정이 빗나갔으므로 sink 는 열렸고, 거부된 적재는 걷힌다.
        verify(federationSubstrate).dropLoad(WORKFLOW, "products");
    }

    @Test
    @DisplayName("적재를 미리 거부한 추출은 조회 갈래가 그만 받으면 남은 page 를 읽지 않는다 — 일반 조회와 같다")
    void knownOverflow_stopsReadingWhenTheViewHasEnough() {
        when(sqlExecutor.openBigQueryFederationRead(eq(ExecutableSqlFixtures.of(SCAN)), any(), any()))
                .thenReturn(read(1_000_000, 1_000_000));
        CountingView view = new CountingView(1);

        FederationQueryExecutor.LoadedSlice loaded = executor().extractAndLoad(
                WORKFLOW, USER, bigQuery, extraction(), null, view);

        assertThat(loaded.loaded()).isFalse();
        assertThat(loaded.rowCount()).isEqualTo(1_000_000);
        assertThat(view.rows).as("첫 batch 뒤로는 page 를 넘기지 않는다").isLessThan(1_000_000);
        assertThat(view.skippedTotal).isEqualTo(1_000_000);
        verify(federationSubstrate, never()).openSliceSink(anyString(), anyString());
    }
}
