package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineObjectKind;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.PipelineObject;
import com.daquv.quvi.repository.PipelineObjectRepository;
import com.daquv.quvi.service.pipeline.RecordTransformer.ChildRow;
import com.daquv.quvi.service.pipeline.RecordTransformer.Record;
import com.daquv.quvi.service.sql.JdbcDialectConfig;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: boundary — {@link PipelineLoader} ↔ the real target engines it writes to. What it locks differs per engine
 * and no H2 run can show it: which error a read of a missing table raises (a missing table is missing, a broken
 * connection is not), whether a Stream's load leaves alone a table another Stream loads under a load-form name, and
 * whether a failed child swap puts the parent back on that engine's rename (two renames, MySQL's one-statement
 * RENAME TABLE, ClickHouse's EXCHANGE TABLES).
 *
 * <p>Run: {@code script/integration-test.sh dialect} — legs postgres, maria-11-4 (as MySQL), db2, clickhouse, cubrid.
 * A leg whose host is blank ({@code DIALECT_SKIP_<name>=1}) is skipped.
 */
@Tag("dialect")
class PipelineLoaderSeamIntegrationTest {

    /**
     * @param schema    the target schema the loader writes into — null where the engine's schema is its account
     * @param classifies whether {@link TargetDialect#missingObject} names the engine's missing-table error itself;
     *                   where false the loader falls back to the metadata
     */
    record Leg(String name, String hostKey, String defaultHost, String urlTemplate, String user, String password,
               TargetDialect dialect, String schema, boolean classifies) {

        String host() {
            return System.getenv().getOrDefault(hostKey, System.getProperty("dialect." + name + ".host", defaultHost));
        }

        Connection connect() throws SQLException {
            String url = String.format(urlTemplate, host());
            if (dialect != TargetDialect.CLICKHOUSE) return DriverManager.getConnection(url, user, password);
            // 이 드라이버는 제품이 거는 속성에 따라 쓰기가 되고 안 된다 — 제품이 만드는 속성 그대로 붙는다.
            DbSource source = DbSource.builder().dbType(DbType.CLICKHOUSE).host(host()).port(8123)
                    .databaseName("default").dbUserId(user).dbUserPw(password).build();
            source.applyWrites(true);
            Properties properties = new Properties();
            properties.putAll(JdbcDialectConfig.forConnection(source, 0).getDataSourceProperties());
            properties.setProperty("user", user);
            properties.setProperty("password", password);
            return DriverManager.getConnection(url, properties);
        }

        @Override
        public String toString() {
            return name;
        }
    }

    static Stream<Leg> legs() {
        return Stream.of(
                new Leg("postgres", "DIALECT_POSTGRES_HOST", "postgres", "jdbc:postgresql://%s:5432/testdb",
                        "testuser", "testpw", TargetDialect.POSTGRESQL, "pl_it", true),
                new Leg("maria", "DIALECT_MARIA_HOST", "maria-11-4", "jdbc:mysql://%s:3306/probedb?useSSL=false",
                        "probe", "probe_pw", TargetDialect.MYSQL, "probedb", true),
                new Leg("db2", "DIALECT_DB2_HOST", "db2", "jdbc:db2://%s:50000/probedb", "db2inst1", "probe_pw",
                        TargetDialect.DB2, "pl_it", true),
                new Leg("clickhouse", "DIALECT_CLICKHOUSE_HOST", "clickhouse", "jdbc:clickhouse://%s:8123/default",
                        "probe", "probe_pw", TargetDialect.CLICKHOUSE, "default", true),
                new Leg("cubrid", "DIALECT_CUBRID_HOST", "cubrid", "jdbc:cubrid:%s:33000:probedb:dba::", "dba", "",
                        TargetDialect.CUBRID, null, false));
    }

    private static final List<Column> COLUMNS = List.of(
            Column.of("code", NeutralType.TEXT, 10, null, null, null, null),
            Column.of("seq", NeutralType.BIGINT, null, null, null, null, null));
    private static final List<Column> ITEMS = List.of(Column.of("sku", NeutralType.TEXT, 10, null, null, null, null));

    @ParameterizedTest(name = "{0}")
    @MethodSource("legs")
    void aMissingTableIsMissingAndABrokenConnectionIsNot(Leg leg) throws SQLException {
        assumeServer(leg);
        String table = unique("ex");
        try (Connection c = leg.connect()) {
            PipelineLoader loader = new PipelineLoader(leg.dialect(), c, new MemoryRegistry());
            load(loader, leg, SyncMode.FULL_REFRESH_OVERWRITE, table, List.of(), 0, row("a"));
            try {
                assertThat(loader.exists(leg.schema(), table)).isTrue();
                assertThat(loader.exists(leg.schema(), table + "_x")).isFalse();
                if (leg.classifies()) {
                    SQLException raised = readError(c, leg, table + "_x");
                    assertThat(leg.dialect().missingObject(raised))
                            .as("%s: SQLState %s, code %d", leg.name(), raised.getSQLState(), raised.getErrorCode())
                            .isTrue();
                }
            } finally {
                drop(c, leg, table);
            }
        }
        Connection closed = leg.connect();
        closed.close();
        PipelineLoader broken = new PipelineLoader(leg.dialect(), closed, new MemoryRegistry());
        assertThatThrownBy(() -> broken.exists(leg.schema(), table)).isInstanceOf(SQLException.class);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("legs")
    void aTableAnotherStreamLoadsUnderALoadNameIsLeftAlone(Leg leg) throws SQLException {
        assumeServer(leg);
        String table = unique("ln");
        String other = table + PipelineLoader.FRESH_SUFFIX;
        PipelineObjectRepository repo = memoryRepository();
        try (Connection c = leg.connect()) {
            load(new PipelineLoader(leg.dialect(), c, registry(repo, other)), leg, SyncMode.FULL_REFRESH_OVERWRITE,
                    other, List.of(), 0, row("b"));
            try {
                PipelineLoader mine = new PipelineLoader(leg.dialect(), c, registry(repo, table));
                assertThatThrownBy(() -> load(mine, leg, SyncMode.FULL_REFRESH_OVERWRITE, table, List.of(), 0,
                        row("a"))).isInstanceOf(PipelineRunFailure.class);
                assertThat(codes(c, leg, other)).containsExactly("b");
            } finally {
                drop(c, leg, other);
                drop(c, leg, table);
            }
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("legs")
    void aChildThatFailsToSwapPutsTheParentBack(Leg leg) throws SQLException {
        assumeServer(leg);
        String table = unique("fs");
        String child = table + "_item";
        MemoryRegistry registry = new MemoryRegistry();
        List<PipelineLoader.ChildTable> children = List.of(new PipelineLoader.ChildTable(child, 1, ITEMS));
        try (Connection c = leg.connect()) {
            try {
                load(new PipelineLoader(leg.dialect(), c, registry), leg, SyncMode.FULL_REFRESH_OVERWRITE, table,
                        children, 2, withItem(row("a"), "x"));
                String fresh = leg.dialect().quote(child + PipelineLoader.FRESH_SUFFIX);
                Connection failing = FailingConnection.failing(c, sql -> sql.contains(fresh) && renames(sql), "HY000");

                assertThatThrownBy(() -> load(new PipelineLoader(leg.dialect(), failing, registry), leg,
                        SyncMode.FULL_REFRESH_OVERWRITE, table, children, 2, withItem(row("b"), "y")))
                        .isInstanceOf(SQLException.class);

                assertThat(codes(c, leg, table)).containsExactly("a");
                assertThat(codes(c, leg, child)).containsExactly("a");
            } finally {
                for (String t : List.of(table, child, table + "_qg0", child + "_qg0")) drop(c, leg, t);
            }
        }
    }

    // CUBRID 의 스키마는 사용자다. 그 사용자로 접속해 제 스키마에 싣고, 같은 이름의 테이블을 다른 사용자가 갖고 SELECT 를 내줬을 때
    // 그것을 이 스키마의 것으로 보지 않는다 — 드라이버의 메타데이터는 스키마를 내놓지도 거르지도 않는다(#10196).
    @ParameterizedTest(name = "{0}")
    @MethodSource("legs")
    void aCubridUserSchemaIsFoundAndAnotherUsersTableIsNotItsOwn(Leg leg) throws SQLException {
        assumeTrue(leg.dialect() == TargetDialect.CUBRID, "CUBRID 만 스키마가 사용자다");
        assumeServer(leg);
        String mine = unique("pla");
        String theirs = unique("plb");
        String table = unique("us");
        try (Connection dba = leg.connect()) {
            try {
                for (String u : List.of(mine, theirs)) execute(dba, "CREATE USER " + u + " PASSWORD 'pw'");
                try (Connection other = cubridAs(leg, theirs)) {
                    execute(other, "CREATE TABLE " + table + " (code VARCHAR(10))");
                    execute(other, "INSERT INTO " + table + " VALUES ('z')");
                    execute(other, "GRANT SELECT ON " + table + " TO " + mine);
                }
                try (Connection c = cubridAs(leg, mine)) {
                    PipelineLoader loader = new PipelineLoader(leg.dialect(), c, new MemoryRegistry());
                    assertThat(loader.schemaExists(mine)).isTrue();
                    assertThat(loader.schemaExists(mine + "_x")).isFalse();
                    assertThat(loader.exists(mine, table)).isFalse();
                    assertThat(loader.exists(null, table)).isFalse();

                    loader.load(new PipelineLoader.Plan(SyncMode.FULL_REFRESH_OVERWRITE, mine, table, COLUMNS,
                                    List.of("code"), null, null, List.of(), 0),
                            new PipelineLoader.Context(LocalDate.of(2026, 12, 1), 1L, null, LocalDateTime.now()),
                            List.<List<Record>>of(List.of(row("a"))).iterator(), (n, p) -> { });

                    assertThat(loader.exists(mine, table)).isTrue();
                    assertThat(codes(c, mine, table)).containsExactly("a");
                    assertThat(codes(c, theirs, table)).containsExactly("z");
                }
            } finally {
                for (String u : List.of(mine, theirs)) {
                    try (Statement st = dba.createStatement()) {
                        st.execute("DROP TABLE IF EXISTS " + u + "." + table);
                        st.execute("DROP USER " + u);
                    } catch (SQLException ignored) {
                        // 만들지 못했으면 지울 것도 없다.
                    }
                }
            }
        }
    }

    private static Connection cubridAs(Leg leg, String user) throws SQLException {
        return DriverManager.getConnection(String.format("jdbc:cubrid:%s:33000:probedb:%s:pw:", leg.host(), user));
    }

    private static void execute(Connection c, String sql) throws SQLException {
        try (Statement st = c.createStatement()) {
            st.execute(sql);
        }
    }

    private static List<String> codes(Connection c, String schema, String table) throws SQLException {
        List<String> out = new ArrayList<>();
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT code FROM " + schema + "."
                + table + " ORDER BY 1")) {
            while (rs.next()) out.add(rs.getString(1));
        }
        return out;
    }

    private static boolean renames(String sql) {
        String s = sql.toUpperCase(Locale.ROOT);
        return s.startsWith("RENAME") || s.startsWith("ALTER") || s.startsWith("EXEC") || s.startsWith("EXCHANGE");
    }

    private static void assumeServer(Leg leg) {
        assumeTrue(leg.host() != null && !leg.host().isBlank(), leg.name() + " 호스트가 비어 있다 — DIALECT_SKIP 으로 뺀 leg 다");
    }

    private static String unique(String prefix) {
        return prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }

    private static void load(PipelineLoader loader, Leg leg, SyncMode mode, String table,
                             List<PipelineLoader.ChildTable> children, int generations, Record... records)
            throws SQLException {
        loader.load(new PipelineLoader.Plan(mode, leg.schema(), table, COLUMNS, List.of("code"), null, null, children,
                generations), new PipelineLoader.Context(LocalDate.of(2026, 12, 1), 1L, null, LocalDateTime.now()),
                List.<List<Record>>of(List.of(records)).iterator(), (n, p) -> { });
    }

    private static Record row(String code) {
        return new Record(new Object[]{code, 1L}, new ArrayList<>());
    }

    private static Record withItem(Record r, String sku) {
        r.children().add(new ChildRow(0, new int[]{0}, new Object[]{sku}));
        return r;
    }

    private static SQLException readError(Connection c, Leg leg, String table) {
        try (Statement st = c.createStatement()) {
            st.executeQuery("SELECT 1 FROM " + leg.dialect().qualified(leg.schema(), table) + " WHERE 1 = 0").close();
        } catch (SQLException e) {
            return e;
        }
        throw new AssertionError(table + " 이(가) 있다");
    }

    private static List<String> codes(Connection c, Leg leg, String table) throws SQLException {
        List<String> out = new ArrayList<>();
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT " + leg.dialect().quote("code")
                + " FROM " + leg.dialect().qualified(leg.schema(), table) + " ORDER BY 1")) {
            while (rs.next()) out.add(rs.getString(1));
        }
        return out;
    }

    private static void drop(Connection c, Leg leg, String table) {
        try (Statement st = c.createStatement()) {
            st.execute(leg.dialect().dropTable(leg.dialect().qualified(leg.schema(), table)));
        } catch (SQLException ignored) {
            // 없으면 지울 것도 없다.
        }
    }

    private static PipelineObjectRegistry registry(PipelineObjectRepository repo, String streamTable) {
        return new PipelineObjectRegistry(repo, 1L, 10L, "daily", streamTable);
    }

    private static PipelineObjectRepository memoryRepository() {
        List<PipelineObject> objects = new ArrayList<>();
        long[] nextId = {1};
        PipelineObjectRepository repo = mock(PipelineObjectRepository.class);
        when(repo.findByDbSourceIdAndKind(anyLong(), any())).thenAnswer(inv -> objects.stream()
                .filter(o -> o.getDbSourceId().equals(inv.getArgument(0))
                        && o.getKind() == (PipelineObjectKind) inv.getArgument(1)).toList());
        when(repo.save(any())).thenAnswer(inv -> {
            PipelineObject o = inv.getArgument(0);
            if (o.getPipelineObjectId() == null) {
                o.setPipelineObjectId(nextId[0]++);
                objects.add(o);
            }
            return o;
        });
        doAnswer(inv -> objects.remove((PipelineObject) inv.getArgument(0))).when(repo).delete(any());
        return repo;
    }
}
