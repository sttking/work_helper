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
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * invariant — a Stream's table and its child tables are swapped as one: when putting a child table in place fails, the
 * tables already swapped go back, so the parent never holds the new rows while a child holds the old ones; no
 * generation is kept and nothing is left beside the targets. A revert swaps the family back as one the same way: when a
 * child table fails, the tables already reverted are swapped again, so the family stays on one generation. Dropping
 * the oldest generation comes after the family is swapped: when it fails, the Stream still ends loaded, and the next
 * run drops that generation.
 * Rule: DP-I15
 * Rule: DP-I3
 * Rule: DP-I12
 */
class PipelineFamilySwapTest {

    private static final List<Column> COLUMNS = List.of(
            Column.of("code", NeutralType.TEXT, 10, null, null, null, null),
            Column.of("amount", NeutralType.DECIMAL, null, 10, 2, null, null),
            Column.of("seq", NeutralType.BIGINT, null, null, null, null, null));
    private static final List<Column> ITEMS = List.of(Column.of("sku", NeutralType.TEXT, 10, null, null, null, null));
    // 자식 테이블의 새 테이블을 제자리로 넣는 이름 바꾸기.
    private static final String CHILD_INTO_PLACE = "\"sales_item_qpn\" RENAME TO \"sales_item\"";
    // 되돌리기가 자식 테이블의 세대를 제자리로 넣는 이름 바꾸기.
    private static final String CHILD_GENERATION_INTO_PLACE = "\"sales_item_qg0\" RENAME TO \"sales_item\"";

    private Connection real;
    private final MemoryRegistry registry = new MemoryRegistry();
    private long runId;

    @BeforeEach
    void open() throws SQLException {
        real = DriverManager.getConnection("jdbc:h2:mem:pfs" + UUID.randomUUID().toString().replace("-", "")
                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE");
    }

    @AfterEach
    void close() throws SQLException {
        real.close();
    }

    @Test
    void aChildThatFailsToSwapPutsTheParentBackToo() throws SQLException {
        load(real, 2, withItems(row("a", "1.00"), "x"));
        Set<String> listedBefore = new HashSet<>(registry.listed);
        int generationsBefore = loader(real).generations("demo", "sales").size();

        assertThatThrownBy(() -> load(failingChildSwap(), 2, withItems(row("b", "2.00"), "y")))
                .isInstanceOf(SQLException.class);

        assertThat(query("SELECT code FROM demo.sales")).containsExactly("a");
        assertThat(query("SELECT code, sku FROM demo.sales_item")).containsExactly("a|x");
        assertThat(loader(real).generations("demo", "sales")).hasSize(generationsBefore);
        assertThat(registry.listed).isEqualTo(listedBefore);
        assertThat(tables()).containsExactlyInAnyOrderElementsOf(names(listedBefore));
    }

    @Test
    void withNoGenerationKeptAFailedChildStillPutsTheParentBack() throws SQLException {
        load(real, 0, withItems(row("a", "1.00"), "x"));

        assertThatThrownBy(() -> load(failingChildSwap(), 0, withItems(row("b", "2.00"), "y")))
                .isInstanceOf(SQLException.class);

        assertThat(query("SELECT code FROM demo.sales")).containsExactly("a");
        assertThat(query("SELECT code, sku FROM demo.sales_item")).containsExactly("a|x");
        assertThat(tables()).containsExactlyInAnyOrder("sales", "sales_item");
    }

    @Test
    void aFirstLoadWhoseChildFailsLeavesNoParentTable() throws SQLException {
        assertThatThrownBy(() -> load(failingChildSwap(), 2, withItems(row("b", "2.00"), "y")))
                .isInstanceOf(SQLException.class);

        assertThat(tables()).isEmpty();
        assertThat(registry.listed).containsExactly("demo");
    }

    @Test
    void aFamilyThatSwapsKeepsOneGenerationOfEachTable() throws SQLException {
        load(real, 2, withItems(row("a", "1.00"), "x"));
        load(real, 2, withItems(row("b", "2.00"), "y"));

        assertThat(query("SELECT code FROM demo.sales")).containsExactly("b");
        assertThat(query("SELECT code, sku FROM demo.sales_item")).containsExactly("b|y");
        assertThat(tables()).containsExactlyInAnyOrder("sales", "sales_item", "sales_qg0", "sales_item_qg0");
    }

    @Test
    void aGenerationThatFailsToDropLeavesTheStreamLoaded() throws SQLException {
        load(real, 1, withItems(row("a", "1.00"), "x"));
        load(real, 1, withItems(row("b", "2.00"), "y"));
        Connection failing = FailingConnection.failing(real,
                sql -> sql.startsWith("DROP TABLE") && sql.contains("\"sales_item_qg0\""), "HY000");

        load(failing, 1, withItems(row("c", "3.00"), "z"));

        assertThat(query("SELECT code FROM demo.sales")).containsExactly("c");
        assertThat(query("SELECT code, sku FROM demo.sales_item")).containsExactly("c|z");
        assertThat(tables()).contains("sales_qg0", "sales_item_qg0");

        load(real, 1, withItems(row("d", "4.00"), "w"));
        assertThat(query("SELECT code FROM demo.sales")).containsExactly("d");
        assertThat(loader(real).generations("demo", "sales")).hasSize(1);
        assertThat(tables()).containsExactlyInAnyOrder("sales", "sales_item", "sales_qg2", "sales_item_qg2");
    }

    @Test
    void aChildThatFailsToRevertPutsTheParentBackToo() throws SQLException {
        load(real, 2, withItems(row("a", "1.00"), "x"));
        load(real, 2, withItems(row("b", "2.00"), "y"));
        Set<String> listedBefore = new HashSet<>(registry.listed);
        Map<String, LocalDateTime> setAsideBefore = new HashMap<>(registry.setAside);
        Connection failing = FailingConnection.failing(real, sql -> sql.contains(CHILD_GENERATION_INTO_PLACE), "HY000");

        assertThatThrownBy(() -> loader(failing).revert("demo", List.of("sales", "sales_item")))
                .isInstanceOf(SQLException.class);

        assertThat(query("SELECT code FROM demo.sales")).containsExactly("b");
        assertThat(query("SELECT code, sku FROM demo.sales_item")).containsExactly("b|y");
        assertThat(registry.listed).isEqualTo(listedBefore);
        assertThat(registry.setAside).isEqualTo(setAsideBefore);
        assertThat(tables()).containsExactlyInAnyOrderElementsOf(names(listedBefore));

        loader(real).revert("demo", List.of("sales", "sales_item"));
        assertThat(query("SELECT code FROM demo.sales")).containsExactly("a");
        assertThat(query("SELECT code, sku FROM demo.sales_item")).containsExactly("a|x");
    }

    private Connection failingChildSwap() {
        return FailingConnection.failing(real, sql -> sql.contains(CHILD_INTO_PLACE), "HY000");
    }

    private PipelineLoader loader(Connection conn) {
        return new PipelineLoader(TargetDialect.POSTGRESQL, conn, registry);
    }

    private void load(Connection conn, int generations, Record... records) throws SQLException {
        PipelineLoader.Plan plan = new PipelineLoader.Plan(SyncMode.FULL_REFRESH_OVERWRITE, "demo", "sales", COLUMNS,
                List.of("code"), null, null, List.of(new PipelineLoader.ChildTable("sales_item", 1, ITEMS)),
                generations);
        loader(conn).load(plan, new PipelineLoader.Context(LocalDate.of(2026, 12, 1), ++runId, null,
                LocalDateTime.now()), List.<List<Record>>of(List.of(records)).iterator(), (n, p) -> { });
    }

    private static Record row(String code, String amount) {
        return new Record(new Object[]{code, new BigDecimal(amount), 1L}, new ArrayList<>());
    }

    private static Record withItems(Record r, String... skus) {
        for (int i = 0; i < skus.length; i++) r.children().add(new ChildRow(0, new int[]{i}, new Object[]{skus[i]}));
        return r;
    }

    private static List<String> names(Set<String> listed) {
        List<String> out = new ArrayList<>();
        for (String n : listed) {
            if (n.startsWith("demo.")) out.add(n.substring(5));
        }
        return out;
    }

    private List<String> tables() throws SQLException {
        return query("SELECT table_name FROM information_schema.tables WHERE table_schema = 'demo'");
    }

    private List<String> query(String sql) throws SQLException {
        List<String> out = new ArrayList<>();
        try (Statement st = real.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            int n = rs.getMetaData().getColumnCount();
            while (rs.next()) {
                StringBuilder sb = new StringBuilder();
                for (int i = 1; i <= n; i++) {
                    if (i > 1) sb.append('|');
                    sb.append(rs.getString(i));
                }
                out.add(sb.toString());
            }
        }
        return out;
    }
}
