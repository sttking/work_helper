package com.daquv.quvi.service.sql.analyze;

import com.daquv.quvi.service.sql.analyze.WriteBreakdown.Statement;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 쓰기를 승인할 사람이 보는 분해는 대상·닿는 행·값·DB 밖의 효과·권한 변경을 빠짐없이 싣고, 읽지 못한 것은
 * 원문 그대로 남기며 부분임을 알린다. 사실 하나가 빠진 분해로는 사람이 그 쓰기를 모르는 채 승인한다.
 *
 * Rule: QB-C12
 */
@DisplayName("쓰기 분해")
class WriteBreakdownTest {

    private static Statement only(String sql, String dialect) {
        WriteBreakdown breakdown = WriteBreakdown.extract(sql, dialect);
        assertThat(breakdown.statements()).as(sql).hasSize(1);
        return breakdown.statements().get(0);
    }

    private static Statement only(String sql) {
        return only(sql, "postgres");
    }

    @Test
    @DisplayName("UPDATE — 대상, 술어마다 한 자리인 조건, SET 값, 닿는 테이블(하위 질의 포함)")
    void update() {
        Statement update = only("UPDATE s.orders SET status = 'done', amount = amount * 2"
                + " WHERE region = 'east' AND id IN (SELECT order_id FROM s.flags) AND (a = 1 OR b = 2)");

        assertThat(update.action()).isEqualTo("UPDATE");
        assertThat(update.targets()).containsExactly("s.orders");
        assertThat(update.filters()).hasSize(3);
        assertThat(update.filters().get(0)).containsEntry("column", "region").containsEntry("op", "EQ")
                .containsEntry("literals", List.of("east")).containsEntry("clause", "where");
        assertThat(update.filters().get(1)).containsEntry("raw_sql", "id IN (SELECT order_id FROM s.flags)");
        assertThat(update.filters().get(2)).containsEntry("raw_sql", "a = 1 OR b = 2");
        assertThat(update.everyRow()).isFalse();
        assertThat(update.values()).containsExactly(
                Map.of("column", "status", "value", "done", "literal", true),
                Map.of("column", "amount", "value", "amount * 2"));
        assertThat(update.touchedTables()).containsExactly("s.orders", "s.flags");
        assertThat(update.tablesKnown()).isTrue();
        assertThat(update.partial()).isFalse();
    }

    @Test
    @DisplayName("조건 없는 DELETE·UPDATE 와 TRUNCATE 는 모든 행에 닿는다 — 조인 조건이 있으면 아니다")
    void everyRow() {
        assertThat(only("DELETE FROM t").everyRow()).isTrue();
        assertThat(only("UPDATE t SET a = 1").everyRow()).isTrue();
        assertThat(only("TRUNCATE TABLE a, b").everyRow()).isTrue();
        assertThat(only("TRUNCATE TABLE a, b").targets()).containsExactly("a", "b");
        assertThat(only("DELETE FROM t WHERE a = 1").everyRow()).isFalse();

        Statement joined = only("UPDATE t1 JOIN t2 ON t1.id = t2.id SET t1.a = t2.a", "mysql");
        assertThat(joined.everyRow()).isFalse();
        assertThat(joined.filters()).singleElement().satisfies(filter -> assertThat(filter).containsEntry("clause", "join"));
        assertThat(joined.targets()).containsExactly("t1");
    }

    @Test
    @DisplayName("행 수 제한이 있는 DELETE·UPDATE 는 모든 행이 아니고, 제한과 정렬이 닿는 행의 사실로 실린다")
    void rowLimitIsNotEveryRow() {
        Statement limited = only("DELETE FROM t LIMIT 100", "mysql");
        assertThat(limited.everyRow()).isFalse();
        assertThat(limited.filters()).containsExactly(Map.of("clause", "limit", "raw_sql", "LIMIT 100"));

        Statement ordered = only("UPDATE t SET a = 1 ORDER BY id LIMIT 1", "mysql");
        assertThat(ordered.everyRow()).isFalse();
        assertThat(ordered.filters()).containsExactly(
                Map.of("clause", "order", "raw_sql", "ORDER BY id"),
                Map.of("clause", "limit", "raw_sql", "LIMIT 1"));

        Statement top = only("DELETE TOP (10) FROM t", "tsql");
        assertThat(top.everyRow()).isFalse();
        assertThat(top.filters()).singleElement().satisfies(filter -> assertThat(filter).containsEntry("clause", "top"));

        Statement offset = only("DELETE FROM t LIMIT 10, 20", "mysql");
        assertThat(offset.filters()).hasSize(1);

        assertThat(only("DELETE FROM t ORDER BY id", "mysql").everyRow()).isTrue();
    }

    @Test
    @DisplayName("INSERT … VALUES — 컬럼과 행. 행은 20 개까지 싣고 전체 개수를 단다")
    void insertValues() {
        StringBuilder rows = new StringBuilder();
        for (int row = 0; row < 25; row++) {
            rows.append(row == 0 ? "" : ", ").append("(").append(row).append(", 'n").append(row).append("')");
        }
        Statement insert = only("INSERT INTO t (id, name) VALUES " + rows);

        assertThat(insert.action()).isEqualTo("INSERT");
        assertThat(insert.targets()).containsExactly("t");
        Map<String, Object> values = insert.values().get(0);
        assertThat(values).containsEntry("columns", List.of("id", "name")).containsEntry("row_count", 25);
        assertThat((List<?>) values.get("rows")).hasSize(WriteBreakdown.ROWS_LISTED)
                .first().isEqualTo(List.of("0", "'n0'"));
    }

    @Test
    @DisplayName("INSERT … SELECT — 그 질의의 분해가 함께 오고, 읽는 테이블도 닿는 테이블이다")
    void insertSelect() {
        Statement insert = only("WITH recent AS (SELECT * FROM events WHERE day > 3)"
                + " INSERT INTO archive (id) SELECT id FROM recent WHERE kind = 'x'");

        assertThat(insert.targets()).containsExactly("archive");
        assertThat(insert.values()).containsExactly(Map.of("columns", List.of("id")));
        assertThat(insert.insertQuery()).isNotNull();
        assertThat((List<?>) insert.insertQuery().get("filters")).isNotEmpty();
        assertThat(insert.touchedTables()).containsExactlyInAnyOrder("archive", "events");
    }

    @Test
    @DisplayName("분해가 나오지 않은 원본 질의는 원문 조각으로 남고 partial 이 선다 — 닿는 테이블은 다 읽었다")
    void queryWithoutBreakdownStaysVisible() {
        Statement values = only("CREATE TABLE t AS VALUES (1), (2)");
        assertThat(values.insertQuery()).isNull();
        assertThat(values.rawEntries()).containsExactly("VALUES (1), (2)");
        assertThat(values.partial()).isTrue();
        assertThat(values.touchedTables()).containsExactly("t");
        assertThat(values.tablesKnown()).isTrue();

        // 갈래가 많은 집합 연산 — 분해로든 원문으로든 가져오는 행의 질의가 보인다.
        String query = String.join(" UNION ALL ", Collections.nCopies(13, "SELECT id FROM s WHERE x = 1"));
        for (String write : List.of("INSERT INTO t ", "CREATE TABLE t AS ")) {
            assertThat(only(write + query)).as(write).satisfiesAnyOf(
                    statement -> assertThat(statement.insertQuery()).isNotNull(),
                    statement -> {
                        assertThat(statement.rawEntries()).containsExactly(query);
                        assertThat(statement.partial()).isTrue();
                    });
        }

        assertThat(only("CREATE TABLE t AS TABLE s").rawEntries()).hasSize(1);
        assertThat(only("INSERT INTO t SELECT * FROM s").partial()).isFalse();
    }

    @Test
    @DisplayName("쓰기가 읽는 SELECT(FROM·USING 의 파생 테이블, 앞선 WITH)의 조건은 원문 조각으로 보이고 partial 이 선다")
    void readSourceConditionsStayVisible() {
        String derived = "SELECT id FROM s WHERE x = 1";
        for (String sql : List.of(
                "UPDATE t SET a = 1 FROM (" + derived + ") d WHERE t.id = d.id",
                "WITH c AS (" + derived + ") UPDATE t SET a = 1 FROM c WHERE t.id = c.id",
                "DELETE FROM t USING (" + derived + ") d WHERE t.id = d.id",
                "MERGE INTO t USING (" + derived + ") d ON t.id = d.id WHEN MATCHED THEN UPDATE SET a = 1",
                "WITH c AS (" + derived + ") INSERT INTO t SELECT id FROM c")) {
            Statement write = only(sql);
            assertThat(write.rawEntries()).as(sql).containsExactly(derived);
            assertThat(write.partial()).as(sql).isTrue();
            assertThat(write.tablesKnown()).as(sql).isTrue();
        }

        Statement plain = only("UPDATE t SET a = 1 FROM (SELECT id FROM s) d WHERE t.id = d.id");
        assertThat(plain.rawEntries()).isEmpty();
        assertThat(plain.partial()).isFalse();

        // WHERE 안의 하위 질의는 이미 조건 조각에 원문으로 실려 두 번 나오지 않는다.
        Statement inWhere = only("DELETE FROM t WHERE id IN (SELECT id FROM s WHERE x = 1)");
        assertThat(inWhere.rawEntries()).isEmpty();
        assertThat(inWhere.partial()).isFalse();
    }

    @Test
    @DisplayName("ON CONFLICT · ON DUPLICATE KEY — 충돌 때 바꾸는 값")
    void conflict() {
        Statement upsert = only("INSERT INTO t (a, b) VALUES (1, 2) ON CONFLICT (a) DO UPDATE SET b = 3 WHERE t.b < 3");
        assertThat(upsert.values()).contains(Map.of("on_conflict", "DO UPDATE", "column", "b", "value", "3", "literal", true));
        assertThat(upsert.filters()).singleElement().satisfies(filter -> assertThat(filter).containsEntry("clause", "on_conflict"));

        Statement duplicate = only("INSERT INTO t (a) VALUES (1) ON DUPLICATE KEY UPDATE a = a + 1", "mysql");
        assertThat(duplicate.values()).contains(Map.of("on_conflict", "ON DUPLICATE KEY UPDATE", "column", "a", "value", "a + 1"));
    }

    @Test
    @DisplayName("MERGE — 대상, ON 조건, 갈래마다의 동작과 값, 소스도 닿는 테이블이다")
    void merge() {
        Statement merge = only("MERGE INTO t USING s ON t.id = s.id"
                + " WHEN MATCHED AND s.gone = 1 THEN DELETE"
                + " WHEN MATCHED THEN UPDATE SET a = s.a"
                + " WHEN NOT MATCHED THEN INSERT (id, a) VALUES (s.id, s.a)");

        assertThat(merge.targets()).containsExactly("t");
        assertThat(merge.filters()).singleElement().satisfies(filter -> assertThat(filter).containsEntry("clause", "on"));
        assertThat(merge.values()).containsExactly(
                Map.of("when", "MATCHED AND s.gone = 1", "action", "DELETE"),
                Map.of("when", "MATCHED", "column", "a", "value", "s.a"),
                Map.of("when", "NOT MATCHED", "action", "INSERT", "columns", List.of("id", "a"),
                        "rows", List.of(List.of("s.id", "s.a")), "row_count", 1));
        assertThat(merge.touchedTables()).containsExactly("t", "s");
    }

    @Test
    @DisplayName("여러 문장 — 문장마다 하나씩 순서대로, 닿는 테이블은 합친다")
    void severalStatements() {
        WriteBreakdown breakdown = WriteBreakdown.extract(
                "DELETE FROM a WHERE x = 1; INSERT INTO b SELECT * FROM c;\nDROP TABLE d", "postgres");

        assertThat(breakdown.statements()).extracting(Statement::action)
                .containsExactly("DELETE", "INSERT", "DROP TABLE");
        assertThat(breakdown.statements()).extracting(Statement::sql)
                .containsExactly("DELETE FROM a WHERE x = 1", "INSERT INTO b SELECT * FROM c", "DROP TABLE d");
        assertThat(breakdown.touchedTables()).containsExactly("a", "b", "c", "d");
        assertThat(breakdown.partial()).isFalse();
        assertThat(breakdown.tablesKnown()).isTrue();

        List<Statement> batch = WriteBreakdown.extract("UPDATE t SET a = 1 DELETE FROM u", "tsql").statements();
        assertThat(batch).extracting(Statement::sql).containsExactly("UPDATE t SET a = 1", "DELETE FROM u");
    }

    @Test
    @DisplayName("DB 밖의 효과 — SX-C5 함수 호출, 서버 파일·셸·확장·외부 연결에 닿는 문장")
    void outsideEffects() {
        Statement select = only("SELECT pg_read_file('/etc/hosts')");
        assertThat(select.action()).isEqualTo("SELECT");
        assertThat(select.reason()).isNotBlank();
        assertThat(select.outsideEffects()).containsExactly("pg_read_file() reads server files");

        assertThat(only("INSERT INTO t SELECT * FROM url('http://x/y.csv', CSV)", "clickhouse").outsideEffects())
                .singleElement().asString().startsWith("url() makes the DB server read");
        assertThat(only("CREATE EXTENSION IF NOT EXISTS dblink").outsideEffects())
                .containsExactly("CREATE EXTENSION loads extension code into the DB server");
        assertThat(only("CREATE DATABASE LINK l CONNECT TO u IDENTIFIED BY p USING 'remote'", "oracle").outsideEffects())
                .containsExactly("CREATE DATABASE LINK connects to another database");
        assertThat(only("CREATE TABLE t (a UInt8) ENGINE = URL('http://x', CSV)", "clickhouse").outsideEffects())
                .isNotEmpty();
        assertThat(only("ATTACH 'other.db' AS other", "duckdb").outsideEffects())
                .containsExactly("ATTACH opens another database file");

        Statement copy = only("COPY t TO PROGRAM 'gzip > /tmp/t.gz'");
        assertThat(copy.outsideEffects()).containsExactly("COPY … PROGRAM runs a shell command on the DB server");
        assertThat(copy.rawEntries()).containsExactly("COPY t TO PROGRAM 'gzip > /tmp/t.gz'");
        assertThat(copy.partial()).isTrue();

        assertThat(only("LOAD DATA INFILE '/tmp/x.csv' INTO TABLE t", "mysql").outsideEffects())
                .containsExactly("LOAD DATA reads a file into a table");
        assertThat(only("SELECT a INTO OUTFILE '/tmp/x' FROM t", "mysql").outsideEffects())
                .containsExactly("SELECT … INTO OUTFILE writes a server file");
        assertThat(only("EXEC master..xp_cmdshell 'dir'", "tsql").outsideEffects())
                .contains("xp_cmdshell runs a shell command on the DB server");
        assertThat(only("BULK INSERT t FROM 'c:\\x.csv'", "tsql").outsideEffects())
                .containsExactly("BULK INSERT reads a server file into a table");
    }

    @Test
    @DisplayName("DB 밖에 닿는 것을 바꾸는 ALTER 도 만들 때와 같은 사실을 싣는다 — 옵션과 철자가 같은 컬럼은 아니다")
    void alterationsReachOutside() {
        assertThat(only("ALTER SERVER f OPTIONS (SET host 'other')").outsideEffects())
                .containsExactly("ALTER SERVER connects the DB to an outside server");
        assertThat(only("ALTER EXTENSION postgis UPDATE").outsideEffects())
                .containsExactly("ALTER EXTENSION loads extension code into the DB server");
        assertThat(only("ALTER STAGE s SET URL='s3://b/x'", "snowflake").outsideEffects())
                .contains("ALTER STAGE points at outside file storage");
        assertThat(only("ALTER FOREIGN TABLE t OPTIONS (SET table_name 'x')").outsideEffects())
                .containsExactly("ALTER FOREIGN TABLE reads data kept outside the DB");
        assertThat(only("ALTER TABLE t SET LOCATION 's3://b/x'").outsideEffects())
                .containsExactly("ALTER TABLE LOCATION points outside the DB: SET LOCATION 's3://b/x'");
        assertThat(only("ALTER TABLE t DEFAULT DIRECTORY d", "oracle").outsideEffects()).hasSize(1);
        assertThat(only("ALTER TABLE t LOCATION ('x.csv')", "oracle").outsideEffects()).hasSize(1);
        assertThat(only("ALTER TABLE t CONNECTION='mysql://h/d/t'", "mysql").outsideEffects()).hasSize(1);
        assertThat(only("ALTER TABLE t ENGINE=FEDERATED", "mysql").outsideEffects()).hasSize(1);

        for (String sql : List.of("ALTER TABLE t ADD COLUMN url text, DROP COLUMN location",
                "ALTER TABLE t RENAME COLUMN a TO server", "ALTER TABLE t ADD CONSTRAINT c CHECK (url = 'x')")) {
            assertThat(only(sql).outsideEffects()).as(sql).isEmpty();
        }
        assertThat(only("ALTER TABLE t ADD INDEX location (location)", "mysql").outsideEffects()).isEmpty();
        assertThat(only("ALTER TABLE t UPDATE a = 1, url = 'x' WHERE id = 1", "clickhouse").outsideEffects()).isEmpty();
        assertThat(only("ALTER TABLE t ADD COLUMN engine String", "clickhouse").outsideEffects()).isEmpty();
    }

    @Test
    @DisplayName("권한 — 부여·회수, 사용자·역할, 신원 전환, 소유자 변경, 정의자 권한 함수, 트리거")
    void permission() {
        Statement grant = only("GRANT SELECT, INSERT ON TABLE s.t TO bob WITH GRANT OPTION");
        assertThat(grant.action()).isEqualTo("GRANT");
        assertThat(grant.targets()).containsExactly("s.t");
        assertThat(grant.permission()).containsExactly("grants SELECT, INSERT on TABLE s.t to bob WITH GRANT OPTION");
        assertThat(grant.touchedTables()).containsExactly("s.t");

        assertThat(only("GRANT SELECT ON ALL TABLES IN SCHEMA s TO r").tablesKnown()).isFalse();
        assertThat(only("REVOKE r FROM bob").permission()).containsExactly("revokes r from bob");
        assertThat(only("CREATE USER 'bob'@'%' IDENTIFIED BY 'x'", "mysql").permission()).hasSize(1);
        assertThat(only("DROP ROLE r").permission()).containsExactly("drops role r");
        assertThat(only("SET ROLE admin").permission()).containsExactly("switches the session identity: SET ROLE admin");
        assertThat(only("EXECUTE AS USER = 'bob'", "tsql").permission()).hasSize(1);
        assertThat(only("USE ROLE admin").permission()).containsExactly("switches the session identity: USE ROLE admin");
        assertThat(only("USE SECONDARY ROLES ALL").permission())
                .containsExactly("switches the session identity: USE SECONDARY ROLES ALL");
        assertThat(only("USE analytics").permission()).isEmpty();
        assertThat(only("ALTER TABLE t OWNER TO bob").permission()).containsExactly("changes the owner of t: OWNER TO bob");

        Statement definer = only("CREATE FUNCTION f() RETURNS int LANGUAGE sql SECURITY DEFINER AS 'select 1'");
        assertThat(definer.permission()).containsExactly("CREATE FUNCTION f runs with its owner's privileges (SECURITY DEFINER)");
        assertThat(definer.partial()).isTrue();

        assertThat(only("CREATE TRIGGER trg AFTER INSERT ON t FOR EACH ROW EXECUTE FUNCTION f()").permission())
                .anySatisfy(fact -> assertThat(fact).startsWith("trigger trg"));
    }

    @Test
    @DisplayName("동적 SQL·프로시저 호출·절차 블록은 원문 그대로 남고, 닿는 테이블을 모른다")
    void dynamicSqlStaysRaw() {
        for (Map.Entry<String, String> sample : Map.of(
                "EXECUTE 'DELETE FROM ' || tbl", "postgres",
                "EXEC sp_executesql @stmt", "tsql",
                "EXEC(@s)", "tsql",
                "PREPARE stmt FROM @q", "mysql",
                "CALL purge_old(30)", "mysql",
                "DECLARE @n INT", "tsql").entrySet()) {
            Statement statement = only(sample.getKey(), sample.getValue());
            assertThat(statement.rawEntries()).as(sample.getKey()).containsExactly(sample.getKey());
            assertThat(statement.partial()).as(sample.getKey()).isTrue();
            assertThat(statement.tablesKnown()).as(sample.getKey()).isFalse();
        }
    }

    @Test
    @DisplayName("함수 호출로 돌리는 SQL 문자열도 동적 SQL 이다 — 그 호출이 원문 그대로 남고 부분이다")
    void sqlStringCallsStayRaw() {
        for (List<String> sample : List.of(
                List.of("SELECT dblink_exec('dbname=x', 'DELETE FROM t')", "postgres",
                        "dblink_exec('dbname=x', 'DELETE FROM t')"),
                List.of("INSERT INTO log (r) SELECT dblink_exec('dbname=x', 'DELETE FROM t')", "postgres",
                        "dblink_exec('dbname=x', 'DELETE FROM t')"),
                List.of("SELECT query_to_xml('SELECT * FROM t', true, false, '')", "postgres",
                        "query_to_xml('SELECT * FROM t', true, false, '')"),
                List.of("SELECT table_to_xml('t', true, false, '')", "postgres",
                        "table_to_xml('t', true, false, '')"),
                List.of("SELECT * FROM OPENQUERY(srv, 'SELECT * FROM t')", "tsql",
                        "OPENQUERY(srv, 'SELECT * FROM t')"),
                List.of("SELECT DBMS_XMLGEN.GETXML('SELECT * FROM t') FROM dual", "oracle",
                        "DBMS_XMLGEN.GETXML('SELECT * FROM t')"),
                List.of("SELECT * FROM query('SELECT * FROM t')", "duckdb", "query('SELECT * FROM t')"))) {
            String sql = sample.get(0);
            Statement statement = only(sql, sample.get(1));
            assertThat(statement.rawEntries()).as(sql).containsExactly(sample.get(2));
            assertThat(statement.partial()).as(sql).isTrue();
            assertThat(statement.tablesKnown()).as(sql).isFalse();
            assertThat(statement.outsideEffects()).as(sql).isNotEmpty();
        }

        // 통째로 못 읽은 문장 안의 호출은 그 문장째 원문이다 — 같은 글을 두 번 싣지 않는다.
        String unread = "SELECT * FROM dblink('dbname=x', 'DELETE FROM t') AS r(a int)";
        assertThat(only(unread).rawEntries()).containsExactly(unread);
    }

    @Test
    @DisplayName("읽은 문장 뒤의 못 읽은 토막과 MERGE 의 못 읽은 갈래는 그 자리만 원문이다")
    void unreadPartsStayVerbatim() {
        Statement tailed = only("UPDATE t SET a = 1 WHERE b = 2 OPTION (MAXDOP 1)", "tsql");
        assertThat(tailed.targets()).containsExactly("t");
        assertThat(tailed.rawEntries()).containsExactly("OPTION (MAXDOP 1)");
        assertThat(tailed.partial()).isTrue();
        assertThat(tailed.tablesKnown()).isFalse();

        Statement merge = only("MERGE INTO t USING s ON t.id = s.id WHEN NOT MATCHED THEN INSERT (id) SELECT 1"
                + " WHEN MATCHED THEN UPDATE SET a = s.a", "oracle");
        assertThat(merge.rawEntries()).containsExactly("INSERT (id) SELECT 1");
        assertThat(merge.values()).containsExactly(Map.of("when", "MATCHED", "column", "a", "value", "s.a"));
    }

    @Test
    @DisplayName("통째로 못 읽은 글은 문장 하나, 동작 없음, 원문 하나다")
    void unreadableText() {
        for (String text : List.of("DO $$ BEGIN DELETE FROM t; END $$", "UPDATE t SET a = 'unterminated")) {
            WriteBreakdown breakdown = WriteBreakdown.extract(text, "postgres");
            assertThat(breakdown.statements()).singleElement().satisfies(statement -> {
                assertThat(statement.action()).isNull();
                assertThat(statement.rawEntries()).containsExactly(text);
                assertThat(statement.partial()).isTrue();
                assertThat(statement.tablesKnown()).isFalse();
            });
        }
        assertThat(WriteBreakdown.extract("DELETE FROM t", "no-such-dialect").statements())
                .singleElement().satisfies(statement -> assertThat(statement.action()).isNull());
    }

    @Test
    @DisplayName("닿는 테이블 — 별칭은 테이블로 풀고 CTE 이름은 빼며, 이름을 말하지 않고 넓게 닿으면 모른다고 한다")
    void touchedTables() {
        Statement aliased = only("UPDATE x SET a = u.a FROM t AS x JOIN u ON x.id = u.id", "tsql");
        assertThat(aliased.targets()).containsExactly("t");
        assertThat(aliased.touchedTables()).containsExactlyInAnyOrder("t", "u");

        Statement audited = only("DELETE FROM t OUTPUT deleted.* INTO dbo.audit WHERE a = 1", "tsql");
        assertThat(audited.targets()).containsExactly("t", "dbo.audit");
        assertThat(audited.touchedTables()).containsExactlyInAnyOrder("t", "dbo.audit");
        assertThat(audited.partial()).isFalse();

        assertThat(only("CREATE VIEW v AS SELECT * FROM secret_t").touchedTables()).containsExactly("v", "secret_t");
        assertThat(only("DROP SCHEMA s CASCADE").tablesKnown()).isFalse();
        assertThat(only("TRUNCATE t CASCADE").tablesKnown()).isFalse();
        assertThat(only("TRUNCATE TABLE a, s.b").touchedTables()).containsExactly("a", "s.b");
        assertThat(only("CREATE TABLE copied AS TABLE secret_t").tablesKnown()).isFalse();
        assertThat(only("CREATE VIEW v AS TABLE secret_t").tablesKnown()).isFalse();
        assertThat(only("CREATE TABLE copied AS EXECUTE p").tablesKnown()).isFalse();
        assertThat(only("SET search_path TO other").tablesKnown()).isFalse();
        assertThat(only("SELECT * FROM dblink('dbname=x', 'select 1') AS r(a int)").tablesKnown()).isFalse();
        assertThat(only("CREATE TABLE t (a INT REFERENCES p (id))").touchedTables()).containsExactly("t", "p");
    }

    @Test
    @DisplayName("SET 컬럼에 테이블 한정자가 붙어도 대상은 실행되는 테이블이다 — 스키마가 적혔으면 스키마까지")
    void qualifiedSetColumnsKeepWrittenTable() {
        assertThat(only("UPDATE s.orders SET orders.status = 'done'", "mysql").targets()).containsExactly("s.orders");
        assertThat(only("UPDATE s.orders o SET o.status = 'done'", "mysql").targets()).containsExactly("s.orders");
        assertThat(only("UPDATE s.orders JOIN p.customers ON orders.cid = customers.id"
                + " SET orders.status = 'done', customers.n = 1", "mysql").targets())
                .containsExactly("s.orders", "p.customers");
    }

    @Test
    @DisplayName("정의 — 종류까지 붙은 동작, 정의한 컬럼, CREATE TABLE … AS 의 질의 분해, ALTER 의 변경")
    void definitions() {
        Statement table = only("CREATE TABLE t (id INT PRIMARY KEY, name TEXT NOT NULL)");
        assertThat(table.action()).isEqualTo("CREATE TABLE");
        assertThat(table.values()).containsExactly(
                Map.of("column", "id", "definition", "INT PRIMARY KEY"),
                Map.of("column", "name", "definition", "TEXT NOT NULL"));
        assertThat(table.partial()).isFalse();

        Statement ctas = only("CREATE TABLE t AS SELECT a, count(*) FROM u GROUP BY a");
        assertThat(ctas.insertQuery()).containsKey("group_by");
        assertThat(ctas.touchedTables()).containsExactly("t", "u");

        Statement alter = only("ALTER TABLE t ADD COLUMN c INT, DROP COLUMN d");
        assertThat(alter.action()).isEqualTo("ALTER TABLE");
        assertThat(alter.values()).containsExactly(Map.of("change", "ADD COLUMN c INT"), Map.of("change", "DROP COLUMN d"));

        assertThat(only("CREATE INDEX i ON t (a)").targets()).containsExactly("i", "t");
        assertThat(only("COMMIT").partial()).isFalse();
    }

    @Test
    @DisplayName("wire — 빈 목록·null 은 빼고, every_row 는 참일 때만, partial 은 늘 싣는다")
    void wire() {
        Map<String, Object> wire = WriteBreakdown.extract("DELETE FROM t; GRANT SELECT ON t TO bob", "postgres").toWire();

        assertThat(wire).containsOnlyKeys("statements", "partial").containsEntry("partial", false);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> statements = (List<Map<String, Object>>) wire.get("statements");
        assertThat(statements.get(0)).containsOnlyKeys("action", "target", "every_row", "partial")
                .containsEntry("every_row", true);
        assertThat(statements.get(1)).containsOnlyKeys("action", "target", "permission", "partial");
    }
}
