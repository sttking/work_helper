package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.service.pipeline.RecordTransformer.Record;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * invariant — 사람이 이어받은(adopt) 테이블은 바꿔 끼우지 않고 그 자리에서 싣는다: 같은 테이블이 남아 그 칸 type·index·주석·
 * 그 위의 view·정의에 없는 칸이 그대로이고, 세대를 남기지 않는다. 적재가 실패하거나 행 수 검사에 걸리면 한 트랜잭션이 되돌려 행이
 * 실행 전 그대로다. 테이블의 칸 type 이 받지 않는 값은 데이터베이스의 사유를 실은 실패가 된다. 정의의 칸이 테이블에 없으면 stop 은
 * 실패하고 widen 은 더하며, Sync Mode 가 붙이는 칸은 늘 더한다. 표시가 없으면 QUVI 가 만들지 않은 같은 이름의 테이블에는 여전히
 * 쓰지 않는다. history 는 들어온 값을 테이블의 칸이 담는 대로 견줘, 테이블이 정의보다 적은 자릿수를 담아도 같은 레코드를 다시
 * 실으면 아무 행도 닫거나 열지 않는다.
 * Rule: DP-I3
 * Rule: DP-I24
 * Rule: DP-A4
 * Rule: DP-I2
 */
class PipelineAdoptedTableLoadsInPlaceTest {

    private static final List<Column> COLUMNS = List.of(
            Column.of("code", NeutralType.TEXT, 10, null, null, null, null),
            Column.of("amount", NeutralType.DECIMAL, null, 10, 2, null, null),
            Column.of("seq", NeutralType.BIGINT, null, null, null, null, null));
    private static final LocalDate DAY1 = LocalDate.of(2026, 12, 1);
    private static final LocalDate DAY2 = LocalDate.of(2026, 12, 2);

    private Connection conn;
    private final MemoryRegistry registry = new MemoryRegistry();
    private PipelineLoader loader;
    private long runId;

    @BeforeEach
    void open() throws SQLException {
        conn = DriverManager.getConnection("jdbc:h2:mem:pa" + UUID.randomUUID().toString().replace("-", "")
                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE");
        loader = new PipelineLoader(TargetDialect.POSTGRESQL, conn, registry);
        // 다른 적재 도구가 채워 오던 테이블 — 정의보다 넓은 code, 정의에 없는 note, index·주석·view 가 붙어 있다.
        exec("CREATE SCHEMA demo");
        exec("CREATE TABLE demo.sales (code VARCHAR(40), amount DECIMAL(10,2), seq BIGINT, note VARCHAR(20) DEFAULT 'kept')");
        exec("CREATE INDEX demo_sales_code ON demo.sales (code)");
        exec("COMMENT ON TABLE demo.sales IS 'owned by the old loader'");
        exec("CREATE VIEW demo.sales_view AS SELECT code, amount FROM demo.sales");
        exec("INSERT INTO demo.sales (code, amount, seq, note) VALUES ('old', 9.00, 1, 'theirs')");
    }

    @AfterEach
    void close() throws SQLException {
        conn.close();
    }

    @Test
    void anAdoptedOverwriteKeepsTheSameTableAndEverythingOnIt() throws SQLException {
        load(SyncMode.FULL_REFRESH_OVERWRITE, rows("a", "1.50", "b", "2.00"));

        assertThat(query("SELECT code, amount, note FROM demo.sales ORDER BY code"))
                .containsExactly("a|1.50|kept", "b|2.00|kept");
        assertThat(query("SELECT code FROM demo.sales_view ORDER BY code")).containsExactly("a", "b");
        assertThat(query("SELECT character_maximum_length FROM information_schema.columns WHERE table_schema = 'demo'"
                + " AND table_name = 'sales' AND column_name = 'code'")).containsExactly("40");
        assertThat(query("SELECT index_name FROM information_schema.indexes WHERE table_schema = 'demo'"
                + " AND table_name = 'sales' AND index_name = 'demo_sales_code'")).hasSize(1);
        assertThat(query("SELECT remarks FROM information_schema.tables WHERE table_schema = 'demo'"
                + " AND table_name = 'sales'")).containsExactly("owned by the old loader");
        assertThat(registry.listed).contains("demo.sales").noneMatch(PipelineLoader::loadName);
        assertThat(loader.exists("demo", "sales" + PipelineLoader.GENERATION_SUFFIX + 0)).isFalse();
    }

    @Test
    void anAdoptedLoadThatFailsHalfwayLeavesTheRowsAsTheyWere() throws SQLException {
        assertThatThrownBy(() -> load(SyncMode.FULL_REFRESH_OVERWRITE, failingAfterFirstPage(rows("x", "7.00"))))
                .isInstanceOf(PipelineRunFailure.class);

        assertThat(query("SELECT code, amount, note FROM demo.sales")).containsExactly("old|9.00|theirs");
        assertThat(loader.exists("demo", "sales" + PipelineLoader.FRESH_SUFFIX)).isFalse();
    }

    @Test
    void aRowCountDropCaughtBeforeTheCommitLeavesTheRows() throws SQLException {
        PipelineLoader.BeforeSwap tooFew = (newRows, previous) -> {
            throw new PipelineRunFailure("rows " + newRows + " < " + previous);
        };

        assertThatThrownBy(() -> loader.load(plan(SyncMode.FULL_REFRESH_OVERWRITE, false), ctx(DAY1, null),
                rows("a", "1.00", "b", "2.00"), tooFew)).isInstanceOf(PipelineRunFailure.class);

        assertThat(query("SELECT code FROM demo.sales")).containsExactly("old");
    }

    @Test
    void aValueTheTableRefusesFailsWithTheDatabasesReasonAndLeavesTheRows() throws SQLException {
        // code 는 테이블의 VARCHAR(40) 이다 — 정의의 길이가 아니라 테이블의 type 이 받을지를 정한다.
        assertThatThrownBy(() -> load(SyncMode.FULL_REFRESH_OVERWRITE, rows("a", "1.00", "x".repeat(41), "2.00")))
                .isInstanceOf(PipelineRunFailure.class)
                .hasMessageContaining("\"demo\".\"sales\"")
                .hasMessageContaining("Value too long");

        assertThat(query("SELECT code, amount, note FROM demo.sales")).containsExactly("old|9.00|theirs");
    }

    @Test
    void anAdoptedDedupReplacesKeyedRowsInPlaceAndTwiceIsOnce() throws SQLException {
        load(SyncMode.INCREMENTAL_DEDUP, rows("old", "1.00", "b", "2.00"));
        List<String> once = query("SELECT code, amount, note FROM demo.sales ORDER BY code");
        load(SyncMode.INCREMENTAL_DEDUP, rows("old", "1.00", "b", "2.00"));

        assertThat(query("SELECT code, amount, note FROM demo.sales ORDER BY code")).isEqualTo(once)
                .containsExactly("b|2.00|kept", "old|1.00|kept");
    }

    @Test
    void anAdoptedAppendAddsItsRunColumnUnderAnyPolicyAndAReplayIsOnce() throws SQLException {
        long first = load(SyncMode.INCREMENTAL_APPEND, null, rows("a", "1.00"));
        load(SyncMode.INCREMENTAL_APPEND, first, rows("a", "1.00"));

        assertThat(query("SELECT code, quvi_run_id FROM demo.sales ORDER BY code"))
                .containsExactly("a|" + first, "old|null");
    }

    @Test
    void aMappedColumnTheTableLacksFailsUnderStopAndIsAddedUnderWiden() throws SQLException {
        List<Column> withRegion = new ArrayList<>(COLUMNS);
        withRegion.add(Column.of("region", NeutralType.TEXT, 10, null, null, null, null));
        PipelineLoader.Plan stop = new PipelineLoader.Plan(SyncMode.FULL_REFRESH_OVERWRITE, "demo", "sales", withRegion,
                List.of("code"), "seq", null, List.of(), 1, true, false);

        assertThatThrownBy(() -> loader.load(stop, ctx(DAY1, null), page(new Object[]{"a", new BigDecimal("1.00"), 1L,
                "kr"}), noCheck())).isInstanceOf(PipelineRunFailure.class).hasMessageContaining("region");
        assertThat(query("SELECT code FROM demo.sales")).containsExactly("old");

        PipelineLoader.Plan widen = new PipelineLoader.Plan(SyncMode.FULL_REFRESH_OVERWRITE, "demo", "sales", withRegion,
                List.of("code"), "seq", null, List.of(), 1, true, true);
        loader.load(widen, ctx(DAY1, null), page(new Object[]{"a", new BigDecimal("1.00"), 1L, "kr"}), noCheck());
        assertThat(query("SELECT code, region, note FROM demo.sales")).containsExactly("a|kr|kept");
    }

    @Test
    void anAdoptedHistoryThatKeepsFewerDigitsOpensNothingForTheSameRecords() throws SQLException {
        adoptNarrowHistoryTable();

        loadHistory(new PipelineLoader.QuarantinedKeys(), rows("a", "1.25", "b", "2.00"));
        loadHistory(new PipelineLoader.QuarantinedKeys(), rows("a", "1.25", "b", "2.00"));
        assertThat(query("SELECT code, amount, valid_to FROM demo.hist ORDER BY code"))
                .containsExactly("a|1.3|null", "b|2.0|null");

        loadHistory(new PipelineLoader.QuarantinedKeys(), rows("a", "1.45", "b", "2.00"));
        assertThat(query("SELECT code, amount FROM demo.hist WHERE valid_to IS NULL ORDER BY code"))
                .containsExactly("a|1.5", "b|2.0");
        assertThat(query("SELECT code, amount FROM demo.hist WHERE valid_to IS NOT NULL")).containsExactly("a|1.3");
        assertThat(registry.listed).noneMatch(PipelineLoader::loadName);
    }

    @Test
    void anAdoptedHistoryKeepsTheOpenRowOfAQuarantinedKeyAndClosesAKeyNotFetched() throws SQLException {
        adoptNarrowHistoryTable();
        loadHistory(new PipelineLoader.QuarantinedKeys(), rows("a", "1.25", "b", "2.00", "c", "3.00"));

        PipelineLoader.QuarantinedKeys quarantined = new PipelineLoader.QuarantinedKeys();
        quarantined.add(new Object[]{"b", null, null});
        loadHistory(quarantined, rows("a", "1.25"));

        assertThat(query("SELECT code, amount FROM demo.hist WHERE valid_to IS NULL ORDER BY code"))
                .containsExactly("a|1.3", "b|2.0");
        assertThat(query("SELECT code FROM demo.hist WHERE valid_to IS NOT NULL")).containsExactly("c");
    }

    // 정의는 DECIMAL(10,2) 인데 테이블은 소수 한 자리만 담는다.
    private void adoptNarrowHistoryTable() throws SQLException {
        exec("CREATE TABLE demo.hist (code VARCHAR(40) NOT NULL, amount NUMERIC(10,1) NOT NULL, seq BIGINT NOT NULL)");
    }

    private void loadHistory(PipelineLoader.QuarantinedKeys quarantined, Iterator<List<Record>> pages)
            throws SQLException {
        PipelineLoader.Plan history = new PipelineLoader.Plan(SyncMode.HISTORY, "demo", "hist", COLUMNS, List.of("code"),
                null, null, List.of(), 0, true, false);
        loader.load(history, new PipelineLoader.Context(DAY1, ++runId, null, DAY1.atStartOfDay().plusDays(runId), false,
                quarantined), pages, noCheck());
    }

    @Test
    void aMissingAdoptedTableIsCreatedAndThenLoadedInPlace() throws SQLException {
        exec("DROP VIEW demo.sales_view");
        exec("DROP TABLE demo.sales");

        load(SyncMode.FULL_REFRESH_OVERWRITE, rows("a", "1.00"));
        load(SyncMode.FULL_REFRESH_OVERWRITE, rows("b", "2.00"));

        assertThat(query("SELECT code FROM demo.sales")).containsExactly("b");
        assertThat(registry.listed).contains("demo.sales");
        assertThat(loader.exists("demo", "sales" + PipelineLoader.GENERATION_SUFFIX + 0)).isFalse();
    }

    @Test
    void theSameTableWithoutTheMarkIsNotWritten() throws SQLException {
        assertThatThrownBy(() -> loader.load(new PipelineLoader.Plan(SyncMode.FULL_REFRESH_OVERWRITE, "demo", "sales",
                COLUMNS, List.of("code"), "seq", null, List.of(), 1), ctx(DAY1, null), rows("a", "1.00"), noCheck()))
                .isInstanceOf(PipelineRunFailure.class).hasMessageContaining("QUVI 가 만든 것이 아니라");

        assertThat(query("SELECT code, note FROM demo.sales")).containsExactly("old|theirs");
    }

    private void load(SyncMode mode, Iterator<List<Record>> pages) throws SQLException {
        load(mode, null, pages);
    }

    private long load(SyncMode mode, Long replayOf, Iterator<List<Record>> pages) throws SQLException {
        long id = ++runId;
        loader.load(plan(mode, false), new PipelineLoader.Context(DAY2, id, replayOf, LocalDateTime.now()), pages,
                noCheck());
        return id;
    }

    private static PipelineLoader.Plan plan(SyncMode mode, boolean widen) {
        return new PipelineLoader.Plan(mode, "demo", "sales", COLUMNS, List.of("code"), "seq", "load_date", List.of(),
                3, true, widen);
    }

    private PipelineLoader.Context ctx(LocalDate day, Long replayOf) {
        return new PipelineLoader.Context(day, ++runId, replayOf, LocalDateTime.now());
    }

    private static PipelineLoader.BeforeSwap noCheck() {
        return (n, p) -> { };
    }

    private static Iterator<List<Record>> page(Object[] values) {
        return List.<List<Record>>of(List.of(new Record(values, new ArrayList<>()))).iterator();
    }

    private static Iterator<List<Record>> rows(String... codeAmount) {
        List<Record> page = new ArrayList<>();
        for (int i = 0; i < codeAmount.length; i += 2) {
            page.add(new Record(new Object[]{codeAmount[i], new BigDecimal(codeAmount[i + 1]), (long) i},
                    new ArrayList<>()));
        }
        return List.<List<Record>>of(page).iterator();
    }

    private static Iterator<List<Record>> failingAfterFirstPage(Iterator<List<Record>> first) {
        return new Iterator<>() {
            int served;

            public boolean hasNext() {
                return served < 2;
            }

            public List<Record> next() {
                if (served++ == 0) return first.next();
                throw new PipelineRunFailure("2쪽을 바꿀 수 없습니다");
            }
        };
    }

    private void exec(String sql) throws SQLException {
        try (Statement st = conn.createStatement()) {
            st.execute(sql);
        }
    }

    private List<String> query(String sql) throws SQLException {
        List<String> out = new ArrayList<>();
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            int n = rs.getMetaData().getColumnCount();
            while (rs.next()) {
                StringBuilder sb = new StringBuilder();
                for (int i = 1; i <= n; i++) {
                    if (i > 1) sb.append('|');
                    Object v = rs.getObject(i);
                    sb.append(v instanceof BigDecimal d ? d.toPlainString() : String.valueOf(v));
                }
                out.add(sb.toString());
            }
        }
        return out;
    }
}
