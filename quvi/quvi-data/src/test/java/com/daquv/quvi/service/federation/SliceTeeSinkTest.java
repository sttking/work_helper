package com.daquv.quvi.service.federation;

import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.fixture.BeanProviders;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.SqlExecutor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 조회와 적재는 별개 동작이라 한 번의 읽기가 두 갈래로 흐른다. 적재 sink 는
 * 한도까지만 받고 조회 sink 는 끝까지 받는다. 한도를 넘어도 조회 쪽 행 수는 하한이 아니라 실수다.
 *
 * <p>그리고 <b>순서가 계약이다</b>. 조회 sink 의 역Code Mapping 은 batch 를 제자리에서 변형하므로
 * (코드값 → 라벨) 적재 sink 를 먼저 먹여야 substrate 에 소스 원본 값이 들어간다. 뒤집히면 조립의
 * 조인 키가 라벨이 되어 조용히 안 맞는다 — 타입도 문법도 맞아 에러가 안 난다.
 *
 * <p>substrate 가 한도 전에 바닥나도(메모리·spill 디스크, 동시 Query Scope 상한) 잃는 것은 적재뿐이다 — 조회는
 * 끝까지 흐르고, 거부는 실패한 tool call 이 아니라 적재 결과의 사유로 돌아오며, 잘린 적재는 남지 않는다.
 *
 * Rule: FED-I2, FED-I10, FED-I11.1
 */
class SliceTeeSinkTest {

    private static final List<ColumnHeader> COLUMNS =
            List.of(new ColumnHeader("dept_code", ColumnType.VARCHAR));

    /** substrate 대역 — accept 시점의 값을 복사해 둔다(실물도 그 자리에서 INSERT 하고 버린다). */
    private static final class RecordingLoadSink implements FederationSliceSink {
        final List<Object> received = new ArrayList<>();
        List<ColumnHeader> columns;

        @Override
        public void open(List<ColumnHeader> cols) {
            this.columns = cols;
        }

        @Override
        public void accept(List<Object[]> batch) {
            for (Object[] row : batch) {
                received.add(row[0]);
            }
        }

        @Override
        public void close() {
        }
    }

    /** 조회 대역 — 실물 역Code Mapping 처럼 batch 를 <b>제자리에서</b> 라벨로 바꾼다. */
    private static final class RelabelingViewSink implements SqlExecutor.RowBatchHandler {
        final List<Object> received = new ArrayList<>();

        @Override
        public void onHeader(List<ColumnHeader> columns) {
        }

        @Override
        public void onBatch(List<Object[]> batch) {
            for (Object[] row : batch) {
                row[0] = "부서:" + row[0];
                received.add(row[0]);
            }
        }
    }

    private static List<Object[]> batch(String... codes) {
        List<Object[]> rows = new ArrayList<>();
        for (String c : codes) {
            rows.add(new Object[]{c});
        }
        return rows;
    }

    @Test
    @DisplayName("적재본은 소스 원본 값이고 조회 표현은 라벨이다 — 제자리 변형이 substrate 로 새지 않는다")
    void loadGetsRawValuesWhileTheViewGetsLabels() throws Exception {
        RecordingLoadSink load = new RecordingLoadSink();
        RelabelingViewSink view = new RelabelingViewSink();
        FederationQueryExecutor.SliceTeeSink tee =
                new FederationQueryExecutor.SliceTeeSink(load, 0, view);

        tee.open(COLUMNS);
        tee.accept(batch("D01", "D02"));

        assertThat(load.received).containsExactly("D01", "D02");
        assertThat(view.received).containsExactly("부서:D01", "부서:D02");
    }

    @Test
    @DisplayName("한도를 넘으면 적재만 멈추고 조회는 끝까지 흐른다 — 행 수는 하한이 아니라 실수")
    void pastTheBoundOnlyTheLoadStops() throws Exception {
        RecordingLoadSink load = new RecordingLoadSink();
        RelabelingViewSink view = new RelabelingViewSink();
        FederationQueryExecutor.SliceTeeSink tee =
                new FederationQueryExecutor.SliceTeeSink(load, 3, view);

        tee.open(COLUMNS);
        tee.accept(batch("a", "b"));
        tee.accept(batch("c", "d"));   // 여기서 한도(3)를 넘는다 — 이 batch 는 통째로 안 들어간다
        tee.accept(batch("e"));

        assertThat(tee.overflowed()).isTrue();
        assertThat(load.received).containsExactly("a", "b");
        assertThat(tee.total()).isEqualTo(5);
        assertThat(view.received).hasSize(5);
    }

    @Test
    @DisplayName("한도 이하면 전부 적재된다 — tee 가 정상 경로를 자르지 않는다")
    void withinTheBoundEverythingLoads() throws Exception {
        RecordingLoadSink load = new RecordingLoadSink();
        FederationQueryExecutor.SliceTeeSink tee =
                new FederationQueryExecutor.SliceTeeSink(load, 100, null);

        tee.open(COLUMNS);
        tee.accept(batch("a", "b", "c"));

        assertThat(tee.overflowed()).isFalse();
        assertThat(load.received).containsExactly("a", "b", "c");
        assertThat(tee.columns()).isEqualTo(COLUMNS);
    }

    /** 실물 substrate 처럼 몇 batch 받은 뒤 DuckDB 의 용량 소진 문구로 실패한다. */
    private static final class ExhaustingLoadSink implements FederationSliceSink {
        private final int acceptBeforeFailing;
        private final String failure;
        final List<Object> received = new ArrayList<>();

        ExhaustingLoadSink(int acceptBeforeFailing, String failure) {
            this.acceptBeforeFailing = acceptBeforeFailing;
            this.failure = failure;
        }

        @Override
        public void open(List<ColumnHeader> cols) {
        }

        @Override
        public void accept(List<Object[]> batch) throws SQLException {
            if (received.size() >= acceptBeforeFailing) {
                throw new SQLException(failure);
            }
            for (Object[] row : batch) {
                received.add(row[0]);
            }
        }

        @Override
        public void close() {
        }
    }

    private static final String OFFLOAD_FAILED = "TransactionContext Error: Failed to commit: failed to offload"
            + " data block of size 256.0 KiB (768.0 KiB/976.5 KiB used).";

    @Test
    @DisplayName("substrate 가 한도 전에 바닥나면 적재만 멈추고 조회는 끝까지 흐른다")
    void substrateRunningOutStopsOnlyTheLoad() throws Exception {
        ExhaustingLoadSink load = new ExhaustingLoadSink(2, OFFLOAD_FAILED);
        RelabelingViewSink view = new RelabelingViewSink();
        FederationQueryExecutor.SliceTeeSink tee =
                new FederationQueryExecutor.SliceTeeSink(load, 100, view);

        tee.open(COLUMNS);
        tee.accept(batch("a", "b"));
        tee.accept(batch("c", "d"));   // 여기서 substrate 가 바닥난다
        tee.accept(batch("e"));

        assertThat(tee.loadLost()).isNotNull();
        assertThat(tee.overflowed()).isFalse();
        assertThat(load.received).containsExactly("a", "b");
        assertThat(tee.total()).isEqualTo(5);
        assertThat(view.received).hasSize(5);
    }

    @Test
    @DisplayName("용량과 무관한 적재 실패는 삼키지 않는다 — 조회가 성립해도 원인이 가려지면 안 된다")
    void otherLoadFailuresStillFailTheExtraction() throws Exception {
        FederationQueryExecutor.SliceTeeSink tee = new FederationQueryExecutor.SliceTeeSink(
                new ExhaustingLoadSink(0, "Conversion Error: Could not convert string 'x' to INT32"), 100,
                new RelabelingViewSink());

        tee.open(COLUMNS);

        assertThatThrownBy(() -> tee.accept(batch("a"))).isInstanceOf(SQLException.class);
    }

    @Test
    @DisplayName("조회 갈래가 없으면 용량 소진도 그대로 올린다 — 받을 곳 없는 행을 끝까지 읽지 않는다")
    void withoutAViewTheLoadFailureIsTheExtractionFailure() throws Exception {
        FederationQueryExecutor.SliceTeeSink tee = new FederationQueryExecutor.SliceTeeSink(
                new ExhaustingLoadSink(0, OFFLOAD_FAILED), 100, null);

        tee.open(COLUMNS);

        assertThatThrownBy(() -> tee.accept(batch("a"))).isInstanceOf(SQLException.class);
    }

    // ── 실물 substrate ──────────────────────────────────────────────────────────────────────

    private static final String WORKFLOW = "wf-exhaust";
    private static final int SOURCE_BATCHES = 400;
    private static final int SOURCE_BATCH_ROWS = 1000;

    /** 조회 대역 — 받은 행 수만 센다. */
    private static final class CountingView implements SqlExecutor.RowBatchHandler {
        long rows;

        @Override
        public void onHeader(List<ColumnHeader> columns) {
        }

        @Override
        public void onBatch(List<Object[]> batch) {
            rows += batch.size();
        }
    }

    /** 고객 DB 대역 — 넓은 행을 batch 로 흘린다. 실물 커서처럼 sink 가 받은 행 수를 돌려준다. */
    private static SqlExecutor sourceOfWideRows() {
        SqlExecutor sqlExecutor = mock(SqlExecutor.class);
        when(sqlExecutor.executeForFederationStreaming(any(), any(), anyString(), anyString(), anyInt(), any(), any()))
                .thenAnswer(inv -> {
                    FederationSliceSink sink = inv.getArgument(5);
                    sink.open(List.of(new ColumnHeader("id", ColumnType.BIGINT),
                            new ColumnHeader("memo", ColumnType.VARCHAR)));
                    String pad = "x".repeat(200);
                    long n = 0;
                    for (int b = 0; b < SOURCE_BATCHES; b++) {
                        List<Object[]> rows = new ArrayList<>(SOURCE_BATCH_ROWS);
                        for (int i = 0; i < SOURCE_BATCH_ROWS; i++, n++) {
                            rows.add(new Object[]{n, pad + n});
                        }
                        sink.accept(rows);
                    }
                    return n;
                });
        return sqlExecutor;
    }

    private static FederationQueryExecutor executor(SqlExecutor sqlExecutor, FederationSubstrate substrate) {
        return new FederationQueryExecutor(sqlExecutor, substrate, null, null, null, null,
                new LoadLineageRegistry(), BeanProviders.absent(), BeanProviders.absent());
    }

    private static FederationQueryExecutor.Extraction extraction() {
        return new FederationQueryExecutor.Extraction(
                ExecutableSqlFixtures.of("SELECT id, memo FROM orders"), "orders", null);
    }

    @Test
    @DisplayName("실물 DuckDB 의 spill 디스크가 바닥나도 추출은 조회 결과를 내고 적재 거부를 사유로 싣는다")
    void realSubstrateRunningOutOfSpillKeepsTheQuery(@TempDir Path spill) throws Exception {
        FederationSubstrate substrate = new FederationSubstrate(new LoadLineageRegistry(),
                FederationSubstrate.Settings.builder()
                        .duckDbMemoryLimit("8MB").duckDbTempDirectory(spill.toString()).duckDbMaxTempDirectorySize("1MB")
                        .sliceMaxRows(SOURCE_BATCHES * SOURCE_BATCH_ROWS).build());
        try {
            CountingView view = new CountingView();
            DbSource source = ConnectionFixtures.createOracleConnection();

            FederationQueryExecutor.LoadedSlice slice = executor(sourceOfWideRows(), substrate)
                    .extractAndLoad(WORKFLOW, "user-1", source, extraction(), null, view);

            long expected = (long) SOURCE_BATCHES * SOURCE_BATCH_ROWS;
            assertThat(slice.loaded()).isFalse();
            assertThat(slice.rowCount()).isEqualTo(expected);
            assertThat(view.rows).isEqualTo(expected);
            assertThat(slice.refusalReason()).contains("orders");
            // 잘린 적재가 남으면 다음 조립이 그것을 짚는다.
            assertThat(substrate.loadedNames(WORKFLOW)).isEmpty();
            assertThat(substrate.query(WORKFLOW,
                    "SELECT 1 FROM information_schema.tables WHERE table_name = 'orders'").isEmpty()).isTrue();
        } finally {
            substrate.shutdown();
        }
    }

    @Test
    @DisplayName("한도 초과 거부는 agent 가 본 적 없는 적재명이 아니라 추출이 짚은 semantic table 이름으로 말한다")
    void overBudgetRefusalNamesTheSemanticTables() throws Exception {
        FederationSubstrate substrate = new FederationSubstrate(new LoadLineageRegistry(),
                FederationSubstrate.Settings.builder().sliceMaxRows(SOURCE_BATCH_ROWS).build());
        try {
            DbSource source = ConnectionFixtures.createOracleConnection();
            FederationQueryExecutor.Extraction extraction = new FederationQueryExecutor.Extraction(
                    ExecutableSqlFixtures.of("SELECT o.id, c.memo FROM orders o JOIN customers c ON o.cid = c.id"),
                    "federation_orders", "orders", null, null,
                    Map.of("t_ord", "orders", "t_cust", "customers"));

            FederationQueryExecutor.LoadedSlice slice = executor(sourceOfWideRows(), substrate)
                    .extractAndLoad(WORKFLOW, "user-1", source, extraction, null, new CountingView());

            assertThat(slice.loaded()).isFalse();
            assertThat(slice.refusalReason())
                    .contains("orders", "customers", (long) SOURCE_BATCHES * SOURCE_BATCH_ROWS + "행")
                    .doesNotContain("federation_orders");
        } finally {
            substrate.shutdown();
        }
    }

    @Test
    @DisplayName("동시 Query Scope 상한에 걸려도 조회는 성립하고 적재만 거부된다")
    void scopeLimitRefusesOnlyTheLoad() throws Exception {
        FederationSubstrate substrate = new FederationSubstrate(new LoadLineageRegistry(),
                FederationSubstrate.Settings.builder().maxConcurrentScopes(1).build());
        try {
            substrate.materialize("wf-other", "t_busy", new SqlResult(
                    List.of(new ColumnHeader("id", ColumnType.BIGINT)), List.<Object[]>of(new Object[]{1L})));
            CountingView view = new CountingView();
            DbSource source = ConnectionFixtures.createOracleConnection();

            FederationQueryExecutor.LoadedSlice slice = executor(sourceOfWideRows(), substrate)
                    .extractAndLoad(WORKFLOW, "user-1", source, extraction(), null, view);

            assertThat(slice.loaded()).isFalse();
            assertThat(view.rows).isEqualTo((long) SOURCE_BATCHES * SOURCE_BATCH_ROWS);
            assertThat(slice.refusalReason()).contains("orders");
            assertThat(substrate.loadedNames(WORKFLOW)).isEmpty();
        } finally {
            substrate.shutdown();
        }
    }
}
