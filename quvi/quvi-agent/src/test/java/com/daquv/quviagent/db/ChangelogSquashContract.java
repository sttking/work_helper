package com.daquv.quviagent.db;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.Database;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;

/**
 * 접은 agent 체인과 접기 전 체인(v1.0.0~v1.0.11, 시험 자원 {@code db/before-squash/})이 같은 스키마를 짓는다는 약속 — 표, 열의
 * 순서·형·크기·nullable·기본값, PK, index(UNIQUE 포함), FK, 줄. 접으며 지운 표({@link #DROPPED_TABLES})만 견주지 않는다. 접기 전 체인이
 * 깔린 DB 가 agent 의 기록을 지운 뒤 접은 체인으로 넘어와 아무것도 바뀌지 않고 남는 changeset 도 없다는 것까지 본다. 어느 DBMS 에서 보는지는
 * {@link #freshDatabase()} 가 정한다.
 */
// 실제 DBMS 에서 멈추면 dialect-it 가 한 시간을 먹고 취소돼 어디서 멈췄는지 남지 않는다 — 시험마다 제한을 두면 멈춘 자리의 stack 이 실패에 실린다.
// Oracle 은 changeset 하나에 1초쯤 걸려, 체인을 두 번 적용하는 시험 하나가 멈춤 없이도 10분을 넘긴다.
@Timeout(value = 20, unit = TimeUnit.MINUTES)
abstract class ChangelogSquashContract {

    static final String SQUASHED = "db/squashed-with-quvi.xml";
    private static final String BEFORE_SQUASH = "db/before-squash-with-quvi.xml";
    private static final String TRACKING = "quring_databasechangelog";
    private static final String TRACKING_LOCK = "quring_databasechangeloglock";
    private static final String PREFIX = "quring_";
    // 쓰는 코드가 없어 접으며 지운 표 — 접기 전 체인만 만든다.
    static final List<String> DROPPED_TABLES = List.of("quring_github_connection", "quring_github_connect_state");

    /** quvi_* 도 agent 의 표도 없는 빈 DB. 닫는 것은 부른 쪽이다. */
    abstract Connection freshDatabase() throws Exception;

    @Test
    void theSquashedChainBuildsTheSameSchemaAsTheChainBeforeIt() throws Exception {
        List<String> before;
        try (Connection conn = freshDatabase()) {
            apply(conn, BEFORE_SQUASH);
            before = withoutDroppedTables(shape(conn));
        }
        try (Connection conn = freshDatabase()) {
            apply(conn, SQUASHED);
            assertThat(shape(conn)).as("접은 체인의 스키마").isEqualTo(before);
        }
    }

    // 넘어오는 절차 — 접기 전 체인이 깔린 DB 는 session·trigger·llm_model 정의가 바뀌어 기록을 둔 채로는 넘어오지 못한다. agent 의
    // 기록을 모두 지우고 띄우면 모든 changeset 이 이미 있는 표를 보고 기록만 남긴다(표·데이터는 그대로, 지운 표는 남는다).
    @Test
    void aDatabaseWhoseAgentRecordsWereClearedTakesTheSquashedChain() throws Exception {
        try (Connection conn = freshDatabase()) {
            apply(conn, BEFORE_SQUASH);
            List<String> before = withoutDroppedTables(shape(conn));
            try (Statement st = conn.createStatement()) {
                // 시험 DB 에는 quvi-data 표를 흉내 낸 fixture 의 기록도 같은 추적 표에 있다 — 배포의 추적 표에는 agent 의 기록뿐이다.
                st.executeUpdate("DELETE FROM " + TRACKING + " WHERE filename LIKE 'db/changelog/%'");
            }

            apply(conn, SQUASHED);

            assertThat(withoutDroppedTables(shape(conn))).as("넘어온 뒤의 스키마").isEqualTo(before);
            assertThat(liquibase(conn, SQUASHED).listUnrunChangeSets(new Contexts(), new LabelExpression()))
                    .as("남는 changeset").isEmpty();
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + TRACKING
                         + " WHERE filename LIKE 'db/changelog/%' AND filename NOT LIKE 'db/changelog/v1.0.0/%'")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getInt(1)).as("접기 전 version 의 기록").isZero();
            }
        }
    }

    private static List<String> withoutDroppedTables(List<String> lines) {
        return lines.stream()
                .filter(line -> DROPPED_TABLES.stream().noneMatch(t -> line.equals("table " + t) || line.startsWith(t + " ")))
                .toList();
    }

    static void apply(Connection conn, String changelog) throws Exception {
        liquibase(conn, changelog).update(new Contexts(), new LabelExpression());
    }

    static Liquibase liquibase(Connection conn, String changelog) throws Exception {
        Database database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(conn));
        database.setDatabaseChangeLogTableName(TRACKING);
        database.setDatabaseChangeLogLockTableName(TRACKING_LOCK);
        return new Liquibase(changelog, new ClassLoaderResourceAccessor(), database);
    }

    // 한 줄이 한 사실이다. 이름은 소문자로 접는다(Oracle·H2 는 대문자로 돌려준다). 열은 번호가 아니라 차례로 적는다 — PostgreSQL 은
    // 지운 열의 번호를 비워 두어 번호가 체인의 이력을 탄다.
    static List<String> shape(Connection conn) throws Exception {
        DatabaseMetaData meta = conn.getMetaData();
        String catalog = conn.getCatalog();
        String schema = conn.getSchema();
        List<String> lines = new ArrayList<>();
        long start = System.nanoTime();
        for (String table : agentTables(conn)) {
            // @Timeout 은 스레드를 깨울 뿐이라 드라이버가 소켓을 읽는 동안에는 듣지 않는다 — 메타데이터 호출 사이에서 직접 시간을 잰다.
            long seconds = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - start);
            System.out.println("squash shape: " + table + " after " + seconds + "s");
            assertThat(seconds).as("스키마를 읽는 데 걸린 시간(초) — %s 까지", table).isLessThan(TimeUnit.MINUTES.toSeconds(8));
            String folded = table.toLowerCase(Locale.ROOT);
            lines.add("table " + folded);
            try (ResultSet rs = meta.getColumns(catalog, schema, table, "%")) {
                Map<Integer, String> columns = new TreeMap<>();
                while (rs.next()) {
                    if (!table.equals(rs.getString("TABLE_NAME"))) {
                        continue;
                    }
                    String def = rs.getString("COLUMN_DEF");
                    columns.put(rs.getInt("ORDINAL_POSITION"), folded + " column " + lower(rs.getString("COLUMN_NAME"))
                            + " " + lower(rs.getString("TYPE_NAME")) + "(" + rs.getInt("COLUMN_SIZE") + ","
                            + rs.getInt("DECIMAL_DIGITS") + ") nullable=" + rs.getInt("NULLABLE")
                            + " default=" + (def == null ? null : def.trim()));
                }
                lines.addAll(columns.values());
            }
            try (ResultSet rs = meta.getPrimaryKeys(catalog, schema, table)) {
                lines.addAll(grouped(rs, "PK_NAME", "KEY_SEQ", "COLUMN_NAME", folded + " pk "));
            }
            try (ResultSet rs = meta.getIndexInfo(catalog, schema, table, false, true)) {
                Map<String, Map<Integer, String>> indexes = new TreeMap<>();
                Map<String, Boolean> unique = new TreeMap<>();
                while (rs.next()) {
                    String name = rs.getString("INDEX_NAME");
                    if (name == null || rs.getShort("TYPE") == DatabaseMetaData.tableIndexStatistic) {
                        continue;
                    }
                    String key = indexName(name);
                    indexes.computeIfAbsent(key, k -> new TreeMap<>())
                            .put((int) rs.getShort("ORDINAL_POSITION"), lower(rs.getString("COLUMN_NAME")));
                    unique.put(key, !rs.getBoolean("NON_UNIQUE"));
                }
                indexes.forEach((name, cols) -> lines.add(folded + " index " + name + " unique=" + unique.get(name)
                        + " " + cols.values()));
            }
            try (ResultSet rs = meta.getImportedKeys(catalog, schema, table)) {
                lines.addAll(grouped(rs, "FK_NAME", "KEY_SEQ", "FKCOLUMN_NAME", folded + " fk "));
            }
            try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + table)) {
                rs.next();
                lines.add(folded + " rows " + rs.getLong(1));
            }
        }
        return lines;
    }

    private static List<String> grouped(ResultSet rs, String nameColumn, String seqColumn, String column, String head)
            throws Exception {
        Map<String, Map<Integer, String>> groups = new TreeMap<>();
        while (rs.next()) {
            groups.computeIfAbsent(lower(rs.getString(nameColumn)), k -> new TreeMap<>())
                    .put((int) rs.getShort(seqColumn), lower(rs.getString(column)));
        }
        List<String> lines = new ArrayList<>();
        groups.forEach((name, cols) -> lines.add(head + name + " " + cols.values()));
        return lines;
    }

    private static List<String> agentTables(Connection conn) throws Exception {
        List<String> names = new ArrayList<>();
        try (ResultSet rs = conn.getMetaData().getTables(conn.getCatalog(), conn.getSchema(), "%",
                new String[] {"TABLE"})) {
            while (rs.next()) {
                String name = rs.getString("TABLE_NAME");
                String folded = name.toLowerCase(Locale.ROOT);
                if (folded.startsWith(PREFIX) && !folded.startsWith(TRACKING)) {
                    names.add(name);
                }
            }
        }
        names.sort(String.CASE_INSENSITIVE_ORDER);
        return names;
    }

    // H2 는 PK·UNIQUE 제약이 만든 index 에 만든 차례를 탄 꼬리(PRIMARY_KEY_3A, …_INDEX_D)를 붙인다 — 꼬리는 체인의 이력이지 스키마가 아니다.
    private static String indexName(String name) {
        return lower(name).replaceFirst("^primary_key_[0-9a-f]+$", "primary_key").replaceFirst("_index_[0-9a-f]+$", "");
    }

    private static String lower(String value) {
        return value == null ? null : value.toLowerCase(Locale.ROOT);
    }
}
