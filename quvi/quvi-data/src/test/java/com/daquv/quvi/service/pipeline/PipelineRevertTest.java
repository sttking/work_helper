package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.service.pipeline.RecordTransformer.Record;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * invariant — 바꿔 끼운 테이블은 세대로 남고, 남는 세대 수는 배포가 정한 수를 넘지 않으며 0 이면 남지 않는다. 되돌리기는 가장 늦은
 * 세대를 대상 자리로 돌려놓고, 비켜 난 테이블이 가장 늦은 세대가 되어 두 번 되돌리면 원래대로다. incremental Stream 도 같다.
 * Rule: DP-I12
 */
class PipelineRevertTest {

    private static final List<Column> COLUMNS = List.of(
            Column.of("code", NeutralType.TEXT, 10, null, null, null, null),
            Column.of("seq", NeutralType.BIGINT, null, null, null, null, null));

    private Connection conn;
    private final MemoryRegistry registry = new MemoryRegistry();
    private PipelineLoader loader;
    private long runId;

    @BeforeEach
    void open() throws SQLException {
        conn = DriverManager.getConnection("jdbc:h2:mem:pr" + UUID.randomUUID().toString().replace("-", "")
                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE");
        loader = new PipelineLoader(TargetDialect.POSTGRESQL, conn, registry);
    }

    @AfterEach
    void close() throws SQLException {
        conn.close();
    }

    @Test
    void revertPutsThePreviousTableBackAndASecondRevertUndoesIt() throws SQLException {
        load(SyncMode.FULL_REFRESH_OVERWRITE, 1, "a");
        load(SyncMode.FULL_REFRESH_OVERWRITE, 1, "b");

        loader.revert("demo", List.of("t"));
        assertThat(codes()).containsExactly("a");

        loader.revert("demo", List.of("t"));
        assertThat(codes()).containsExactly("b");
    }

    @Test
    void anIncrementalStreamRevertsToTheTableBeforeItsLastLoad() throws SQLException {
        load(SyncMode.INCREMENTAL_DEDUP, 2, "a");
        load(SyncMode.INCREMENTAL_DEDUP, 2, "b");

        loader.revert("demo", List.of("t"));

        assertThat(codes()).containsExactly("a");
    }

    @Test
    void generationsAreBoundedByTheDeploymentsNumber() throws SQLException {
        for (String code : List.of("a", "b", "c", "d")) load(SyncMode.FULL_REFRESH_OVERWRITE, 2, code);

        assertThat(loader.generations("demo", "t")).hasSize(2);
        loader.revert("demo", List.of("t"));
        assertThat(codes()).containsExactly("c");
    }

    @Test
    void zeroGenerationsKeepsNoneAndThereIsNothingToRevert() throws SQLException {
        load(SyncMode.FULL_REFRESH_OVERWRITE, 0, "a");
        load(SyncMode.FULL_REFRESH_OVERWRITE, 0, "b");

        assertThat(loader.generations("demo", "t")).isEmpty();
        assertThat(registry.listed).containsExactlyInAnyOrder("demo", "demo.t");
        assertThatThrownBy(() -> loader.revert("demo", List.of("t"))).isInstanceOf(PipelineRunFailure.class);
        assertThat(codes()).containsExactly("b");
    }

    private void load(SyncMode mode, int generations, String code) throws SQLException {
        long id = ++runId;
        List<Record> page = List.of(new Record(new Object[]{code, id}, new ArrayList<>()));
        // 세대의 차례는 비켜 둔 시각이다 — 같은 시각에 둘이 비켜 나지 않게 한다.
        sleepPastClockTick();
        loader.load(new PipelineLoader.Plan(mode, "demo", "t", COLUMNS, List.of("seq"), "seq", null, List.of(),
                        generations), new PipelineLoader.Context(LocalDate.of(2026, 12, 1), id, null, LocalDateTime.now()),
                List.<List<Record>>of(page).iterator(), (n, p) -> { });
    }

    private static void sleepPastClockTick() {
        LocalDateTime start = LocalDateTime.now();
        while (!LocalDateTime.now().isAfter(start)) {
            Thread.onSpinWait();
        }
    }

    private List<String> codes() throws SQLException {
        List<String> out = new ArrayList<>();
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery("SELECT code FROM demo.t ORDER BY code")) {
            while (rs.next()) out.add(rs.getString(1));
        }
        return out;
    }
}
