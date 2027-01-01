package com.daquv.quvi.service.sql;

import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.introspection.IntrospectionSqlTemplates;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: boundary — quvi-data ↔ MariaDB 서버. quvi-data 는 MariaDB 를 <b>MySQL 드라이버로</b> 붙는데, 그
 * 조합은 드라이버 벤더가 공식 지원을 표방하지 않는다. 갈릴 수 있는 지점이 연결 수립 단계(서버 version
 * 문자열 관례 · 인증 플러그인 협상)라 "되면 다 되고 안 되면 아무것도 안 되는" 형태로 나타나므로,
 * 실제 서버 왕복이 아니면 검증되지 않는다.
 *
 * <p>LTS 라인을 <b>여러 개</b> 도는 이유: 10.x 는 version 문자열에 {@code 5.5.5-} 접두를 달고 11.x 는
 * 달지 않는다. 한 라인만 보면 그 파싱 분기 하나를 통째로 놓친다.
 *
 * <p>여기서 도는 SQL 과 JDBC 호출은 전부 운영 경로가 실제로 쓰는 것이다 — 조회 템플릿은 같은
 * 헬퍼에서 가져오고, 나머지(기본 schema 설정 · 코멘트 조회 · 스트리밍 fetch)는 각 경로가 MariaDB 에
 * 대해 내리는 결정을 그대로 재현한다.
 *
 * <p>실행: {@code docker-compose.dialect-it.yml} (MariaDB 서비스 + Failsafe {@code -Dgroups=dialect}).
 * 서버 주소는 compose 서비스명이 기본값이다.
 */
@Tag("dialect")
class MariaDbSeamIntegrationTest {

    private static final String DATABASE = "probedb";
    private static final String USER = "probe";
    private static final String PASSWORD = "probe_pw";

    /** compose 서비스명 = LTS 라인 하나. 하나라도 빠지면 그 라인의 프로토콜 분기를 못 본다. */
    static Stream<String> mariaHosts() {
        String configured = System.getProperty("dialect.maria.hosts",
                "maria-10-6,maria-10-11,maria-11-4");
        return Stream.of(configured.split(",")).map(String::trim).filter(h -> !h.isEmpty());
    }

    private static DbSource connection(String host) {
        return DbSource.builder()
                .id(1L)
                .dbType(DbType.MARIA)
                .connectionType(ConnectionType.JDBC)
                .host(host)
                .port(3306)
                .databaseName(DATABASE)
                .schemaName(DATABASE)
                .dbUserId(USER)
                .dbUserPw(PASSWORD)
                .status("ACTIVE")
                .build();
    }

    /** 운영 풀이 MariaDB 에 대해 조립하는 것과 같은 URL·드라이버·속성. */
    private static HikariDataSource pool(String host) {
        DbSource conn = connection(host);
        HikariConfig cfg = new HikariConfig();
        cfg.setJdbcUrl(String.format("jdbc:mysql://%s:%d/%s",
                conn.getHost(), conn.getPort(), conn.getDatabaseName()));
        cfg.setDriverClassName("com.mysql.cj.jdbc.Driver");
        cfg.setUsername(conn.getDbUserId());
        cfg.setPassword(conn.getDbUserPw());
        cfg.addDataSourceProperty("useSSL", "false");
        cfg.addDataSourceProperty("characterEncoding", "utf8");
        cfg.addDataSourceProperty("autoReconnect", "true");
        cfg.addDataSourceProperty("tinyInt1isBit", "false");
        cfg.setConnectionInitSql("USE " + conn.getSchemaName());
        cfg.setMaximumPoolSize(2);
        // 서버 기동을 기다린다 — 러너가 healthy 를 보고 뜨지만 여유를 둔다.
        cfg.setConnectionTimeout(60_000L);
        cfg.setInitializationFailTimeout(60_000L);
        return new HikariDataSource(cfg);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("mariaHosts")
    @DisplayName("MySQL 드라이버로 MariaDB 에 붙어 조회·코멘트·브라우즈·스트리밍이 관통한다")
    void mysqlDriverDrivesMariaDbEndToEnd(String host) throws Exception {
        try (HikariDataSource ds = pool(host);
             Connection c = ds.getConnection();
             Statement s = c.createStatement()) {

            // DbSource 자체가 이 테스트의 본체다 — 갈린다면 여기서 갈린다.
            assertThat(c.getMetaData().getDatabaseProductVersion())
                    .as("MariaDB 가 아닌 서버에 붙었다 — compose 대상이 바뀌었는지 확인")
                    .containsIgnoringCase("mariadb");

            seed(s);

            // 운영 조회 경로: 같은 템플릿이 그대로 먹어야 한다.
            List<String> tables = new ArrayList<>();
            try (PreparedStatement ps = bind(c, IntrospectionSqlTemplates.listTables(DATABASE));
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) tables.add(rs.getString("table_name"));
            }
            assertThat(tables).contains("orders");

            List<String> columns = new ArrayList<>();
            try (PreparedStatement ps = bind(c, IntrospectionSqlTemplates.listColumns("orders", DATABASE));
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    columns.add(rs.getString("column_name"));
                    rs.getString("is_nullable");
                    rs.getInt("ordinal_position");
                    rs.getObject("numeric_precision");
                    rs.getObject("numeric_scale");
                }
            }
            assertThat(columns).containsExactly("id", "name", "amt");

            // 코멘트는 MySQL 표와 같은 자리에서 온다 — 갈리면 의미계층이 조용히 비어버린다.
            assertThat(scalarString(s,
                    "SELECT COLUMN_COMMENT FROM INFORMATION_SCHEMA.COLUMNS"
                            + " WHERE TABLE_SCHEMA='" + DATABASE + "' AND TABLE_NAME='orders'"
                            + " AND COLUMN_NAME='name'"))
                    .isEqualTo("customer name");
            assertThat(scalarString(s,
                    "SELECT TABLE_COMMENT FROM INFORMATION_SCHEMA.TABLES"
                            + " WHERE TABLE_SCHEMA='" + DATABASE + "' AND TABLE_NAME='orders'"))
                    .isEqualTo("order table");

            // 미리보기 조각: 백틱 인용 + CAST AS CHAR(VARCHAR(n) 을 안 받는다) + LIMIT.
            try (ResultSet rs = s.executeQuery(
                    "SELECT * FROM (\nSELECT CAST(`name` AS CHAR) AS n FROM `" + DATABASE + "`.`orders`\n) t LIMIT 2")) {
                int rows = 0;
                while (rs.next()) rows++;
                assertThat(rows).isEqualTo(2);
            }

            // 스트리밍: 이 드라이버는 fetchSize=Integer.MIN_VALUE 일 때만 행 단위 커서를 연다.
            try (PreparedStatement ps = c.prepareStatement("SELECT id FROM orders",
                    ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY)) {
                ps.setFetchSize(Integer.MIN_VALUE);
                int rows = 0;
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) rows++;
                }
                assertThat(rows).isEqualTo(3);
            }

            // 드라이버 캡. DuckDB 와 달리 이쪽은 실제로 지켜지므로 그 차이를 기록해 둔다.
            try (Statement capped = c.createStatement()) {
                capped.setMaxRows(2);
                int rows = 0;
                try (ResultSet rs = capped.executeQuery("SELECT id FROM orders")) {
                    while (rs.next()) rows++;
                }
                assertThat(rows).isEqualTo(2);
            }
        }
    }

    private static void seed(Statement s) throws SQLException {
        s.execute("CREATE TABLE IF NOT EXISTS orders ("
                + "id INT, name VARCHAR(50) COMMENT 'customer name', amt DECIMAL(10,2)"
                + ") COMMENT='order table'");
        s.execute("DELETE FROM orders");
        s.execute("INSERT INTO orders VALUES (1,'a',1.5),(2,'b',2.5),(3,'c',3.5)");
    }

    private static PreparedStatement bind(Connection c, IntrospectionSqlTemplates.SqlAndParams t)
            throws SQLException {
        PreparedStatement ps = c.prepareStatement(t.sql());
        for (int i = 0; i < t.params().size(); i++) {
            ps.setString(i + 1, String.valueOf(t.params().get(i)));
        }
        return ps;
    }

    private static String scalarString(Statement s, String sql) throws SQLException {
        try (ResultSet rs = s.executeQuery(sql)) {
            assertThat(rs.next()).as("행이 없다: %s", sql).isTrue();
            return rs.getString(1);
        }
    }
}
