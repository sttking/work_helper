package com.daquv.quvi.service.sql;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — <b>고객 DuckDB DB Source 연결에서 agent SQL 은 컨테이너의 로컬 파일을 읽지 못한다.</b>
 * read-only 는 DB 파일 쓰기만 막고 {@code read_text}·{@code read_csv} 같은 외부 파일 읽기는 막지 않아,
 * 봉인이 빠지면 단일 SELECT 하나로 env·설정 파일이 결과로 나간다.
 *
 * Rule: FED-I22, DOC-C4
 */
class DuckDbSourceSealTest {

    @Test
    @DisplayName("DuckDB DB Source 풀 연결은 DB 안의 테이블은 읽고 DB 밖의 파일은 읽지 못한다")
    void duckDbSourceConnectionCannotReadLocalFiles(@TempDir Path dir) throws Exception {
        Path db = dir.resolve("sales.duckdb");
        try (Connection con = DriverManager.getConnection("jdbc:duckdb:" + db);
             Statement st = con.createStatement()) {
            st.execute("CREATE TABLE t AS SELECT 42 AS v");
        }
        Path secret = Files.writeString(dir.resolve("secret.txt"), "LLM_API_KEY=xyz");
        DbSource conn = DbSource.builder().id(1L).dbType(DbType.DUCKDB)
                .databaseName(db.toString()).build();

        try (HikariDataSource ds = new HikariDataSource(JdbcDialectConfig.forConnection(conn, 60_000));
             Connection con = ds.getConnection();
             Statement st = con.createStatement()) {
            try (ResultSet rs = st.executeQuery("SELECT v FROM t")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getInt(1)).isEqualTo(42);
            }
            assertThatThrownBy(() -> st.executeQuery("SELECT content FROM read_text('" + secret + "')"))
                    .isInstanceOf(SQLException.class);
            assertThatThrownBy(() -> st.execute("SET enable_external_access = true"))
                    .isInstanceOf(SQLException.class);
        }
    }
}
