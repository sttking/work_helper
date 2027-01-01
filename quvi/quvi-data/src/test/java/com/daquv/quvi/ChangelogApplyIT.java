package com.daquv.quvi;

import com.daquv.quvi.fixture.LiquibaseApply;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.changelog.ChangeSet;
import liquibase.changelog.DatabaseChangeLog;
import liquibase.changelog.visitor.AbstractChangeExecListener;
import liquibase.database.Database;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * Purpose: boundary — quvi Liquibase master changelog ↔ 실제 DBMS dialect 적용 contract.
 *
 * <p>{@link LiquibaseChangelogTest} 는 같은 changelog 를 검증하지만 <b>H2(PostgreSQL 호환 모드)</b>
 * 에서 돈다 — 매 빌드에 도는 싸고 빠른 SQL 문법 게이트다. 그러나 H2 는 실제 DBMS 가 아니고,
 * {@code dbms="postgresql"} 로 게이트된 changeset 은 H2 의 dbms id({@code h2}) 불일치로 <b>통째 skip</b>
 * 되어 정작 dialect 전용 SQL 이 한 번도 실행되지 않는다. 이 IT 는 docker-compose 가 같은 네트워크에
 * 띄운 <b>실제 DBMS 컨테이너</b>({@code DB_URL} env 로 주입)에 changelog 를 적용해 그 공백을 메운다.
 * dialect 전환 = compose 의 db 서비스(이미지/드라이버)만 교체.
 *
 * <p>quvi-data 는 자기 changelog 와 {@code quvi_*} 스키마를 소유하므로 changelog 는 self-contained
 * (빈 DB 에서 전 테이블 생성) — 별도 선행 스키마가 필요 없다.
 *
 * <p>의도된 비대칭(LiquibaseChangelogTest 와 동일): v1.0.x 의 {@code failOnError="false"} changeset
 * 은 이미 배포돼 수정 불가 — Liquibase 의 native failOnError 처리에 위임한다(에러 시 throw 하지 않음).
 *
 * <p>실행: {@code script/db_validation/test_liquibase.sh} (docker compose). DB 가 없으면(=DB_URL 미설정) skip —
 * 일반 빌드/IDE 에서 우발 실행되지 않는다. Testcontainers 가 아니라 compose 네트워크 내부 연결이라
 * host docker 소켓 마운트가 필요 없다.
 *
 * Rule: DL-I2, DL-I5, MDV-A7, MDV-A8, MDV-C1, MDV-C2, MDV-I1, MDV-I2, MDV-I7
 */
@Tag("liquibase")
@EnabledIfEnvironmentVariable(named = "DB_URL", matches = ".+")
class ChangelogApplyIT {

    private static final String CHANGELOG = "db/changelog/db.changelog-master.xml";

    private static final String DB_URL = System.getenv("DB_URL");
    private static final String REFERENCE_DB_URL = System.getenv("REFERENCE_DB_URL");
    private static final String DB_USER = envOrDefault("DB_USER", "testuser");
    private static final String DB_PASS = envOrDefault("DB_PASS", "testpw");

    @Test
    void freshApply_succeeds_andIsIdempotent() throws Exception {
        // 1차 적용 — 빈 DBMS 에 전체 changelog (H2 가 skip 하던 dbms 게이트 블록까지 실제 실행)
        assertThatCode(this::applyChangelog)
                .as("빈 %s 에 전체 changelog 적용은 예외 없이 끝나야 한다", DB_URL)
                .doesNotThrowAnyException();

        // 2차 — 멱등성: 미실행 changeset 0 이어야 한다
        // listUnrunChangeSets 는 runAlways 를 이미 돌았어도 늘 미실행으로 준다 — 그것은 아래 재적용으로 본다
        assertThat(pendingChangeSets())
                .filteredOn(changeSet -> !changeSet.isAlwaysRun())
                .as("재적용 시 미실행 changeset 이 남으면 안 된다 (멱등성)")
                .isEmpty();

        assertThat(changeSetsExecutedByReapply())
                .as("재적용은 아무 changeset 도 실행하지 않아야 한다 (runAlways 는 precondition 이 막는다)")
                .isEmpty();
    }

    /**
     * 켜진(기본 contexts = FK on) FK 의 delete-rule 은 전부 NO ACTION 이어야 한다.
     *
     * <p>참조무결성·cascade 는 app(Java)이 단일 소유한다. FK 를 끄는 배포와 동작을 일치시키려면, FK 가 켜진 배포에서도 DB 는
     * 삭제 actor 가 아닌 검증 tripwire 여야 한다 — 즉 {@code CASCADE}·{@code SET NULL}·{@code RESTRICT} 등
     * NO ACTION 이 아닌 delete rule 이 하나도 없어야 한다.
     * {@link LiquibaseChangelogTest} 의 "FK changeset 은 with-fk context" property 를 <b>실제 DBMS 의
     * 적용 결과</b>로 끌어올린 boundary 잠금이다(전 changelog replay 후 카탈로그 검사).
     */
    @Test
    void everyForeignKeyIsNoAction_afterReplay() throws Exception {
        applyChangelog();
        try (Connection conn = connect()) {
            // Oracle 엔 NO ACTION 과 다른 RESTRICT 가 없고, ojdbc getImportedKeys 는
            // decode(delete_rule, 'CASCADE', 0, 'SET NULL', 2, 1) 이라 NO ACTION FK 가 1(RESTRICT)로 온다.
            // 그대로 세면 FK on Oracle leg 는 배포 결함 없이도 늘 red 라 진짜 CASCADE·SET NULL 과 구별되지 않는다
            boolean restrictMeansNoAction = conn.getMetaData().getDatabaseProductName()
                    .toLowerCase(Locale.ROOT).contains("oracle");
            List<String> offenders = new ArrayList<>();
            foreignKeys(conn).forEach((name, deleteRule) -> {
                boolean noAction = deleteRule == DatabaseMetaData.importedKeyNoAction
                        || (restrictMeansNoAction && deleteRule == DatabaseMetaData.importedKeyRestrict);
                if (!noAction) {
                    offenders.add(name);
                }
            });
            assertThat(offenders)
                    .as("켜진 FK 의 delete-rule 은 NO ACTION 이어야 한다 "
                            + "(cascade actor 는 app 단독). NO ACTION 이 아닌 FK 잔존: %s", offenders)
                    .isEmpty();
        }
    }

    /**
     * FK 를 끄는 배포(LIQUIBASE_CONTEXTS=no-fk)에서는 실 DBMS 에 FK 제약이
     * 하나도 생기지 않아야 한다.
     *
     * <p>{@link LiquibaseChangelogTest} 의 H2 "no-fk 적용 시 FK 0" 단언을 <b>실제 DBMS 의 적용 결과</b>
     * 로 끌어올린 boundary 잠금이다. FK-absent 는 FK 를 끄는 배포가
     * 실제로 타는 load-bearing 구성이므로, 그 스키마가 깨끗이 적용됨을 standing off-leg
     * ({@code test_liquibase.sh LQIT_FK=both})이 매 검증마다 돌린다. no-fk leg 에서만 활성.
     */
    @Test
    @EnabledIfEnvironmentVariable(named = "LIQUIBASE_CONTEXTS", matches = "no-fk")
    void noFkContext_appliesZeroForeignKeys_onRealDbms() throws Exception {
        applyChangelog();
        try (Connection conn = connect()) {
            Set<String> fks = foreignKeys(conn).keySet();
            assertThat(fks)
                    .as("LIQUIBASE_CONTEXTS=no-fk 적용 시 FK 제약은 0 개여야 한다 "
                            + "(모든 FK 가 with-fk context). 잔존 FK: %s", fks)
                    .isEmpty();
        }
    }

    /**
     * FK 를 켠 replay(빈 contexts)에서는 실 DBMS 에 FK 제약이 실제로 생겨야 한다 — no-fk leg 의 "FK 0" 과 짝을 이뤄
     * 토글의 양방향을 잠근다. 이게 없으면 토글이 두 leg 모두 FK 를 지워도 NO ACTION 검사는 빈 목록으로 통과한다.
     */
    @Test
    @DisabledIfEnvironmentVariable(named = "LIQUIBASE_CONTEXTS", matches = ".+")
    // baseline leg 는 FK 를 changelog 가 아니라 사이드카로 싣고 사이드카는 선택이라, FK 0 이 결함이 아닐 수 있다
    @DisabledIfEnvironmentVariable(named = "LIQUIBASE_CHANGELOG_TABLE", matches = ".+")
    void fkPresentReplay_createsForeignKeys_onRealDbms() throws Exception {
        applyChangelog();
        try (Connection conn = connect()) {
            assertThat(foreignKeys(conn))
                    .as("빈 contexts 로 replay 하면 with-fk FK changeset 이 적용돼 FK 제약이 1 개 이상 있어야 한다")
                    .isNotEmpty();
        }
    }

    /**
     * baseline 경로(스냅샷 시딩 + 뒤 changeset)로 만든 스키마는 같은 checkout 의 changelog 를 같은 dialect 의 빈 DB 에
     * replay 한 스키마와 같아야 한다 — 다르면 snapshot drift 다.
     *
     * <p>{@code changelog_inserts} 가 전 changeset 을 RAN 으로 찍으므로 "미실행 changeset 0" 만으로는 스냅샷이
     * changelog 와 어긋나도(컬럼·테이블·index 누락이나 잉여) PASS 가 된다. baseline 러너가 replay 용 빈 DB 를
     * {@code REFERENCE_DB_URL} 로 줄 때만 활성.
     */
    @Test
    @EnabledIfEnvironmentVariable(named = "REFERENCE_DB_URL", matches = ".+")
    void baselineSchema_matchesFreshReplay() throws Exception {
        applyChangelog(DB_URL);
        applyChangelog(REFERENCE_DB_URL);
        Set<String> seeded;
        Set<String> replayed;
        try (Connection conn = connect(DB_URL)) {
            seeded = schemaShape(conn);
        }
        try (Connection conn = connect(REFERENCE_DB_URL)) {
            replayed = schemaShape(conn);
        }
        Set<String> onlyInBaseline = new TreeSet<>(seeded);
        onlyInBaseline.removeAll(replayed);
        Set<String> onlyInReplay = new TreeSet<>(replayed);
        onlyInReplay.removeAll(seeded);
        assertThat(onlyInBaseline.isEmpty() && onlyInReplay.isEmpty())
                .as("snapshot drift: baseline 에만 %s / replay 에만 %s", onlyInBaseline, onlyInReplay)
                .isTrue();
    }

    /**
     * v3.0 → v3.1 Trace 이식 SQL(00~90)은 PostgreSQL 한 곳에서만 만들어졌다 — 표준 SQL 이라는 주장을 실제 엔진마다
     * 같은 행 수와 같은 검증 결과로 잠근다. 소유자 없는 text 는 건너뛰고, 두 번째 실행은 아무것도 더하지 않는다.
     */
    @Test
    void v30TraceTransfer_runsOnThisDialect() throws Exception {
        applyChangelog();
        Path dir = Path.of("..", "script", "migrate_v30_to_v31");
        try (Connection conn = connect()) {
            boolean mssql = conn.getMetaData().getDatabaseProductName().toLowerCase(Locale.ROOT).contains("microsoft");
            Path create = mssql ? dir.resolve("mssql/00_create_staging.sql") : dir.resolve("00_create_staging.sql");
            Path verify = mssql ? dir.resolve("mssql/20_verify_trace.sql") : dir.resolve("20_verify_trace.sql");
            runScript(conn, dir.resolve("90_drop_staging.sql"), true);
            deleteV30Rows(conn);
            runScript(conn, create, false);
            try {
                stageV30Rows(conn);
                List<Long> before = runScript(conn, verify, false);
                assertThat(before.subList(0, 6)).as("전 점검: 앞 여섯 줄은 1,0,0,0,0,0").containsExactly(1L, 0L, 0L, 0L, 0L, 0L);

                runScript(conn, dir.resolve("10_transfer_trace.sql"), false);
                assertThat(countV30Rows(conn)).as("1차 실행 뒤 행 수").containsExactly(2L, 2L, 1L, 1L, 4L);
                runScript(conn, dir.resolve("10_transfer_trace.sql"), false);
                assertThat(countV30Rows(conn)).as("2차 실행은 아무것도 더하지 않는다").containsExactly(2L, 2L, 1L, 1L, 4L);

                List<Long> after = runScript(conn, verify, false);
                // 뒤 일곱 줄 — 못 옮긴 행 다섯 줄은 0, 주인 없는 text 는 정보 줄(1), Universe 없는 turn 은 0
                assertThat(after.subList(6, after.size())).as("후 점검")
                        .containsExactly(0L, 0L, 0L, 0L, 0L, 1L, 0L);
            } finally {
                runScript(conn, dir.resolve("90_drop_staging.sql"), true);
                deleteV30Rows(conn);
            }
        }
    }

    private static final String V30_PREFIX = "v30it-";

    private static void deleteV30Rows(Connection conn) throws Exception {
        try (Statement st = conn.createStatement()) {
            st.executeUpdate("DELETE FROM quvi_text_store WHERE entity_id LIKE '" + V30_PREFIX + "%'");
            st.executeUpdate("DELETE FROM quvi_generation WHERE id LIKE '" + V30_PREFIX + "%'");
            st.executeUpdate("DELETE FROM quvi_node WHERE node_id LIKE '" + V30_PREFIX + "%'");
            st.executeUpdate("DELETE FROM quvi_workflow WHERE workflow_id LIKE '" + V30_PREFIX + "%'");
            st.executeUpdate("DELETE FROM quvi_session WHERE session_id LIKE '" + V30_PREFIX + "%'");
        }
    }

    private static void stageV30Rows(Connection conn) throws Exception {
        Timestamp t = Timestamp.valueOf(LocalDateTime.of(2026, 1, 2, 3, 4, 5));
        try (Statement st = conn.createStatement()) {
            st.executeUpdate("INSERT INTO stg_v30_universe (universe_id) VALUES (7)");
        }
        for (String s : List.of("s1", "s2")) {
            exec(conn, "INSERT INTO stg_v30_session (session_id, user_id, session_start, session_status) VALUES (?, ?, ?, ?)",
                    V30_PREFIX + s, "u1", t, "active");
        }
        for (String w : List.of("w1", "w2")) {
            exec(conn, "INSERT INTO stg_v30_workflow (workflow_id, workflow_start, workflow_status, user_id, session_id, workflow_type)"
                    + " VALUES (?, ?, ?, ?, ?, ?)", V30_PREFIX + w, t, "completed", "u1", V30_PREFIX + "s1", "chat");
        }
        exec(conn, "INSERT INTO stg_v30_node (node_id, workflow_id, node_name, node_status, node_start) VALUES (?, ?, ?, ?, ?)",
                V30_PREFIX + "n1", V30_PREFIX + "w1", "plan", "completed", t);
        exec(conn, "INSERT INTO stg_v30_generation (id, generation_start, model, token_usage, node_id) VALUES (?, ?, ?, ?, ?)",
                V30_PREFIX + "g1", t, "m", "{}", V30_PREFIX + "n1");
        String text = "INSERT INTO stg_v30_text_store (entity_type, entity_id, field_name, seq, content) VALUES (?, ?, ?, ?, ?)";
        exec(conn, text, "SESSION", V30_PREFIX + "s1", "f", 0, "a");
        exec(conn, text, "WORKFLOW", V30_PREFIX + "w1", "f", 0, "a");
        exec(conn, text, "NODE", V30_PREFIX + "n1", "f", 0, "a");
        exec(conn, text, "GENERATION", V30_PREFIX + "g1", "f", 0, "a");
        exec(conn, text, "NODE", V30_PREFIX + "gone", "f", 0, "a");   // 주인 없는 text — 일부러 안 옮긴다
    }

    private static void exec(Connection conn, String sql, Object... args) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) {
                ps.setObject(i + 1, args[i]);
            }
            ps.executeUpdate();
        }
    }

    /** session, workflow, node, generation, text 순서 — 이 테스트가 넣은 접두어의 행만 센다. */
    private static List<Long> countV30Rows(Connection conn) throws Exception {
        List<Long> counts = new ArrayList<>();
        String like = " LIKE '" + V30_PREFIX + "%'";
        for (String q : List.of(
                "SELECT COUNT(*) FROM quvi_session WHERE session_id" + like,
                "SELECT COUNT(*) FROM quvi_workflow WHERE workflow_id" + like + " AND universe_id = 7",
                "SELECT COUNT(*) FROM quvi_node WHERE node_id" + like,
                "SELECT COUNT(*) FROM quvi_generation WHERE id" + like,
                "SELECT COUNT(*) FROM quvi_text_store WHERE entity_id" + like)) {
            try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(q)) {
                rs.next();
                counts.add(rs.getLong(1));
            }
        }
        return counts;
    }

    /**
     * 파일의 문장을 하나씩 돌리고, 조회 문장의 첫 값을 차례로 모아 돌려준다.
     *
     * @param tolerateMissing true 면 문장 실패를 무시한다 — 지울 표가 아직 없는 90 번용
     */
    private static List<Long> runScript(Connection conn, Path file, boolean tolerateMissing) throws Exception {
        StringBuilder body = new StringBuilder();
        for (String line : Files.readAllLines(file)) {
            if (!line.trim().startsWith("--")) {
                body.append(line).append('\n');
            }
        }
        List<Long> firstValues = new ArrayList<>();
        for (String sql : body.toString().split(";")) {
            if (sql.isBlank()) {
                continue;
            }
            try (Statement st = conn.createStatement()) {
                if (st.execute(sql)) {
                    try (ResultSet rs = st.getResultSet()) {
                        rs.next();
                        firstValues.add(rs.getLong(1));
                    }
                }
            } catch (SQLException e) {
                if (!tolerateMissing) {
                    throw e;
                }
            }
        }
        return firstValues;
    }

    // --- helpers ---------------------------------------------------------------

    private static String envOrDefault(String name, String fallback) {
        String v = System.getenv(name);
        return (v == null || v.isBlank()) ? fallback : v;
    }

    /**
     * replay 러너가 FK 토글을 타도록 {@code LIQUIBASE_CONTEXTS} env 를 Liquibase
     * contexts 로 전달한다. 미설정/빈 값이면 빈 Contexts(=전 changeset 실행 = FK on, 하위호환).
     * {@code no-fk} 면 with-fk 로 태깅된 FK changeset 이 통째 skip 되어 FK 없는 스키마가 적용된다
     * (FK 를 끄는 배포 모사).
     */
    private Contexts contexts() {
        String ctx = System.getenv("LIQUIBASE_CONTEXTS");
        return (ctx == null || ctx.isBlank()) ? new Contexts() : new Contexts(ctx.trim());
    }

    // information_schema 는 Oracle 에 없다 — JDBC 메타데이터면 드라이버가 벤더 카탈로그를 대신 읽는다
    private static Map<String, Short> foreignKeys(Connection conn) throws Exception {
        DatabaseMetaData meta = conn.getMetaData();
        Map<String, Short> deleteRuleByFk = new TreeMap<>();
        try (ResultSet tables = meta.getTables(conn.getCatalog(), conn.getSchema(), "%", new String[]{"TABLE"})) {
            while (tables.next()) {
                try (ResultSet fk = meta.getImportedKeys(conn.getCatalog(), conn.getSchema(), tables.getString("TABLE_NAME"))) {
                    while (fk.next()) {
                        deleteRuleByFk.put(fk.getString("FK_NAME"), fk.getShort("DELETE_RULE"));
                    }
                }
            }
        }
        return deleteRuleByFk;
    }

    /**
     * 비교용 스키마 지문 — 테이블·컬럼(타입·크기·null·default)·PK·index·FK 를 한 줄씩. Liquibase 추적 테이블은 뺀다:
     * 스냅샷은 {@code quvi_databasechangelog*} 를 싣고 Liquibase 는 lock 테이블을 기본 이름으로 만들어, 두 경로의 이름이
     * 원래 다르다.
     */
    private static Set<String> schemaShape(Connection conn) throws Exception {
        DatabaseMetaData meta = conn.getMetaData();
        String catalog = conn.getCatalog();
        String schema = conn.getSchema();
        Set<String> shape = new TreeSet<>();
        List<String> tableNames = new ArrayList<>();
        try (ResultSet tables = meta.getTables(catalog, schema, "%", new String[]{"TABLE"})) {
            while (tables.next()) {
                String name = tables.getString("TABLE_NAME");
                if (!name.toLowerCase(Locale.ROOT).contains("databasechangelog")) {
                    tableNames.add(name);
                }
            }
        }
        for (String t : tableNames) {
            shape.add("table " + t);
            try (ResultSet c = meta.getColumns(catalog, schema, t, "%")) {
                while (c.next()) {
                    shape.add("column " + t + "." + c.getString("COLUMN_NAME") + " " + c.getString("TYPE_NAME")
                            + "(" + c.getInt("COLUMN_SIZE") + "," + c.getInt("DECIMAL_DIGITS") + ")"
                            + " nullable=" + c.getString("IS_NULLABLE") + " default=" + c.getString("COLUMN_DEF"));
                }
            }
            Map<String, String> pk = new TreeMap<>();
            try (ResultSet k = meta.getPrimaryKeys(catalog, schema, t)) {
                while (k.next()) {
                    pk.merge(k.getString("PK_NAME"), k.getShort("KEY_SEQ") + ":" + k.getString("COLUMN_NAME"), (a, b) -> a + "," + b);
                }
            }
            pk.forEach((name, cols) -> shape.add("pk " + t + "." + name + " (" + sortedCsv(cols) + ")"));
            Map<String, String> idx = new TreeMap<>();
            try (ResultSet i = meta.getIndexInfo(catalog, schema, t, false, false)) {
                while (i.next()) {
                    String name = i.getString("INDEX_NAME");
                    if (name == null) {
                        continue;   // tableIndexStatistic 행
                    }
                    String key = name + " unique=" + !i.getBoolean("NON_UNIQUE") + " where=" + i.getString("FILTER_CONDITION");
                    idx.merge(key, i.getShort("ORDINAL_POSITION") + ":" + i.getString("COLUMN_NAME"), (a, b) -> a + "," + b);
                }
            }
            idx.forEach((key, cols) -> shape.add("index " + t + "." + key + " (" + sortedCsv(cols) + ")"));
            Map<String, String> fks = new TreeMap<>();
            try (ResultSet f = meta.getImportedKeys(catalog, schema, t)) {
                while (f.next()) {
                    String key = f.getString("FK_NAME") + " -> " + f.getString("PKTABLE_NAME") + " delete=" + f.getShort("DELETE_RULE");
                    fks.merge(key, f.getShort("KEY_SEQ") + ":" + f.getString("FKCOLUMN_NAME") + "=" + f.getString("PKCOLUMN_NAME"),
                            (a, b) -> a + "," + b);
                }
            }
            fks.forEach((key, cols) -> shape.add("fk " + t + "." + key + " (" + sortedCsv(cols) + ")"));
        }
        return shape;
    }

    // 메타데이터 행 순서는 드라이버 몫이라 위치 접두어("1:col")로 정렬해 키 순서를 고정한다
    private static String sortedCsv(String csv) {
        return String.join(",", new TreeSet<>(List.of(csv.split(","))));
    }

    private Connection connect() throws Exception {
        return connect(DB_URL);
    }

    private static Connection connect(String url) throws Exception {
        return DriverManager.getConnection(url, DB_USER, DB_PASS);
    }

    /**
     * Liquibase Database 객체 생성. {@code LIQUIBASE_CHANGELOG_TABLE} env 가 있으면 그 테이블명을 쓴다.
     *
     * <p>replay(빈 DB)는 env 미설정 → Liquibase 기본 테이블({@code databasechangelog})로 추적.
     * baseline 은 스냅샷·changelog_inserts 가 quvi 실제 운영 테이블({@code quvi_databasechangelog})에
     * RAN 을 마킹하므로, 그 테이블명을 env 로 주입해야 Liquibase 가 "이미 적용됨"을 인식해 skip 한다.
     */
    private Database openDatabase(Connection conn) throws Exception {
        Database database = DatabaseFactory.getInstance()
                .findCorrectDatabaseImplementation(new JdbcConnection(conn));
        String table = System.getenv("LIQUIBASE_CHANGELOG_TABLE");
        if (table != null && !table.isBlank()) {
            database.setDatabaseChangeLogTableName(table.trim());
        }
        return database;
    }

    private void applyChangelog() throws Exception {
        applyChangelog(DB_URL);
    }

    /** Liquibase.close() 가 Database→JDBC connection 까지 닫으므로, 호출마다 fresh connection 을 연다. */
    private void applyChangelog(String url) throws Exception {
        LiquibaseApply.serialized(() -> {
            try (Connection conn = connect(url)) {
                Database database = openDatabase(conn);
                try (Liquibase liquibase = new Liquibase(CHANGELOG, new ClassLoaderResourceAccessor(), database)) {
                    liquibase.update(contexts(), new LabelExpression());
                }
            }
        });
    }

    private List<String> changeSetsExecutedByReapply() throws Exception {
        List<String> executed = new ArrayList<>();
        LiquibaseApply.serialized(() -> {
            try (Connection conn = connect()) {
                Database database = openDatabase(conn);
                try (Liquibase liquibase = new Liquibase(CHANGELOG, new ClassLoaderResourceAccessor(), database)) {
                    liquibase.setChangeExecListener(new AbstractChangeExecListener() {
                        @Override
                        public void ran(ChangeSet changeSet, DatabaseChangeLog changeLog, Database db, ChangeSet.ExecType execType) {
                            // precondition 이 막은 changeset 도 MARK_RAN 으로 여기 온다
                            if (execType != ChangeSet.ExecType.MARK_RAN) {
                                executed.add(changeSet.getId() + " " + execType);
                            }
                        }
                    });
                    liquibase.update(contexts(), new LabelExpression());
                }
            }
        });
        return executed;
    }

    private List<ChangeSet> pendingChangeSets() throws Exception {
        return LiquibaseApply.serialized(() -> {
            try (Connection conn = connect()) {
                Database database = openDatabase(conn);
                try (Liquibase liquibase = new Liquibase(CHANGELOG, new ClassLoaderResourceAccessor(), database)) {
                    return liquibase.listUnrunChangeSets(contexts(), new LabelExpression());
                }
            }
        });
    }
}
