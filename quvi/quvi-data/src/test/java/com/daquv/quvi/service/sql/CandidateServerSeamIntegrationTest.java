package com.daquv.quvi.service.sql;

import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Purpose: boundary — <b>아직 방언이 없는</b> 후보 DBMS(Vertica·Trino·Informix) ↔ 부모 후보 방언.
 *
 * <p>Db2 leg 와 묻는 것이 다르다. 여기 서버들은 전용 방언이 없어 "우리 방언이 맞나" 를 물을 수 없고,
 * 대신 <b>부모 후보(postgres/mysql)로 읽어 되쓴 SQL 이 그 서버에서 어디까지 도는가</b>를 잰다. 그 수가
 * 요청이 왔을 때 "부모 위에 얹을 것" 의 크기다. 함께 카탈로그 위치와 드라이버가 보고하는 타입명을 실측해
 * 둔다 — 방언을 세울 때 introspection 과 타입 표의 재료다.
 *
 * <p>바닥값은 처음엔 1 이다 — 서버가 SQL 을 하나라도 받았다는 뜻 이상을 미리 알 수 없다. 첫 초록 뒤에
 * 실측 수로 올려 래칫으로 쓴다(sqlglot 하네스의 바닥값과 같은 규칙).
 *
 * <p>실행: {@code script/integration-test.sh dialect}. 호스트가 비어 있는 서버는 SKIP 된다
 * ({@code DIALECT_SKIP_<이름>=1}).
 */
@Tag("dialect")
class CandidateServerSeamIntegrationTest {

    /**
     * @param bootstrapUrl 표를 만들 DB 자체를 먼저 만들어야 하는 서버(Informix)의 시스템 DB 접속 URL. 없으면 null
     * @param catalogSql   {@code t} 의 컬럼을 그 서버의 카탈로그에서 읽는 질의 — 방언을 세울 때 introspection 의 출발점
     */
    record Server(String name, String urlTemplate, String user, String password, String productHint,
                  String parentToken, int executedFloor, List<String> seed, String catalogSql,
                  String bootstrapUrl, String bootstrapSql) {

        String host() {
            String key = "DIALECT_" + name.toUpperCase() + "_HOST";
            return System.getenv().getOrDefault(key, System.getProperty("dialect." + name + ".host", name));
        }

        @Override
        public String toString() {
            return name + " as " + parentToken;
        }
    }

    // 컬럼을 명시한다 — 서버마다 t1·t2 의 컬럼 수가 달라(ASOF 를 재려면 dt 가 필요하다) 위치
    // 삽입은 그 서버에서만 조용히 깨진다.
    private static final List<String> TOY_ROWS = List.of(
            "INSERT INTO t1 (id) VALUES (1), (2)",
            "INSERT INTO t2 (id) VALUES (2), (3)",
            "INSERT INTO u (id) VALUES (1)");

    static Stream<Server> servers() {
        return Stream.of(
                new Server("vertica", "jdbc:vertica://%s:5433/VMart", "dbadmin", "", "Vertica", "postgres", 1,
                        List.of("DROP TABLE IF EXISTS t", "DROP TABLE IF EXISTS t1", "DROP TABLE IF EXISTS t2",
                                "DROP TABLE IF EXISTS u",
                                "CREATE TABLE t (id INT, nm VARCHAR(40), a INT, b INT, dt TIMESTAMP,"
                                        + " dept VARCHAR(10), sal DECIMAL(10,2), amt DECIMAL(10,2))",
                                "CREATE TABLE t1 (id INT)", "CREATE TABLE t2 (id INT)", "CREATE TABLE u (id INT)",
                                "INSERT INTO t VALUES (1, 'a', 1, 2, NOW(), 'd1', 10.5, 1)",
                                "INSERT INTO t VALUES (2, 'b', 3, 4, NOW(), 'd2', 20.5, 2)",
                                "COMMIT"),
                        "SELECT column_name, data_type FROM v_catalog.columns WHERE table_name = 't' ORDER BY ordinal_position",
                        null, null),
                new Server("trino", "jdbc:trino://%s:8080/memory/default", "probe", null, "Trino", "postgres", 1,
                        List.of("DROP TABLE IF EXISTS t", "DROP TABLE IF EXISTS t1", "DROP TABLE IF EXISTS t2",
                                "DROP TABLE IF EXISTS u",
                                "CREATE TABLE t (id INTEGER, nm VARCHAR, a INTEGER, b INTEGER, dt TIMESTAMP,"
                                        + " dept VARCHAR, sal DECIMAL(10,2), amt DECIMAL(10,2),"
                                        + " arr ARRAY(INTEGER), m MAP(VARCHAR, INTEGER))",
                                "CREATE TABLE t1 (id INTEGER)", "CREATE TABLE t2 (id INTEGER)", "CREATE TABLE u (id INTEGER)",
                                "INSERT INTO t VALUES (1, 'a', 1, 2, TIMESTAMP '2026-01-01 00:00:00', 'd1', 10.5, 1,"
                                        + " ARRAY[1, 2], MAP(ARRAY['k'], ARRAY[1]))",
                                "INSERT INTO t VALUES (2, 'b', 3, 4, TIMESTAMP '2026-02-01 00:00:00', 'd2', 20.5, 2,"
                                        + " ARRAY[3], MAP(ARRAY['k'], ARRAY[2]))"),
                        "SELECT column_name, data_type FROM information_schema.columns WHERE table_name = 't' ORDER BY ordinal_position",
                        null, null),
                // ClickHouse·CUBRID 는 부모가 아니라 <b>제 방언</b>으로 읽는다 — 전용 방언이 이미
                // 있는 서버다. 나머지와 같은 절차를 도는 이유는 introspection·타입명 실측이 아직
                // 필요해서다.
                // 엔진과 표 이름이 곧 측정 대상이다. Memory 는 FINAL·PREWHERE·SAMPLE 을 <b>구조적으로</b>
                // 거절하는데(ILLEGAL_FINAL·ILLEGAL_PREWHERE·SAMPLING_NOT_SUPPORTED) 그 셋이 이 방언의
                // 핵심이라, Memory 로 재면 방언 품질이 아니라 엔진 선택을 재게 된다. FINAL 은 Replacing
                // 계열이라야 받고, SAMPLE BY 키는 부호 없는 정수라야 한다.
                new Server("clickhouse", "jdbc:clickhouse://%s:8123/default", "probe", "probe_pw", "ClickHouse", "clickhouse", 80,
                        List.of("DROP TABLE IF EXISTS t", "DROP TABLE IF EXISTS t1", "DROP TABLE IF EXISTS t2",
                                "DROP TABLE IF EXISTS u", "DROP TABLE IF EXISTS tbl", "DROP TABLE IF EXISTS events",
                                "DROP TABLE IF EXISTS orders", "DROP TABLE IF EXISTS users",
                                "DROP TABLE IF EXISTS archived_orders",
                                "CREATE TABLE t (id UInt32, `col` String, nm String, a Int32, b Int32, dt DateTime,"
                                        + " dept String, sal Decimal(10,2), amt Decimal(10,2), arr Array(Int32),"
                                        + " grp Int32, x Float64)"
                                        + " ENGINE = ReplacingMergeTree ORDER BY id SAMPLE BY id",
                                "CREATE TABLE t1 (id Int32, dt DateTime) ENGINE = MergeTree ORDER BY id",
                                "CREATE TABLE t2 (id Int32, dt DateTime) ENGINE = MergeTree ORDER BY id",
                                "CREATE TABLE u (id Int32) ENGINE = MergeTree ORDER BY id",
                                "CREATE TABLE tbl (`col` String) ENGINE = MergeTree ORDER BY tuple()",
                                "CREATE TABLE events (id UInt32, user_id UInt32, dt DateTime, amount Decimal(10,2),"
                                        + " tags Array(String), attrs Map(String, String))"
                                        + " ENGINE = ReplacingMergeTree ORDER BY user_id SAMPLE BY user_id",
                                "CREATE TABLE orders (id UInt32, user_id UInt32, dt DateTime, amount Decimal(10,2))"
                                        + " ENGINE = MergeTree ORDER BY id SAMPLE BY id",
                                "CREATE TABLE users (id UInt32, name String, country String, dt DateTime)"
                                        + " ENGINE = MergeTree ORDER BY id SAMPLE BY id",
                                "CREATE TABLE archived_orders (id UInt32) ENGINE = MergeTree ORDER BY id",
                                "CREATE DATABASE IF NOT EXISTS db",
                                "CREATE TABLE IF NOT EXISTS db.t (id Int32) ENGINE = MergeTree ORDER BY id",
                                "CREATE TABLE IF NOT EXISTS db.events (user_id UInt32) ENGINE = MergeTree ORDER BY user_id",
                                "INSERT INTO t VALUES (1, 'c', 'a', 1, 2, now(), 'd1', 10.5, 1, [1, 2], 1, 0.5)",
                                "INSERT INTO t VALUES (2, 'c', 'b', 3, 4, now(), 'd2', 20.5, 2, [3], 2, 1.5)",
                                "INSERT INTO events VALUES (1, 1, now(), 10.5, ['x', 'y'], {'key': 'v'})",
                                "INSERT INTO orders VALUES (1, 1, now(), 150.0)",
                                "INSERT INTO users VALUES (1, 'kim', 'KR', now())"),
                        "SELECT name, type FROM system.columns WHERE database = currentDatabase() AND table = 't' ORDER BY position",
                        null, null),
                // URL 의 마지막 두 칸이 계정이다(dba, 빈 비밀번호) — DriverManager 인자와 겹쳐도 무방하다.
                new Server("cubrid", "jdbc:cubrid:%s:33000:probedb:dba::", "dba", "", "CUBRID", "cubrid", 1,
                        List.of("DROP TABLE IF EXISTS t", "DROP TABLE IF EXISTS t1", "DROP TABLE IF EXISTS t2",
                                "DROP TABLE IF EXISTS u",
                                "CREATE TABLE t (id INT, nm VARCHAR(40), a INT, b INT, dt DATETIME,"
                                        + " dept VARCHAR(10), sal DECIMAL(10,2), amt DECIMAL(10,2))",
                                "CREATE TABLE t1 (id INT)", "CREATE TABLE t2 (id INT)", "CREATE TABLE u (id INT)",
                                "INSERT INTO t VALUES (1, 'a', 1, 2, SYSDATETIME, 'd1', 10.5, 1)",
                                "INSERT INTO t VALUES (2, 'b', 3, 4, SYSDATETIME, 'd2', 20.5, 2)",
                                "COMMIT"),
                        "SELECT attr_name, data_type FROM db_attribute WHERE class_name = 't' ORDER BY def_order",
                        null, null),
                new Server("informix", "jdbc:informix-sqli://%s:9088/probedb:INFORMIXSERVER=informix", "informix", "in4mix",
                        "Informix", "postgres", 1,
                        List.of("DROP TABLE IF EXISTS t", "DROP TABLE IF EXISTS t1", "DROP TABLE IF EXISTS t2",
                                "DROP TABLE IF EXISTS u",
                                "CREATE TABLE t (id INT, nm VARCHAR(40), a INT, b INT, dt DATETIME YEAR TO SECOND,"
                                        + " dept VARCHAR(10), sal DECIMAL(10,2), amt DECIMAL(10,2))",
                                "CREATE TABLE t1 (id INT)", "CREATE TABLE t2 (id INT)", "CREATE TABLE u (id INT)",
                                "INSERT INTO t VALUES (1, 'a', 1, 2, CURRENT YEAR TO SECOND, 'd1', 10.5, 1)",
                                "INSERT INTO t VALUES (2, 'b', 3, 4, CURRENT YEAR TO SECOND, 'd2', 20.5, 2)"),
                        "SELECT c.colname, c.coltype FROM syscolumns c JOIN systables s ON c.tabid = s.tabid"
                                + " WHERE s.tabname = 't' ORDER BY c.colno",
                        "jdbc:informix-sqli://%s:9088/sysmaster:INFORMIXSERVER=informix",
                        "CREATE DATABASE probedb WITH LOG"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("servers")
    @DisplayName("부모 후보로 되쓴 후보 코퍼스가 그 서버에서 어디까지 도는지 재고, 카탈로그·타입명을 실측한다")
    void parentDialectRegenerationRunsOnServer(Server server) throws Exception {
        String host = server.host();
        assumeTrue(host != null && !host.isBlank(), server.name() + " 호스트가 비어 있다 — DIALECT_SKIP 으로 뺀 leg 다");

        bootstrap(server, host);
        Dialect parent = Dialect.of(server.parentToken());
        try (Connection c = DriverManager.getConnection(
                String.format(server.urlTemplate(), host), server.user(), server.password());
             Statement s = c.createStatement()) {
            assertThat(c.getMetaData().getDatabaseProductName())
                    .as("%s 가 아닌 서버에 붙었다 — compose 대상이 바뀌었는지 확인", server.productHint())
                    .containsIgnoringCase(server.productHint());

            for (String ddl : server.seed()) {
                s.execute(ddl);
            }
            for (String row : TOY_ROWS) {
                s.execute(row);
            }

            int unparsed = 0;
            int executed = 0;
            Map<String, String> failed = new LinkedHashMap<>();
            List<String> lines = corpus(server.name());
            for (String sql : lines) {
                String regenerated;
                try {
                    regenerated = SqlAst.parseOne(sql, parent).sql(parent);
                } catch (RuntimeException e) {
                    unparsed++;
                    continue;
                }
                try (ResultSet rs = s.executeQuery(regenerated)) {
                    while (rs.next()) {
                        // 끝까지 읽는다 — 열린 커서를 두고 다음 문장으로 가는 드라이버가 있다.
                    }
                    executed++;
                } catch (SQLException e) {
                    failed.put(regenerated, "[" + e.getSQLState() + "] " + firstLine(e.getMessage()));
                }
            }
            // 이 한 줄이 이슈 표에 옮겨 적는 숫자다.
            System.out.printf("[candidate-it] %s: 코퍼스 %d — 부모 %s 로 못 읽음 %d · 되쓴 것 실행됨 %d · 서버가 거절 %d%n",
                    server.name(), lines.size(), server.parentToken(), unparsed, executed, failed.size());
            failed.forEach((sql, why) -> System.out.println("    거절: " + sql + "\n        " + why));

            // ⚠️ 코퍼스를 지나온 Statement 로는 못 읽는다. `FORMAT JSON` 을 실은 질의가 그
            // Statement 의 응답 포맷을 바꿔 버려(clickhouse-jdbc 0.6.5) 다음 질의의 컬럼이
            // 어긋난다 — "Column index must between 1 and 2 but we got 2". 새 Statement 는 멀쩡하다.
            List<String> catalog = new ArrayList<>();
            Map<String, String> typeNames = new LinkedHashMap<>();
            try (Statement fresh = c.createStatement()) {
                try (ResultSet rs = fresh.executeQuery(server.catalogSql())) {
                    while (rs.next()) catalog.add(rs.getString(1) + " " + rs.getString(2));
                }
                try (ResultSet rs = fresh.executeQuery("SELECT * FROM t")) {
                    ResultSetMetaData meta = rs.getMetaData();
                    for (int i = 1; i <= meta.getColumnCount(); i++) {
                        typeNames.put(meta.getColumnLabel(i), meta.getColumnTypeName(i));
                    }
                }
            }
            System.out.println("[candidate-it] " + server.name() + " 카탈로그(t): " + catalog);
            System.out.println("[candidate-it] " + server.name() + " 드라이버 타입명: " + typeNames);

            assertThat(catalog).as("카탈로그 질의가 t 의 컬럼을 못 찾았다 — 위치 가정이 틀렸다").isNotEmpty();
            assertThat(executed)
                    .as("%s: 되쓴 SQL 이 서버에서 실행된 수가 바닥값 아래다", server.name())
                    .isGreaterThanOrEqualTo(server.executedFloor());
        }
    }

    /** 시스템 DB 에 먼저 붙어 작업 DB 를 만든다(Informix). 이미 있으면 그 에러는 삼킨다. */
    private static void bootstrap(Server server, String host) throws SQLException {
        if (server.bootstrapUrl() == null) {
            return;
        }
        try (Connection c = DriverManager.getConnection(
                String.format(server.bootstrapUrl(), host), server.user(), server.password());
             Statement s = c.createStatement()) {
            try {
                s.execute(server.bootstrapSql());
            } catch (SQLException alreadyThere) {
                System.out.println("[candidate-it] " + server.name() + " bootstrap 생략: " + firstLine(alreadyThere.getMessage()));
            }
        }
    }

    private static String firstLine(String message) {
        if (message == null) {
            return "";
        }
        String flat = message.strip();
        int newline = flat.indexOf('\n');
        flat = newline < 0 ? flat : flat.substring(0, newline);
        return flat.length() <= 160 ? flat : flat.substring(0, 160) + "…";
    }

    /**
     * 후보 코퍼스 — sqlglot 하네스 측정에 쓴 것과 같은 파일이다.
     * 방언이 생긴 서버는 코퍼스가 {@code candidates/} 에서 {@code dialect/} 로 옮겨 간다 —
     * 후보였을 때의 파일을 남겨 두면 같은 DBMS 의 코퍼스가 둘로 갈린다.
     */
    private static List<String> corpus(String name) {
        List<String> lines = new ArrayList<>();
        String path = "sqlast/candidates/" + name + ".sql";
        ClassLoader loader = CandidateServerSeamIntegrationTest.class.getClassLoader();
        if (loader.getResource(path) == null) {
            path = "sqlast/dialect/" + name + ".sql";
        }
        try (InputStream stream = loader.getResourceAsStream(path)) {
            assertThat(stream).as("코퍼스 %s", path).isNotNull();
            for (String raw : new String(stream.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                String text = raw.strip();
                if (!text.isEmpty() && !text.startsWith("--")) {
                    // dialect 코퍼스에서 온 줄은 표시 접두를 달고 있을 수 있다.
                    lines.add(text.startsWith("!") || text.startsWith("?") ? text.substring(1).strip() : text);
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("코퍼스를 읽지 못했다: " + path, e);
        }
        assertThat(lines).isNotEmpty();
        return lines;
    }
}
