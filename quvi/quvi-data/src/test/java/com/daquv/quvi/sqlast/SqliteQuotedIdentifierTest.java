package com.daquv.quvi.sqlast;

import com.daquv.quvi.sqlast.dialect.Dialect;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: incident — sqlite 로 다시 쓴 인용 식별자는 백틱이라, 없는 컬럼을 가리키면 SQLite 가 오류를 낸다.
 *
 * <p>2026-10-14: 재작성이 식별자를 {@code "…"} 로 내서, 그 이름의 컬럼이 없을 때 SQLite 가 문자열 리터럴로
 * 되읽어 오류 없이 엉뚱한 값을 돌려주었다.
 */
class SqliteQuotedIdentifierTest {

    private static final Dialect SQLITE = Dialect.of("sqlite");

    @Test
    void 인용_식별자는_백틱으로_다시_쓴다() {
        String regenerated = SqlAst.parseOne("SELECT [nm] FROM \"t\"", SQLITE).sql(SQLITE);

        assertThat(regenerated).contains("`nm`").contains("`t`").doesNotContain("\"");
    }

    @Test
    void 다시_쓴_질의가_없는_컬럼을_가리키면_실행이_실패한다(@TempDir Path dir) throws SQLException {
        String regenerated = SqlAst.parseOne("SELECT [missing] FROM t", SQLITE).sql(SQLITE);

        try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("t.db"));
             Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE t (id INTEGER)");
            st.execute("INSERT INTO t VALUES (1)");

            assertThatThrownBy(() -> st.executeQuery(regenerated).next())
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("missing");
        }
    }
}
