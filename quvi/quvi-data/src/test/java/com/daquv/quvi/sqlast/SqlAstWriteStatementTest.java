package com.daquv.quvi.sqlast;

import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Alter;
import com.daquv.quvi.sqlast.exp.ColumnDef;
import com.daquv.quvi.sqlast.exp.Command;
import com.daquv.quvi.sqlast.exp.Create;
import com.daquv.quvi.sqlast.exp.Delete;
import com.daquv.quvi.sqlast.exp.Drop;
import com.daquv.quvi.sqlast.exp.Grant;
import com.daquv.quvi.sqlast.exp.Insert;
import com.daquv.quvi.sqlast.exp.Merge;
import com.daquv.quvi.sqlast.exp.Revoke;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.Table;
import com.daquv.quvi.sqlast.exp.TruncateTable;
import com.daquv.quvi.sqlast.exp.Update;
import com.daquv.quvi.sqlast.exp.When;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: boundary — 배포 DB 마다의 쓰기·정의·권한 문법. 여기서 구조로 읽히지 않는 문장은 사람에게 물을 때 대상·조건 없이
 * 원문 조각으로만 보인다. 읽은 것은 다시 써서 다시 읽어도 같은 트리여야 하고, 읽지 못하는 것은 던지지 않고 원문 조각이 된다.
 */
@DisplayName("sqlast 쓰기·정의·권한 문장")
class SqlAstWriteStatementTest {

    private static Expression only(String sql, String dialect) {
        List<Expression> statements = SqlAst.parseStatements(sql, Dialect.of(dialect));
        assertThat(statements).as(sql).hasSize(1);
        return statements.get(0);
    }

    /** 구조로 읽히고(원문 조각이 아니고, 남은 토막이 없고), 다시 써서 다시 읽어도 같은 트리다. */
    private static Expression roundTrips(String sql, String dialectToken, Class<? extends Expression> kind) {
        Dialect dialect = Dialect.of(dialectToken);
        Expression first = only(sql, dialectToken);
        assertThat(first).as("%s [%s] → %s", sql, dialectToken, first).isInstanceOf(kind);
        assertThat(first.node("unread")).as("%s [%s] 남은 토막", sql, dialectToken).isNull();
        String regenerated = first.sql(dialect);
        List<Expression> again = SqlAst.parseStatements(regenerated, dialect);
        assertThat(again).as("%s → %s", sql, regenerated).hasSize(1);
        assertThat(AstDump.of(again.get(0))).as("%s → %s", sql, regenerated).isEqualTo(AstDump.of(first));
        return first;
    }

    private static void allRoundTrip(Map<String, List<String>> byDialect, Class<? extends Expression> kind) {
        byDialect.forEach((dialect, statements) -> statements.forEach(sql -> roundTrips(sql, dialect, kind)));
    }

    @Test
    @DisplayName("INSERT — VALUES 행·컬럼 목록·INSERT … SELECT·충돌 절·방언 수식어")
    void insert() {
        allRoundTrip(Map.ofEntries(
                Map.entry("postgres", List.of(
                        "INSERT INTO t (a, b) VALUES (1, 'x'), (2, 'y')",
                        "INSERT INTO s.t SELECT a, b FROM u WHERE c > 1",
                        "WITH x AS (SELECT 1 AS a) INSERT INTO t (a) SELECT a FROM x",
                        "INSERT INTO t AS o (a) VALUES (1) ON CONFLICT (a) DO UPDATE SET b = 2 WHERE o.b < 2",
                        "INSERT INTO t (a) VALUES (1) ON CONFLICT ON CONSTRAINT t_pk DO NOTHING",
                        "INSERT INTO t DEFAULT VALUES RETURNING id",
                        "INSERT INTO t (a) VALUES (nextval('s'))")),
                Map.entry("mysql", List.of(
                        "INSERT IGNORE INTO t (a) VALUES (1)",
                        "INSERT INTO t (a, b) VALUES (1, 2) ON DUPLICATE KEY UPDATE b = VALUES(b)",
                        "INSERT INTO t SET a = 1, b = 'x'",
                        "REPLACE INTO t (a) VALUES (1)")),
                Map.entry("oracle", List.of(
                        "INSERT /*+ APPEND */ INTO t (a) SELECT a FROM u",
                        "INSERT INTO t VALUES (1, SYSDATE)")),
                Map.entry("tsql", List.of("INSERT INTO [dbo].[t] ([a]) VALUES (1)", "INSERT t (a) SELECT TOP 5 a FROM u",
                        "INSERT INTO t (a) OUTPUT inserted.id INTO @ids (id) VALUES (1)")),
                Map.entry("sqlite", List.of("INSERT OR REPLACE INTO t (a) VALUES (1)")),
                Map.entry("databricks", List.of("INSERT OVERWRITE TABLE t SELECT * FROM u", "INSERT INTO TABLE t VALUES (1)")),
                Map.entry("snowflake", List.of("INSERT OVERWRITE INTO t SELECT * FROM u")),
                Map.entry("bigquery", List.of("INSERT `p.d.t` (a) VALUES (1)")),
                Map.entry("clickhouse", List.of("INSERT INTO db.t (a, b) VALUES (1, 'x')")),
                Map.entry("duckdb", List.of("INSERT INTO t SELECT * FROM read_csv('x.csv')")),
                Map.entry("db2", List.of("INSERT INTO s.t (a) VALUES (1), (2)")),
                Map.entry("sybase", List.of("INSERT INTO t (a) VALUES (1)")),
                Map.entry("sap_iq", List.of("INSERT INTO t (a) SELECT a FROM u")),
                Map.entry("cubrid", List.of("INSERT INTO t (a) VALUES (1)"))), Insert.class);
    }

    @Test
    @DisplayName("UPDATE — SET 목록·FROM·다중 테이블 조인·WHERE·ORDER BY/LIMIT")
    void update() {
        allRoundTrip(Map.ofEntries(
                Map.entry("postgres", List.of(
                        "UPDATE t SET a = 1, b = b + 1 WHERE id = 3",
                        "UPDATE t AS x SET a = u.a FROM u WHERE x.id = u.id RETURNING x.id",
                        "UPDATE ONLY t SET (a, b) = (1, 2)",
                        "UPDATE t SET a = (SELECT max(b) FROM u) WHERE id IN (SELECT id FROM v)")),
                Map.entry("mysql", List.of(
                        "UPDATE t1 JOIN t2 ON t1.id = t2.id SET t1.a = t2.a WHERE t2.b > 0",
                        "UPDATE t1, t2 SET t1.a = t2.a WHERE t1.id = t2.id",
                        "UPDATE LOW_PRIORITY t SET a = 1 ORDER BY id LIMIT 10")),
                Map.entry("tsql", List.of(
                        "UPDATE TOP (10) t SET a = 1",
                        "UPDATE t SET a = 1 OUTPUT deleted.a, inserted.a INTO dbo.audit WHERE b = 2",
                        "UPDATE x SET a = u.a FROM t AS x JOIN u ON x.id = u.id WHERE u.b = 1")),
                Map.entry("oracle", List.of("UPDATE t x SET x.a = 1 WHERE x.id = 2")),
                Map.entry("sqlite", List.of("UPDATE OR IGNORE t SET a = 1")),
                Map.entry("snowflake", List.of("UPDATE t SET a = u.a FROM u WHERE t.id = u.id")),
                Map.entry("bigquery", List.of("UPDATE d.t SET a = 1 WHERE TRUE")),
                Map.entry("databricks", List.of("UPDATE t SET a = 1 WHERE b = 2")),
                Map.entry("clickhouse", List.of("UPDATE t SET a = 1 WHERE b = 2")),
                Map.entry("duckdb", List.of("UPDATE t SET a = 1 FROM u WHERE t.id = u.id")),
                Map.entry("db2", List.of("UPDATE s.t SET a = CURRENT DATE WHERE b = 1")),
                Map.entry("sybase", List.of("UPDATE t SET a = 1 FROM t, u WHERE t.id = u.id")),
                Map.entry("sap_iq", List.of("UPDATE t SET a = 1 WHERE b = 2")),
                Map.entry("cubrid", List.of("UPDATE t SET a = 1 WHERE b = 2"))), Update.class);
    }

    @Test
    @DisplayName("DELETE — FROM 생략·USING·두 번째 FROM·다중 테이블·조건 없음")
    void delete() {
        allRoundTrip(Map.ofEntries(
                Map.entry("postgres", List.of(
                        "DELETE FROM t",
                        "DELETE FROM t USING u WHERE t.id = u.id",
                        "DELETE FROM t WHERE a = 1 RETURNING *")),
                Map.entry("mysql", List.of(
                        "DELETE t1, t2 FROM t1 JOIN t2 ON t1.id = t2.id WHERE t1.a = 1",
                        "DELETE FROM t1 USING t1 JOIN t2 ON t1.id = t2.id",
                        "DELETE QUICK FROM t WHERE a = 1 ORDER BY id LIMIT 5")),
                Map.entry("tsql", List.of(
                        "DELETE FROM t FROM t JOIN u ON t.id = u.id WHERE u.b = 1",
                        "DELETE TOP (5) FROM t WHERE a = 1",
                        "DELETE FROM t OUTPUT deleted.* FROM t JOIN u ON t.id = u.id")),
                Map.entry("oracle", List.of("DELETE t WHERE a = 1", "DELETE FROM t x WHERE x.a = 1")),
                Map.entry("bigquery", List.of("DELETE d.t WHERE a = 1")),
                Map.entry("snowflake", List.of("DELETE FROM t USING u WHERE t.id = u.id")),
                Map.entry("databricks", List.of("DELETE FROM t WHERE a = 1")),
                Map.entry("clickhouse", List.of("DELETE FROM t WHERE a = 1")),
                Map.entry("duckdb", List.of("DELETE FROM t WHERE a = 1")),
                Map.entry("sqlite", List.of("DELETE FROM t WHERE a = 1")),
                Map.entry("db2", List.of("DELETE FROM s.t WHERE a = 1")),
                Map.entry("sybase", List.of("DELETE t FROM t, u WHERE t.id = u.id")),
                Map.entry("sap_iq", List.of("DELETE FROM t WHERE a = 1")),
                Map.entry("cubrid", List.of("DELETE FROM t WHERE a = 1"))), Delete.class);
    }

    @Test
    @DisplayName("MERGE — 대상·소스·ON·WHEN 갈래(UPDATE·INSERT·DELETE·DO NOTHING)")
    void merge() {
        String standard = "MERGE INTO t USING s ON t.id = s.id"
                + " WHEN MATCHED AND s.del = 1 THEN DELETE"
                + " WHEN MATCHED THEN UPDATE SET a = s.a"
                + " WHEN NOT MATCHED THEN INSERT (id, a) VALUES (s.id, s.a)";
        allRoundTrip(Map.ofEntries(
                Map.entry("postgres", List.of(standard,
                        "MERGE INTO t AS x USING (SELECT * FROM s) AS y ON x.id = y.id WHEN NOT MATCHED THEN DO NOTHING")),
                Map.entry("oracle", List.of(
                        "MERGE INTO t x USING s y ON (x.id = y.id) WHEN MATCHED THEN UPDATE SET x.a = y.a"
                                + " WHERE y.a > 0 DELETE WHERE y.gone = 1")),
                Map.entry("tsql", List.of(standard + " WHEN NOT MATCHED BY SOURCE THEN DELETE")),
                Map.entry("snowflake", List.of(standard)),
                Map.entry("bigquery", List.of(standard)),
                Map.entry("databricks", List.of(
                        "MERGE INTO t USING s ON t.id = s.id WHEN MATCHED THEN UPDATE SET * WHEN NOT MATCHED THEN INSERT *")),
                Map.entry("db2", List.of(standard)),
                Map.entry("duckdb", List.of(standard))), Merge.class);
    }

    @Test
    @DisplayName("TRUNCATE·DROP — 여러 이름·IF EXISTS·인자 목록·ON·꼬리 옵션")
    void truncateAndDrop() {
        allRoundTrip(Map.of(
                "postgres", List.of("TRUNCATE t, s.u RESTART IDENTITY CASCADE", "TRUNCATE TABLE ONLY t"),
                "oracle", List.of("TRUNCATE TABLE t DROP STORAGE"),
                "clickhouse", List.of("TRUNCATE TABLE IF EXISTS db.t"),
                "mysql", List.of("TRUNCATE t")), TruncateTable.class);
        allRoundTrip(Map.of(
                "postgres", List.of(
                        "DROP TABLE IF EXISTS a, s.b CASCADE",
                        "DROP MATERIALIZED VIEW mv",
                        "DROP INDEX IF EXISTS s.i",
                        "DROP FUNCTION f(integer, text)",
                        "DROP SCHEMA s CASCADE",
                        "DROP TRIGGER trg ON t",
                        "DROP FOREIGN DATA WRAPPER w"),
                "mysql", List.of("DROP INDEX i ON t", "DROP USER 'bob'@'localhost'", "DROP DATABASE d"),
                "oracle", List.of("DROP TABLE t CASCADE CONSTRAINTS PURGE", "DROP PUBLIC DATABASE LINK l",
                        "DROP PACKAGE BODY p"),
                "tsql", List.of("DROP PROC dbo.p", "DROP LOGIN l"),
                "snowflake", List.of("DROP STAGE st")), Drop.class);
    }

    @Test
    @DisplayName("CREATE — 테이블 정의·CREATE TABLE … AS·VIEW·INDEX·SCHEMA·사용자·그 밖은 종류와 이름")
    void create() {
        Expression table = roundTrips("CREATE TABLE IF NOT EXISTS s.t (id INT PRIMARY KEY, name VARCHAR(20) NOT NULL,"
                + " pid INT REFERENCES p (id), CONSTRAINT fk FOREIGN KEY (pid) REFERENCES s.q (id))", "postgres", Create.class);
        assertThat(table.findAll(ColumnDef.class)).hasSize(3);
        assertThat(table.findAll(Table.class).stream().map(Table::name)).containsExactly("t", "p", "q");

        allRoundTrip(Map.of(
                "postgres", List.of(
                        "CREATE TEMP TABLE t AS SELECT a FROM u WHERE b = 1",
                        "CREATE TABLE t (LIKE u INCLUDING ALL)",
                        "CREATE UNLOGGED TABLE t (a INT) WITH (fillfactor = 70)",
                        "CREATE TABLE p1 PARTITION OF p FOR VALUES FROM (1) TO (10)",
                        "CREATE OR REPLACE VIEW v (a, b) AS SELECT a, b FROM t",
                        "CREATE MATERIALIZED VIEW mv AS SELECT count(*) FROM t WITH NO DATA",
                        "CREATE UNIQUE INDEX CONCURRENTLY IF NOT EXISTS i ON ONLY t USING btree (a) WHERE b > 0",
                        "CREATE SCHEMA IF NOT EXISTS s AUTHORIZATION bob",
                        "CREATE SEQUENCE s START WITH 1",
                        "CREATE ROLE r WITH LOGIN PASSWORD 'x'",
                        "CREATE EXTENSION IF NOT EXISTS dblink",
                        "CREATE FUNCTION f(a integer) RETURNS integer LANGUAGE sql SECURITY DEFINER AS 'select 1'",
                        "CREATE TRIGGER trg BEFORE INSERT ON t FOR EACH ROW EXECUTE FUNCTION f()"),
                "mysql", List.of(
                        "CREATE TABLE t (id INT AUTO_INCREMENT, k INT, PRIMARY KEY (id), UNIQUE KEY uk (k))"
                                + " ENGINE = InnoDB DEFAULT CHARSET = utf8mb4",
                        "CREATE TABLE t LIKE u",
                        "CREATE INDEX i ON t (a) USING BTREE",
                        "CREATE USER 'bob'@'%' IDENTIFIED BY 'x'"),
                "oracle", List.of(
                        "CREATE GLOBAL TEMPORARY TABLE t (a NUMBER(10, 2)) ON COMMIT PRESERVE ROWS",
                        "CREATE TABLE t AS SELECT * FROM u",
                        "CREATE PUBLIC SYNONYM s FOR u.t",
                        "CREATE DATABASE LINK l CONNECT TO u IDENTIFIED BY p USING 'tns'",
                        "CREATE OR REPLACE DIRECTORY d AS '/tmp'"),
                "tsql", List.of("CREATE OR ALTER VIEW dbo.v AS SELECT a FROM t", "CREATE NONCLUSTERED INDEX i ON t (a)"),
                "clickhouse", List.of("CREATE TABLE t (a UInt32) ENGINE = MergeTree ORDER BY a",
                        "CREATE TABLE t ENGINE = Memory AS SELECT 1 AS a"),
                "snowflake", List.of("CREATE OR REPLACE TRANSIENT TABLE t CLONE u", "CREATE SECURE VIEW v AS SELECT 1 AS a"),
                "databricks", List.of("CREATE TABLE t USING delta AS SELECT * FROM u"),
                "duckdb", List.of("CREATE TABLE t AS SELECT * FROM read_parquet('x.parquet')"),
                "db2", List.of("CREATE TABLE s.t (a INT NOT NULL) IN ts1"),
                "sqlite", List.of("CREATE TABLE IF NOT EXISTS t (a, b TEXT)")), Create.class);
    }

    @Test
    @DisplayName("ALTER — 종류·이름과 동작 목록")
    void alter() {
        Expression altered = roundTrips("ALTER TABLE t ADD COLUMN c INT, ADD CONSTRAINT fk FOREIGN KEY (c) REFERENCES u (id)",
                "postgres", Alter.class);
        assertThat(altered.list("actions")).hasSize(2);
        assertThat(altered.findAll(Table.class).stream().map(Table::name)).containsExactly("t", "u");
        allRoundTrip(Map.of(
                "postgres", List.of("ALTER TABLE IF EXISTS ONLY t RENAME TO u", "ALTER TABLE t OWNER TO bob",
                        "ALTER ROLE r WITH SUPERUSER", "ALTER SEQUENCE s RESTART WITH 1"),
                "mysql", List.of("ALTER TABLE t MODIFY COLUMN a BIGINT NOT NULL, DROP INDEX i", "ALTER USER 'u'@'%' IDENTIFIED BY 'x'"),
                "oracle", List.of("ALTER TABLE t ADD (c NUMBER, d DATE)", "ALTER INDEX i REBUILD"),
                "tsql", List.of("ALTER TABLE dbo.t ALTER COLUMN a NVARCHAR(MAX)"),
                "snowflake", List.of("ALTER WAREHOUSE w SET warehouse_size = 'LARGE'")), Alter.class);
    }

    @Test
    @DisplayName("GRANT·REVOKE — 권한·대상·주체")
    void grantAndRevoke() {
        allRoundTrip(Map.of(
                "postgres", List.of("GRANT SELECT, INSERT ON TABLE s.t, u TO bob, alice WITH GRANT OPTION",
                        "GRANT SELECT ON ALL TABLES IN SCHEMA s TO r", "GRANT r TO bob",
                        "GRANT EXECUTE ON FUNCTION f(integer) TO bob"),
                "mysql", List.of("GRANT ALL PRIVILEGES ON db.* TO 'bob'@'%'", "GRANT SELECT (a, b) ON t TO bob"),
                "tsql", List.of("GRANT SELECT ON OBJECT::dbo.t TO bob", "GRANT SELECT ON SCHEMA::dbo TO bob"),
                "snowflake", List.of("GRANT USAGE ON WAREHOUSE w TO ROLE r")), Grant.class);
        allRoundTrip(Map.of(
                "postgres", List.of("REVOKE GRANT OPTION FOR SELECT ON t FROM bob CASCADE", "REVOKE r FROM bob"),
                "oracle", List.of("REVOKE SELECT ON s.t FROM bob")), Revoke.class);
    }

    @Test
    @DisplayName("읽지 않는 문장은 던지지 않고 원문 조각 하나가 된다")
    void unreadStatementsBecomeOneCommand() {
        for (Map.Entry<String, String> sample : Map.of(
                "COPY t TO PROGRAM 'gzip > /tmp/x'", "postgres",
                "EXEC sp_executesql @s", "tsql",
                "CALL p(1)", "mysql",
                "INSERT ALL INTO t VALUES (1) INTO u VALUES (2) SELECT * FROM dual", "oracle",
                "UPDATE t SET a = 1 WHERE CURRENT OF c", "postgres",
                "ALTER SESSION SET nls_date_format = 'YYYY'", "oracle").entrySet()) {
            Expression statement = only(sample.getKey(), sample.getValue());
            assertThat(statement).as(sample.getKey()).isInstanceOf(Command.class);
            assertThat(statement.start()).isZero();
            assertThat(statement.end()).isEqualTo(sample.getKey().length());
        }
    }

    @Test
    @DisplayName("MERGE 갈래 하나를 못 읽어도 나머지는 구조로 남는다")
    void unreadMergeBranchStaysLocal() {
        Expression merge = only("MERGE INTO t USING s ON t.id = s.id WHEN NOT MATCHED THEN INSERT (id) SELECT 1"
                + " WHEN MATCHED THEN UPDATE SET a = s.a", "oracle");
        assertThat(merge).isInstanceOf(Merge.class);
        List<When> whens = merge.findAll(When.class);
        assertThat(whens.get(0).node("then")).isInstanceOf(Command.class);
        assertThat(whens.get(1).node("then")).isInstanceOf(Update.class);
    }

    @Test
    @DisplayName("세미콜론 없이 이어 쓴 문장은 다음 문장을 여는 낱말에서 갈리고, 읽은 문장 뒤 남은 토막은 그 문장에 남는다")
    void batchesSplitAndTailsStay() {
        List<Expression> batch = SqlAst.parseStatements("UPDATE t SET a = 1 DELETE FROM u SELECT 1", Dialect.of("tsql"));
        assertThat(batch).extracting(Expression::kind).containsExactly("Update", "Delete", "Select");

        Expression tailed = only("UPDATE t SET a = 1 OPTION (MAXDOP 1)", "tsql");
        assertThat(tailed).isInstanceOf(Update.class);
        assertThat(tailed.node("unread")).isInstanceOf(Command.class);
        assertThat(tailed.end()).isEqualTo("UPDATE t SET a = 1 OPTION (MAXDOP 1)".length());

        Expression outfile = only("SELECT a INTO OUTFILE '/tmp/x' FROM t", "mysql");
        assertThat(outfile).isInstanceOf(Select.class);
        assertThat(outfile.node("unread").string("this")).isEqualTo("INTO OUTFILE '/tmp/x' FROM t");
    }

    @Test
    @DisplayName("질의만 받는 길은 그대로다 — 쓰기 문장은 여전히 문법 오류다")
    void queryPathStillRefusesWrites() {
        assertThatThrownBy(() -> SqlAst.parseOne("DELETE FROM t", Dialect.of("postgres")))
                .isInstanceOf(ParseException.class);
        assertThat(only("SELECT a AS set FROM t", "postgres")).isInstanceOf(Select.class);
    }
}
