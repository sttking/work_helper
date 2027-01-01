package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.service.pipeline.RecordTransformer.ChildRow;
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
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * invariant — 어느 Sync Mode 든 같은 레코드를 두 번 실어도 한 번 실은 테이블과 같고, 실패한 적재는 대상을 실행 전 그대로 둔다(곁의
 * 새 테이블도 남기지 않는다). 목록에 없는(QUVI 가 만들지 않은) 테이블에는 쓰지 않는다. 만든 것은 지울 때까지 목록에 있고, 스키마는
 * 비었을 때만 지운다. 자식 테이블은 부모 행과 함께 바뀐다.
 * Rule: DP-I3
 * Rule: DP-I2
 * Rule: DP-I4
 * Rule: DP-I15
 */
class PipelineReloadInvariantTest {

    private static final List<Column> COLUMNS = List.of(
            Column.of("code", NeutralType.TEXT, 10, null, null, null, null),
            Column.of("amount", NeutralType.DECIMAL, null, 10, 2, null, null),
            Column.of("seq", NeutralType.BIGINT, null, null, null, null, null));
    private static final LocalDate DAY1 = LocalDate.of(2026, 12, 1);
    private static final LocalDate DAY2 = LocalDate.of(2026, 12, 2);
    private static final DateTimeFormatter SECONDS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private Connection conn;
    private final MemoryRegistry registry = new MemoryRegistry();
    private PipelineLoader loader;
    private long runId;

    @BeforeEach
    void open() throws SQLException {
        conn = DriverManager.getConnection("jdbc:h2:mem:pl" + UUID.randomUUID().toString().replace("-", "")
                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE");
        loader = new PipelineLoader(TargetDialect.POSTGRESQL, conn, registry);
    }

    @AfterEach
    void close() throws SQLException {
        conn.close();
    }

    @Test
    void overwriteLoadedTwiceLeavesTheSameTable() throws SQLException {
        load(SyncMode.FULL_REFRESH_OVERWRITE, DAY1, rows("a", "1.50", "b", "2.00"));
        List<String> once = table();
        load(SyncMode.FULL_REFRESH_OVERWRITE, DAY1, rows("a", "1.50", "b", "2.00"));

        assertThat(table()).isEqualTo(once).containsExactly("a|1.50", "b|2.00");
        assertThat(registry.listed).contains("demo", "demo.sales").noneMatch(n -> n.endsWith("_qpn"));
    }

    @Test
    void overwriteFailingHalfwayLeavesThePreviousTableAndNoNewOne() throws SQLException {
        load(SyncMode.FULL_REFRESH_OVERWRITE, DAY1, rows("a", "1.50"));

        assertThatThrownBy(() -> load(SyncMode.FULL_REFRESH_OVERWRITE, DAY1, failingAfterFirstPage(rows("x", "9.00"))))
                .isInstanceOf(PipelineRunFailure.class);

        assertThat(table()).containsExactly("a|1.50");
        assertThat(loader.exists("demo", "sales" + PipelineLoader.FRESH_SUFFIX)).isFalse();
    }

    @Test
    void aRunAfterASwapCutBetweenItsRenamesPutsThePreviousTableBack() throws SQLException {
        load(SyncMode.FULL_REFRESH_OVERWRITE, DAY1, rows("a", "1.50"));
        cutBetweenRenames();

        assertThatThrownBy(() -> load(SyncMode.FULL_REFRESH_OVERWRITE, DAY1, failingAfterFirstPage(rows("x", "9.00"))))
                .isInstanceOf(PipelineRunFailure.class);

        assertThat(table()).containsExactly("a|1.50");
        assertThat(loader.exists("demo", "sales" + PipelineLoader.GENERATION_SUFFIX + 0)).isFalse();
        assertThat(loader.exists("demo", "sales" + PipelineLoader.FRESH_SUFFIX)).isFalse();
        assertThat(registry.listed).containsExactlyInAnyOrder("demo", "demo.sales");
    }

    @Test
    void aDedupAfterASwapCutBetweenItsRenamesKeepsThePreviousRows() throws SQLException {
        load(SyncMode.INCREMENTAL_DEDUP, DAY1, rows("a", "1.50"));
        cutBetweenRenames();

        load(SyncMode.INCREMENTAL_DEDUP, DAY2, rows("b", "2.00"));

        assertThat(table()).containsExactly("a|1.50", "b|2.00");
    }

    @Test
    void appendReplacesOnlyTheRunsDateAndTwiceIsOnce() throws SQLException {
        load(SyncMode.FULL_REFRESH_APPEND, DAY1, rows("a", "1.00"));
        load(SyncMode.FULL_REFRESH_APPEND, DAY2, rows("a", "2.00"));
        load(SyncMode.FULL_REFRESH_APPEND, DAY2, rows("a", "3.00"));
        List<String> once = dated();
        load(SyncMode.FULL_REFRESH_APPEND, DAY2, rows("a", "3.00"));

        assertThat(dated()).isEqualTo(once).containsExactly("2026-12-01|a|1.00", "2026-12-02|a|3.00");
    }

    @Test
    void incrementalAppendReplayedLeavesTheSameTable() throws SQLException {
        long first = load(SyncMode.INCREMENTAL_APPEND, DAY1, null, rows("a", "1.00", "b", "2.00"));
        load(SyncMode.INCREMENTAL_APPEND, DAY2, null, rows("c", "3.00"));
        List<String> once = table();

        load(SyncMode.INCREMENTAL_APPEND, DAY1, first, rows("a", "1.00", "b", "2.00"));

        assertThat(table()).isEqualTo(once).containsExactly("a|1.00", "b|2.00", "c|3.00");
    }

    @Test
    void dedupReplacesRowsWithTheSameKeyKeepsTheRestAndTwiceIsOnce() throws SQLException {
        load(SyncMode.INCREMENTAL_DEDUP, DAY1, rows("a", "1.00", "b", "2.00"));
        // 같은 key 의 레코드 중 cursor 가 가장 큰 것이 남는다 — 받은 차례가 앞이어도.
        load(SyncMode.INCREMENTAL_DEDUP, DAY2, page(row("b", "3.00", 1), row("c", "5.00", 9), row("c", "4.00", 2)));
        List<String> once = table();
        load(SyncMode.INCREMENTAL_DEDUP, DAY2, page(row("b", "3.00", 1), row("c", "5.00", 9), row("c", "4.00", 2)));

        assertThat(table()).isEqualTo(once).containsExactly("a|1.00", "b|3.00", "c|5.00");
    }

    @Test
    void dedupFailingHalfwayLeavesTheTarget() throws SQLException {
        load(SyncMode.INCREMENTAL_DEDUP, DAY1, rows("a", "1.00"));

        assertThatThrownBy(() -> load(SyncMode.INCREMENTAL_DEDUP, DAY2, failingAfterFirstPage(rows("a", "7.00"))))
                .isInstanceOf(PipelineRunFailure.class);

        assertThat(table()).containsExactly("a|1.00");
    }

    @Test
    void historyKeepsOneRowPerVersionAndTwiceIsOnce() throws SQLException {
        loadHistory(LocalDateTime.of(2026, 12, 1, 2, 0), rows("a", "1.00", "b", "2.00"));
        loadHistory(LocalDateTime.of(2026, 12, 2, 2, 0), rows("a", "1.00", "b", "3.00"));
        List<String> once = versions();
        loadHistory(LocalDateTime.of(2026, 12, 3, 2, 0), rows("a", "1.00", "b", "3.00"));

        assertThat(versions()).isEqualTo(once).containsExactly(
                "a|1.00|2026-12-01 02:00:00|null",
                "b|2.00|2026-12-01 02:00:00|2026-12-02 02:00:00",
                "b|3.00|2026-12-02 02:00:00|null");
    }

    @Test
    void historyVersionsAChangeToAndFromNull() throws SQLException {
        loadHistory(LocalDateTime.of(2026, 12, 1, 2, 0), rows("a", "1.00", "b", null));
        loadHistory(LocalDateTime.of(2026, 12, 2, 2, 0), rows("a", null, "b", "2.00"));

        assertThat(versions()).containsExactly(
                "a|1.00|2026-12-01 02:00:00|2026-12-02 02:00:00",
                "a|null|2026-12-02 02:00:00|null",
                "b|null|2026-12-01 02:00:00|2026-12-02 02:00:00",
                "b|2.00|2026-12-02 02:00:00|null");
    }

    @Test
    void historyWithoutACursorClosesTheKeysNotFetched() throws SQLException {
        loadHistory(LocalDateTime.of(2026, 12, 1, 2, 0), rows("a", "1.00", "b", "2.00"));
        loadHistory(LocalDateTime.of(2026, 12, 2, 2, 0), rows("a", "1.00"));

        assertThat(versions()).containsExactly(
                "a|1.00|2026-12-01 02:00:00|null",
                "b|2.00|2026-12-01 02:00:00|2026-12-02 02:00:00");
    }

    @Test
    void childRowsAreReplacedWithTheirParent() throws SQLException {
        List<Column> items = List.of(Column.of("sku", NeutralType.TEXT, 10, null, null, null, null));
        PipelineLoader.Plan plan = new PipelineLoader.Plan(SyncMode.INCREMENTAL_DEDUP, "demo", "sales", COLUMNS,
                List.of("code"), "seq", null, List.of(new PipelineLoader.ChildTable("sales_item", 1, items)), 0);
        loader.load(plan, ctx(DAY1, null), List.of(List.of(
                withItems(row("a", "1.00", 1), "x", "y"), withItems(row("b", "2.00", 1), "z"))).iterator(), noCheck());
        List<String> loadedTwice = null;
        for (int i = 0; i < 2; i++) {
            loader.load(plan, ctx(DAY2, null), List.of(List.of(withItems(row("a", "1.50", 2), "w"))).iterator(),
                    noCheck());
            if (loadedTwice == null) loadedTwice = items();
        }

        assertThat(items()).isEqualTo(loadedTwice).containsExactly("a|0|w", "b|0|z");
    }

    @Test
    void aTableQuviDidNotCreateIsNotWritten() throws SQLException {
        try (Statement st = conn.createStatement()) {
            st.execute("CREATE SCHEMA demo");
            st.execute("CREATE TABLE demo.sales (code VARCHAR(10), amount DECIMAL(10,2), seq BIGINT)");
            st.execute("INSERT INTO demo.sales VALUES ('mine', 1.00, 1)");
        }

        assertThatThrownBy(() -> load(SyncMode.FULL_REFRESH_OVERWRITE, DAY1, rows("a", "1.50")))
                .isInstanceOf(PipelineRunFailure.class)
                .hasMessageContaining("QUVI 가 만든 것이 아니라");

        assertThat(table()).containsExactly("mine|1.00");
    }

    @Test
    void aSchemaIsDroppedOnlyWhenItHoldsNothing() throws SQLException {
        load(SyncMode.FULL_REFRESH_OVERWRITE, DAY1, rows("a", "1.50"));

        assertThatThrownBy(() -> loader.dropSchema("demo")).isInstanceOf(PipelineRunFailure.class);
        assertThat(registry.listed).contains("demo", "demo.sales");

        for (String t : List.copyOf(registry.listed)) {
            if (t.startsWith("demo.")) loader.dropTable("demo", t.substring(5));
        }
        loader.dropSchema("demo");
        assertThat(registry.listed).isEmpty();
        assertThat(loader.exists("demo", "sales")).isFalse();
    }

    private void load(SyncMode mode, LocalDate day, Iterator<List<Record>> pages) throws SQLException {
        load(mode, day, null, pages);
    }

    // 바꿔 끼우기가 대상을 세대 이름으로 비킨 뒤(아직 비켜 둔 시각을 적기 전), 새 테이블을 넣기 전에 끊긴 상태를 만든다.
    private void cutBetweenRenames() throws SQLException {
        String generation = "sales" + PipelineLoader.GENERATION_SUFFIX + 0;
        registry.listed.add("demo.sales" + PipelineLoader.FRESH_SUFFIX);
        registry.listed.add("demo." + generation);
        try (Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE demo.sales" + PipelineLoader.FRESH_SUFFIX
                    + " (code VARCHAR(10), amount DECIMAL(10,2), seq BIGINT)");
            st.execute("INSERT INTO demo.sales" + PipelineLoader.FRESH_SUFFIX + " VALUES ('n', 5.00, 0)");
            st.execute("ALTER TABLE demo.sales RENAME TO " + generation);
        }
    }

    private long load(SyncMode mode, LocalDate day, Long replayOf, Iterator<List<Record>> pages) throws SQLException {
        long id = ++runId;
        loader.load(new PipelineLoader.Plan(mode, "demo", "sales", COLUMNS, List.of("code"), "seq", "load_date",
                List.of(), 1), new PipelineLoader.Context(day, id, replayOf, LocalDateTime.now()), pages, noCheck());
        return id;
    }

    private void loadHistory(LocalDateTime at, Iterator<List<Record>> pages) throws SQLException {
        loader.load(new PipelineLoader.Plan(SyncMode.HISTORY, "demo", "sales", COLUMNS, List.of("code"), null, null,
                List.of(), 1), new PipelineLoader.Context(at.toLocalDate(), ++runId, null, at), pages, noCheck());
    }

    private PipelineLoader.Context ctx(LocalDate day, Long replayOf) {
        return new PipelineLoader.Context(day, ++runId, replayOf, LocalDateTime.now());
    }

    private static PipelineLoader.BeforeSwap noCheck() {
        return (n, p) -> { };
    }

    private static Record row(String code, String amount, long seq) {
        return new Record(new Object[]{code, amount == null ? null : new BigDecimal(amount), seq}, new ArrayList<>());
    }

    private static Record withItems(Record r, String... skus) {
        for (int i = 0; i < skus.length; i++) r.children().add(new ChildRow(0, new int[]{i}, new Object[]{skus[i]}));
        return r;
    }

    private static Iterator<List<Record>> page(Record... records) {
        return List.<List<Record>>of(List.of(records)).iterator();
    }

    private static Iterator<List<Record>> rows(String... codeAmount) {
        List<Record> page = new ArrayList<>();
        for (int i = 0; i < codeAmount.length; i += 2) page.add(row(codeAmount[i], codeAmount[i + 1], i));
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

    private List<String> table() throws SQLException {
        return query("SELECT code, amount FROM demo.sales ORDER BY code");
    }

    private List<String> dated() throws SQLException {
        return query("SELECT load_date, code, amount FROM demo.sales ORDER BY load_date, code");
    }

    private List<String> versions() throws SQLException {
        return query("SELECT code, amount, valid_from, valid_to FROM demo.sales ORDER BY code, valid_from");
    }

    private List<String> items() throws SQLException {
        return query("SELECT code, quvi_pos1, sku FROM demo.sales_item ORDER BY code, quvi_pos1");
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
                    sb.append(v instanceof BigDecimal d ? d.toPlainString()
                            : v instanceof Timestamp t ? t.toLocalDateTime().format(SECONDS) : String.valueOf(v));
                }
                out.add(sb.toString());
            }
        }
        return out;
    }
}
