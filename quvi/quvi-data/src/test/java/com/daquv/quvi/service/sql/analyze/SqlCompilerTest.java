package com.daquv.quvi.service.sql.analyze;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — SQL 편집기가 사용자 SQL 을 실행하기 전에 통과해야 하는 문.
 *
 * <p>여기서 통과시키면 그 SQL 은 실제로 실행된다. 그래서 잠그는 것은 "무엇을 통과시키는가" 가
 * 아니라 <b>무엇을 막는가</b> 다 — 쓰기 문장 · 여러 문장 · 읽을 수 없는 문장 · 조회 모양으로 잠그거나
 * 상태를 바꾸는 문장(잠금 절·잠금 힌트·부작용 내장 함수·MySQL 실행 주석). 하나라도 새면 편집기가 곧 쓰기
 * 통로가 된다.
 *
 * Rule: PX-A5, SX-C3, SX-C5
 */
@DisplayName("SQL 컴파일 — 실행 전 문법·읽기전용 게이트")
class SqlCompilerTest {

    private static SqlCompiler.Compilation compile(String sql) {
        return SqlCompiler.compile(sql, "postgres");
    }

    /** 호출자({@code DbBrowseService.requireSelectOnly})가 실제로 세우는 판정. */
    private static boolean passesTheGate(SqlCompiler.Compilation compilation) {
        return compilation.valid()
                && Integer.valueOf(1).equals(compilation.statementCount())
                && Boolean.TRUE.equals(compilation.readOnly());
    }

    /**
     * 백슬래시 이스케이프·겹치는 블록 주석은 방언마다 다르다. DB 가 그렇게 읽지 않는 방언에서 그렇게 읽으면 DB 가 실행할
     * 글이 문자열·주석 안으로 숨어, 이 판정과 Access Rule 이 그 글을 못 본다.
     */
    @Nested
    @DisplayName("방언마다 다른 문자열·주석 규칙")
    class LexicalRulesFollowTheDialect {

        private static final String BACKSLASH = "SELECT '\\'; DELETE FROM t; --'";
        private static final String NESTED = "SELECT /* /* */ salary FROM hr.salary -- */ 1 FROM dual";

        @Test
        @DisplayName("백슬래시를 글자로 읽는 방언에서는 따옴표 뒤의 문장이 드러나 한 문장으로 통과하지 않는다")
        void backslashIsALetterWhereTheDbReadsItAsALetter() {
            for (String dialect : List.of("postgres", "tsql", "oracle", "sqlite", "duckdb")) {
                assertThat(passesTheGate(SqlCompiler.compile(BACKSLASH, dialect))).as(dialect).isFalse();
            }
        }

        @Test
        @DisplayName("백슬래시를 이스케이프로 읽는 방언에서는 그 글이 문자열 하나다")
        void backslashEscapesWhereTheDbEscapes() {
            for (String dialect : List.of("mysql", "bigquery")) {
                assertThat(passesTheGate(SqlCompiler.compile(BACKSLASH, dialect))).as(dialect).isTrue();
            }
        }

        @Test
        @DisplayName("PostgreSQL 의 E'…' 는 안에서만 백슬래시가 이스케이프라 정상 질의가 통과하고 숨은 문장이 없다")
        void postgresEscapeStringsAreOneLiteral() {
            for (String sql : List.of(
                    "SELECT string_agg(x, E'\\n') FROM t",
                    "SELECT replace(a, e'\\t', ' ') FROM t",
                    "SELECT E'it\\'s' AS s",
                    "SELECT E'\\'; DELETE FROM t; --'")) {
                assertThat(passesTheGate(SqlCompiler.compile(sql, "postgres"))).as(sql).isTrue();
            }
        }

        @Test
        @DisplayName("PostgreSQL 의 E'…' 안 이스케이프된 백슬래시 뒤의 따옴표가 문자열을 닫고 뒤의 문장이 드러난다")
        void postgresEscapedBackslashStillClosesTheLiteral() {
            assertThat(passesTheGate(SqlCompiler.compile("SELECT E'a\\\\'; DELETE FROM t; --'", "postgres")))
                    .isFalse();
        }

        @Test
        @DisplayName("큰따옴표 문자열 안의 \\\" 도 이스케이프라서, 그 뒤에 숨긴 문장이 문자열 안으로 읽히지 않는다")
        void backslashEscapesInDoubleQuotedStrings() {
            String script = "SELECT \"a\\\" AS \" ; DROP TABLE d.t ; -- \"";
            String call = "SELECT \"a\\\" AS \" , GET_LOCK('k',60) , 1 -- \"";
            for (String dialect : List.of("mysql", "bigquery", "databricks")) {
                assertThat(passesTheGate(SqlCompiler.compile(script, dialect))).as(dialect).isFalse();
            }
            assertThat(passesTheGate(SqlCompiler.compile(call, "mysql"))).isFalse();
        }

        @Test
        @DisplayName("MySQL 은 -- 뒤가 공백일 때만 주석이라, 공백 없는 -- 뒤의 호출이 주석으로 사라지지 않는다")
        void mysqlDashDashIsACommentOnlyBeforeWhitespace() {
            String sql = "SELECT 1 --1 + GET_LOCK('k',60)";
            assertThat(passesTheGate(SqlCompiler.compile(sql, "mysql"))).isFalse();
            assertThat(passesTheGate(SqlCompiler.compile("SELECT 1 -- GET_LOCK('k',60)", "mysql"))).isTrue();
            assertThat(passesTheGate(SqlCompiler.compile("SELECT 1 --", "mysql"))).isTrue();
        }

        @Test
        @DisplayName("겹치지 않는 방언에서는 첫 닫음에서 주석이 끝나 그 뒤의 테이블이 보인다")
        void blockCommentsEndAtTheFirstCloseWhereTheyDoNotNest() {
            for (String dialect : List.of("oracle", "mysql")) {
                assertThat(SqlCompiler.compile(NESTED, dialect).outputColumns()).as(dialect).contains("salary");
            }
        }

        @Test
        @DisplayName("겹치는 방언에서는 깊이를 센다")
        void blockCommentsNestWhereTheDbNestsThem() {
            assertThat(SqlCompiler.compile(NESTED, "postgres").outputColumns()).doesNotContain("salary");
        }
    }

    @Nested
    @DisplayName("막는 것")
    class WhatItBlocks {

        @Test
        @DisplayName("쓰기·정의·권한·트랜잭션 문장은 문법 오류가 아니라 조회가 아니라고 답한다")
        void writeStatementsAreNotQueries() {
            for (String sql : List.of("DROP TABLE users", "DELETE FROM users",
                    "INSERT INTO t VALUES (1)", "UPDATE t SET a = 1", "TRUNCATE TABLE t",
                    "CREATE TABLE t (a INT)", "ALTER TABLE t ADD c INT", "GRANT SELECT ON t TO u",
                    "MERGE INTO t USING s ON x = y", "COMMIT", "CALL p()", "EXEC sp")) {
                SqlCompiler.Compilation compilation = compile(sql);

                // 사용자가 보는 이유가 달라진다 — "문법이 틀렸다" 가 아니라 "조회만 된다" 여야 한다.
                assertThat(compilation.valid()).as(sql).isTrue();
                assertThat(compilation.readOnly()).as(sql).isFalse();
                assertThat(compilation.statementType()).as(sql).isNotBlank();
                assertThat(passesTheGate(compilation)).as(sql).isFalse();
            }
        }

        @Test
        @DisplayName("쓰기로 읽은 문장은 그렇게 가른 SX-C3 의 줄을 함께 답한다")
        void aWriteNamesTheRowThatMadeItOne() {
            assertThat(compile("DELETE FROM t").row()).isEqualTo(2);
            assertThat(compile("SELECT a FROM t FOR UPDATE").row()).isEqualTo(3);
            assertThat(SqlCompiler.compile("SELECT /*! SLEEP(1) */ 1", "mysql").row()).isEqualTo(4);
            assertThat(compile("SELECT pg_terminate_backend(1)").row()).isEqualTo(5);
            assertThat(compile("SELECT a FROM t").row()).isZero();
        }

        /** 운영 DB 풀은 readOnly 가 아니라 이 판정이 유일한 방어선이다 — 새면 고객 테이블에 행 잠금이 걸린다. */
        @Test
        @DisplayName("잠금을 거는 SELECT 는 조회가 아니다 — 하위 질의·CTE 안의 잠금도")
        void lockingSelectsAreNotReadOnly() {
            for (String sql : List.of(
                    "SELECT a FROM t FOR UPDATE",
                    "SELECT a FROM t FOR SHARE",
                    "SELECT a FROM t FOR UPDATE OF a NOWAIT",
                    "SELECT a FROM t FOR UPDATE SKIP LOCKED",
                    "select a from t for update",
                    "WITH c AS (SELECT a FROM t FOR UPDATE) SELECT a FROM c",
                    "SELECT a FROM (SELECT a FROM t FOR UPDATE) s",
                    "SELECT a FROM u WHERE a IN (SELECT a FROM t FOR SHARE)",
                    "SELECT a FROM t UNION ALL SELECT a FROM u FOR UPDATE")) {
                SqlCompiler.Compilation compilation = compile(sql);

                assertThat(compilation.valid()).as(sql).isTrue();
                assertThat(compilation.readOnly()).as(sql).isFalse();
                assertThat(passesTheGate(compilation)).as(sql).isFalse();
            }
        }

        /** incident — 2026-12-23 (#13264) 읽을 테이블이 문장의 테이블 자리에 없는 함수가 조회로 통과해 그 테이블의 Access Rule 이 걸리지 않았다. */
        @Test
        @DisplayName("읽는 테이블이 문장에 보이지 않는 함수를 부르면 조회가 아니다 — Access Rule 이 그 읽기를 못 본다")
        void functionsThatReadUnseenTablesAreNotReadOnly() {
            for (String sql : List.of(
                    "SELECT table_to_xml('t', true, false, '')",
                    "SELECT TABLE_TO_XML('t', true, false, '')",
                    "SELECT table_to_xml_and_xmlschema('t', true, false, '')",
                    "SELECT pg_catalog.schema_to_xml('s', true, false, '')",
                    "SELECT database_to_xml(true, false, '')",
                    "SELECT cursor_to_xml('c', 10, true, false, '')",
                    "SELECT a FROM t WHERE table_to_xml('t', true, false, '') IS NOT NULL")) {
                SqlCompiler.Compilation compilation = SqlCompiler.compile(sql, "postgres");

                assertThat(compilation.valid()).as(sql).isTrue();
                assertThat(compilation.readOnly()).as(sql).isFalse();
                assertThat(passesTheGate(compilation)).as(sql).isFalse();
            }
        }

        /** 운영 DB 풀은 readOnly 가 아니라 SELECT 안에서 부른 함수도 그대로 DB 를 바꾼다. */
        @Test
        @DisplayName("SELECT 안에서 DB·session·밖의 상태를 바꾸는 내장 함수를 부르면 조회가 아니다")
        void sideEffectFunctionsAreNotReadOnly() {
            Map<String, List<String>> byDialect = Map.of(
                    "postgres", List.of(
                            "SELECT nextval('s')",
                            "SELECT NEXTVAL('s')",
                            "SELECT pg_catalog.nextval('s')",
                            "SELECT setval('s', 1)",
                            "SELECT pg_terminate_backend(123)",
                            "SELECT pg_cancel_backend(123)",
                            "SELECT set_config('search_path', 'x', false)",
                            "SELECT dblink_exec('c', 'DELETE FROM t')",
                            "SELECT * FROM dblink('c', 'DELETE FROM t RETURNING 1') r",
                            "SELECT lo_import('/etc/passwd')",
                            "SELECT lo_unlink(1)",
                            "SELECT pg_advisory_lock(1)",
                            "SELECT pg_try_advisory_xact_lock(1)",
                            "SELECT pg_reload_conf()",
                            "SELECT pg_switch_wal()",
                            "SELECT pg_file_sync('f')",
                            "SELECT pg_file_write('f', 'x', false)",
                            "SELECT pg_copy_physical_replication_slot('a', 'b')",
                            "SELECT * FROM pg_copy_logical_replication_slot('a', 'b')",
                            "SELECT pg_log_standby_snapshot()",
                            "SELECT pg_sync_replication_slots()",
                            "SELECT * FROM pg_logical_slot_peek_changes('s', NULL, NULL)",
                            "SELECT * FROM pg_logical_slot_peek_binary_changes('s', NULL, NULL)",
                            "SELECT pg_xlog_replay_pause()",
                            "SELECT pg_xlog_replay_resume()",
                            "SELECT a FROM t WHERE nextval('s') > 0",
                            "WITH c AS (SELECT nextval('s') AS n) SELECT n FROM c",
                            "SELECT a FROM t UNION ALL SELECT pg_terminate_backend(1)",
                            "SELECT query_to_xml('select nextval(''s'')', true, true, '')",
                            "SELECT query_to_xml_and_xmlschema('select 1', true, true, '')",
                            "SELECT query_to_xmlschema('select 1', true, true, '')",
                            // 읽을 테이블이 문자열 인자에만 있어 Access Rule 이 걸리지 않는다
                            "SELECT table_to_xml('emp_info', true, false, '')",
                            "SELECT table_to_xml_and_xmlschema('emp_info', true, false, '')",
                            "SELECT pg_catalog.schema_to_xml('public', true, false, '')",
                            "SELECT database_to_xml(true, false, '')",
                            "SELECT cursor_to_xml('c', 10, true, false, '')",
                            "SELECT pg_read_file('/etc/passwd')",
                            "SELECT pg_read_binary_file('/etc/passwd')",
                            "SELECT * FROM pg_ls_dir('.')",
                            "SELECT * FROM pg_ls_logdir()",
                            "SELECT * FROM pg_stat_file('f')",
                            "SELECT lowrite(1, 'x')",
                            "SELECT lo_open(1, 131072)",
                            "SELECT pg_logical_emit_message(true, 'p', 'm')",
                            "SELECT pg_stat_statements_reset()",
                            "SELECT pg_export_snapshot()",
                            "SELECT pg_log_backend_memory_contexts(1)",
                            "SELECT content FROM http_get('http://x.example/')",
                            "SELECT http_post('http://x.example/', 'a', 'text/plain')",
                            "SELECT * FROM http(('GET', 'http://x.example/', NULL, NULL, NULL)::http_request)",
                            "SELECT net.http_get('http://x.example/')",
                            "SELECT net.http_post('http://x.example/', '{}'::jsonb)"),
                    "mysql", List.of(
                            "SELECT GET_LOCK('x', 10)",
                            "SELECT RELEASE_LOCK('x')",
                            "SELECT RELEASE_ALL_LOCKS()",
                            "SELECT MASTER_POS_WAIT('f', 1)",
                            "SELECT SOURCE_POS_WAIT('f', 1)",
                            "SELECT LOAD_FILE('/etc/passwd')",
                            "SELECT NEXTVAL(s)"),
                    "oracle", List.of(
                            "SELECT s.NEXTVAL FROM dual",
                            "SELECT DBMS_PIPE.SEND_MESSAGE('p') FROM dual",
                            "SELECT DBMS_LOCK.REQUEST(1) FROM dual",
                            "SELECT UTL_HTTP.REQUEST('http://x') FROM dual",
                            "SELECT UTL_INADDR.GET_HOST_ADDRESS('x.example') FROM dual",
                            "SELECT utl_inaddr.get_host_name('10.0.0.1') FROM dual",
                            "SELECT UTL_TCP.OPEN_CONNECTION('x.example', 80) FROM dual",
                            "SELECT UTL_SMTP.OPEN_CONNECTION('x.example', 25) FROM dual",
                            "SELECT UTL_MAIL.SEND('a', 'b') FROM dual",
                            "SELECT DBMS_LDAP.INIT('x.example', 389) FROM dual",
                            "SELECT HTTPURITYPE('http://x') FROM dual",
                            "SELECT HTTPURITYPE.CREATEURI('http://x') FROM dual",
                            "SELECT DBMS_XMLGEN.GETXML('select utl_http.request(''http://x'') from dual') FROM dual",
                            "SELECT DBMS_XMLGEN.GETXMLTYPE('select 1 from dual') FROM dual",
                            "SELECT DBMS_XMLQUERY.GETXML('select 1 from dual') FROM dual",
                            "SELECT UTL_FILE.FOPEN('d', 'f', 'r') FROM dual",
                            "SELECT SYS.UTL_FILE.FOPEN('d', 'f', 'w') FROM dual",
                            "SELECT DBMS_SQL.OPEN_CURSOR() FROM dual",
                            "SELECT DBMS_SQL.EXECUTE(1) FROM dual"),
                    "sap_iq", List.of(
                            "SELECT READ_CLIENT_FILE('f') FROM dummy",
                            "SELECT s.NEXTVAL",
                            "SELECT dba.s.nextval FROM dummy"),
                    "cubrid", List.of(
                            "SELECT s.NEXTVAL",
                            "SELECT s.NEXT_VALUE FROM db_root",
                            "SELECT SERIAL_NEXT_VALUE(s, 1)",
                            "SELECT a FROM t WHERE b = s.next_value"),
                    "tsql", List.of(
                            "SELECT * FROM OPENQUERY(srv, 'DELETE FROM t')",
                            "SELECT * FROM OPENROWSET('SQLNCLI', 'x', 'DELETE FROM t')",
                            "SELECT * FROM sys.fn_xe_file_target_read_file('f', NULL, NULL, NULL)",
                            "SELECT * FROM fn_get_audit_file('f', NULL, NULL)",
                            "SELECT * FROM sys.fn_trace_gettable('f', 1)"));
            byDialect.forEach((dialect, sqls) -> {
                for (String sql : sqls) {
                    SqlCompiler.Compilation compilation = SqlCompiler.compile(sql, dialect);

                    assertThat(compilation.valid()).as(dialect + ": " + sql).isTrue();
                    assertThat(compilation.readOnly()).as(dialect + ": " + sql).isFalse();
                    assertThat(passesTheGate(compilation)).as(dialect + ": " + sql).isFalse();
                }
            });
        }

        /** 서버가 URL·파일·다른 DB 에 닿는 테이블 함수는 SELECT 안에서도 밖으로 나가는 호출이다. */
        @Test
        @DisplayName("서버가 파일·네트워크·다른 DB 에 닿는 함수는 방언마다 조회가 아니다")
        void outboundFunctionsAreNotReadOnly() {
            Map<String, List<String>> byDialect = Map.of(
                    "clickhouse", List.of(
                            "SELECT * FROM url('http://x.example/', 'CSV', 'a String')",
                            "SELECT * FROM urlCluster('c', 'http://x.example/', 'CSV', 'a String')",
                            "SELECT * FROM remote('x.example:9000', system.one)",
                            "SELECT * FROM remoteSecure('x.example:9440', system.one)",
                            "SELECT * FROM mysql('x.example:3306', 'db', 'tbl', 'user', 'pw')",
                            "SELECT * FROM postgresql('x.example:5432', 'db', 'tbl', 'user', 'pw')",
                            "SELECT * FROM s3('http://x.example/x.csv', 'CSV')",
                            "SELECT * FROM s3Cluster('c', 'http://x.example/x.csv', 'CSV')",
                            "SELECT * FROM file('/etc/passwd', 'LineAsString')",
                            "SELECT * FROM icebergS3('http://x.example/t')",
                            "SELECT * FROM executable('script.sh', 'TSV', 'a String')",
                            "SELECT * FROM executablePool('script.sh', 'TSV', 'a String')",
                            "SELECT * FROM cluster('c', system.one)",
                            "SELECT * FROM clusterAllReplicas('c', system.one)",
                            "SELECT a FROM t WHERE a IN (SELECT a FROM url('http://x.example/', 'CSV', 'a String'))"),
                    "db2", List.of(
                            "SELECT * FROM TABLE(SYSPROC.ADMIN_CMD('REORG TABLE t'))",
                            "VALUES UTL_FILE.FOPEN('d', 'f', 'r')",
                            "SELECT UTL_SMTP.OPEN_CONNECTION('x.example', 25) FROM sysibm.sysdummy1",
                            "SELECT DBMS_PIPE.SEND_MESSAGE('p') FROM sysibm.sysdummy1",
                            "SELECT s.NEXTVAL FROM sysibm.sysdummy1"),
                    "duckdb", List.of(
                            "SELECT * FROM read_csv('http://x.example/a.csv')",
                            "SELECT * FROM read_csv('/etc/passwd')",
                            "SELECT * FROM read_text('/etc/passwd')",
                            "SELECT * FROM read_parquet('s3://b/k.parquet')",
                            "SELECT * FROM parquet_scan('x.parquet')",
                            "SELECT * FROM glob('/*')",
                            "SELECT * FROM sqlite_scan('f.db', 't')",
                            "SELECT * FROM query('SELECT * FROM read_csv(''/etc/passwd'')')",
                            "SELECT * FROM query_table('read_csv')",
                            "SELECT getenv('HOME')",
                            "SELECT * FROM duckdb_secrets()",
                            "SELECT * FROM duckdb_settings()",
                            "SELECT current_setting('s3_secret_access_key')"),
                    "sqlite", List.of(
                            "SELECT load_extension('/tmp/x.so')",
                            "SELECT readfile('/etc/passwd')"),
                    "snowflake", List.of(
                            "SELECT SYSTEM$CANCEL_QUERY('01a')",
                            "SELECT SYSTEM$ABORT_SESSION(1)",
                            "SELECT SYSTEM$SEND_EMAIL('int', 'a@example.com', 'x', 'y')",
                            "SELECT SYSTEM$SET_SPAN_ATTRIBUTES('x')",
                            "SELECT SYSTEM$PIPE_FORCE_RESUME('p')",
                            "SELECT SYSTEM$ENABLE_BEHAVIOR_CHANGE_BUNDLE('2024_01')",
                            "SELECT SYSTEM$DISABLE_BEHAVIOR_CHANGE_BUNDLE('2024_01')",
                            "SELECT SYSTEM$LOG('info', 'x')",
                            "SELECT SYSTEM$LOG_INFO('x')"),
                    "databricks", List.of(
                            "SELECT * FROM read_files('s3://b/x', format => 'csv')",
                            "SELECT * FROM read_files('https://x.example/')",
                            "SELECT http_request(conn => 'c', method => 'GET', path => '/x')",
                            "SELECT * FROM remote_query('conn', query => 'DELETE FROM t')",
                            "SELECT secret('scope', 'key')",
                            "SELECT reflect('java.lang.System', 'getenv', 'HOME')",
                            "SELECT java_method('java.lang.System', 'getenv', 'HOME')",
                            "SELECT try_reflect('java.lang.System', 'getenv', 'HOME')",
                            "SELECT * FROM delta.`s3://b/x`",
                            "SELECT * FROM parquet.`s3://b/x`",
                            "SELECT * FROM text.`/Volumes/c/s/v/f.txt`",
                            "SELECT * FROM json.`s3://b/x` j JOIN t ON j.a = t.a"),
                    "bigquery", List.of(
                            "SELECT * FROM EXTERNAL_QUERY('proj.region.conn', 'SELECT 1')",
                            "SELECT * FROM external_query('proj.region.conn', 'DELETE FROM t')"));
            byDialect.forEach((dialect, sqls) -> {
                for (String sql : sqls) {
                    SqlCompiler.Compilation compilation = SqlCompiler.compile(sql, dialect);

                    assertThat(compilation.valid()).as(dialect + ": " + sql).isTrue();
                    assertThat(compilation.readOnly()).as(dialect + ": " + sql).isFalse();
                    assertThat(passesTheGate(compilation)).as(dialect + ": " + sql).isFalse();
                }
            });
        }

        /** 접두로 맞춘 이름이 이름만 비슷한 순수 함수를 잡으면 정상 조회가 막힌다. */
        @Test
        @DisplayName("이름만 비슷한 순수 함수와 시스템 표는 그대로 조회다")
        void lookalikeFunctionsStayReadOnly() {
            Map<String, List<String>> byDialect = Map.of(
                    "clickhouse", List.of(
                            "SELECT URLHash(u), domain(u), s3Count FROM t",
                            "SELECT * FROM numbers(10)"),
                    "duckdb", List.of(
                            "SELECT * FROM range(10)",
                            "SELECT * FROM duckdb_tables()",
                            "SELECT query FROM t WHERE query LIKE 'a%'",
                            "SELECT list_reduce(a, (x, y) -> x + y) FROM t"),
                    "sqlite", List.of("SELECT * FROM pragma_table_info('t')"),
                    "snowflake", List.of("SELECT SYSTEM$TYPEOF(a) FROM t"),
                    "databricks", List.of(
                            "SELECT * FROM range(10)", "SELECT readable_name FROM t",
                            "SELECT * FROM main.sales.t", "SELECT * FROM sales.t", "SELECT secret_level FROM t"),
                    "tsql", List.of("SELECT * FROM OPENJSON('[1]')"),
                    "oracle", List.of("SELECT DBMS_RANDOM.VALUE FROM dual"),
                    "postgres", List.of("SELECT pg_relation_size('t'), current_setting('search_path')"),
                    "mysql", List.of("SELECT LAST_INSERT_ID(), IS_FREE_LOCK('x')"),
                    "bigquery", List.of("SELECT * FROM `p.d.t`"));
            byDialect.forEach((dialect, sqls) -> {
                for (String sql : sqls) {
                    SqlCompiler.Compilation compilation = SqlCompiler.compile(sql, dialect);

                    assertThat(compilation.valid()).as(dialect + ": " + sql).isTrue();
                    assertThat(compilation.readOnly()).as(dialect + ": " + sql).isTrue();
                }
            });
        }

        @Test
        @DisplayName("T-SQL 테이블 잠금 힌트도 잠금이다")
        void tableLockHintsAreNotReadOnly() {
            for (String sql : List.of(
                    "SELECT a FROM t WITH (UPDLOCK)",
                    "SELECT a FROM t WITH (XLOCK)",
                    "SELECT a FROM t WITH (HOLDLOCK)",
                    "SELECT a FROM t WITH (TABLOCKX)",
                    "SELECT a FROM t WITH (TABLOCK)",
                    "SELECT a FROM t WITH (ROWLOCK, UPDLOCK)",
                    "SELECT a FROM u JOIN t WITH (updlock) ON u.a = t.a")) {
                SqlCompiler.Compilation compilation = SqlCompiler.compile(sql, "tsql");

                assertThat(compilation.valid()).as(sql).isTrue();
                assertThat(compilation.readOnly()).as(sql).isFalse();
            }
        }

        /** SQL Server 는 {@code WITH} 없는 옛 철자도 받는다 — 함수 인자나 별칭의 컬럼 목록으로 읽으면 잠금이 샌다. */
        @Test
        @DisplayName("T-SQL 테이블 잠금 힌트는 WITH 없이 적어도 잠금이다")
        void tableLockHintsWithoutWithAreNotReadOnly() {
            for (String sql : List.of(
                    "SELECT a FROM t (UPDLOCK)",
                    "SELECT a FROM dbo.t (TABLOCKX)",
                    "SELECT a FROM t o (UPDLOCK)",
                    "SELECT a FROM t AS o (xlock)",
                    "SELECT a FROM t (HOLDLOCK) o",
                    "SELECT a FROM t (NOLOCK, UPDLOCK)",
                    "SELECT a FROM u JOIN t o (ROWLOCK, UPDLOCK) ON u.a = o.a",
                    "SELECT a FROM u WHERE EXISTS (SELECT 1 FROM t (UPDLOCK))")) {
                SqlCompiler.Compilation compilation = SqlCompiler.compile(sql, "tsql");

                assertThat(compilation.valid()).as(sql).isTrue();
                assertThat(compilation.readOnly()).as(sql).isFalse();
            }
            for (String sql : List.of(
                    "SELECT a FROM t (INDEX(ix), UPDLOCK)",
                    "SELECT a FROM t o (INDEX(ix), UPDLOCK)",
                    "SELECT a FROM t (UPDLOCK HOLDLOCK)")) {
                assertThat(passesTheGate(SqlCompiler.compile(sql, "tsql"))).as(sql).isFalse();
            }
        }

        /** MySQL 은 {@code /*! … *}{@code /} 안을 실행한다 — 주석으로 버리고 판정하면 그 안의 잠금·쓰기가 샌다. */
        @Test
        @DisplayName("MySQL·MariaDB 실행 주석은 조회가 아니다")
        void mysqlExecutableCommentsAreNotReadOnly() {
            for (String sql : List.of(
                    "SELECT a FROM t /*!50000 FOR UPDATE */",
                    "SELECT a FROM t /*! FOR UPDATE */",
                    "SELECT a FROM t /*M!100000 FOR UPDATE */",
                    "SELECT /*!32302 nextval(s), */ a FROM t")) {
                SqlCompiler.Compilation compilation = SqlCompiler.compile(sql, "mysql");

                assertThat(compilation.readOnly()).as(sql).isFalse();
                assertThat(passesTheGate(compilation)).as(sql).isFalse();
            }
        }

        /**
         * Purpose: incident — 2026-10-14. Eval 의 Gold 로 {@code SELECT 1 DELETE FROM t} 가 판정을 통과했다.
         * 파서가 {@code DELETE} 를 인용 없는 별칭으로 받아 한 문장으로 읽었고, SQL Server 는 세미콜론 없이도 두
         * 문장으로 실행한다.
         */
        @Test
        @DisplayName("T-SQL — 인용 없는 예약어 별칭 뒤에 숨은 다음 문장은 조회가 아니다")
        void tsqlStatementHiddenAsBareAliasIsNotReadOnly() {
            for (String sql : List.of(
                    "SELECT 1 DELETE FROM t",
                    "SELECT 1 DELETE FROM t WHERE a = 1",
                    "SELECT TOP 1 1 DELETE FROM t",
                    "SELECT 1 a, 2 DELETE",
                    "SELECT 1 TRUNCATE",
                    "SELECT 1 SHUTDOWN",
                    "SELECT 1 RECONFIGURE",
                    "SELECT 1 WAITFOR",
                    "SELECT 1 COMMIT",
                    "SELECT * FROM t SHUTDOWN",
                    "SELECT * FROM t WITH (NOLOCK) SHUTDOWN",
                    "SELECT * FROM (SELECT 1 a) DELETE")) {
                SqlCompiler.Compilation compilation = SqlCompiler.compile(sql, "tsql");

                assertThat(compilation.readOnly()).as(sql).isFalse();
                assertThat(passesTheGate(compilation)).as(sql).isFalse();
            }
        }

        /**
         * Purpose: invariant — 세미콜론 없이 문장이 끝나는 DB 에서는, 파서가 인용 없는 별칭으로 읽은 예약어 뒤의
         * 문장이 따로 실행되므로 한 문장의 조회로 통과하지 않는다. Sybase ASE 도 SQL Server 와 같다.
         */
        @Test
        @DisplayName("Sybase ASE — 인용 없는 예약어 별칭 뒤에 숨은 다음 문장은 조회가 아니다")
        void sybaseStatementHiddenAsBareAliasIsNotReadOnly() {
            for (String sql : List.of(
                    "SELECT 1 DELETE FROM t",
                    "SELECT 1 DELETE FROM t WHERE a = 1",
                    "SELECT TOP 1 1 DELETE FROM t",
                    "SELECT 1 a, 2 DELETE",
                    "SELECT 1 TRUNCATE",
                    "SELECT 1 SHUTDOWN",
                    "SELECT * FROM t SHUTDOWN",
                    "SELECT * FROM (SELECT 1 a) DELETE")) {
                SqlCompiler.Compilation compilation = SqlCompiler.compile(sql, "sybase");

                assertThat(compilation.readOnly()).as(sql).isFalse();
                assertThat(passesTheGate(compilation)).as(sql).isFalse();
            }
        }

        @Test
        @DisplayName("Sybase ASE — 인용한 예약어 별칭·예약어가 아닌 별칭은 조회다")
        void sybaseQuotedOrOrdinaryAliasesStayReadOnly() {
            for (String sql : List.of(
                    "SELECT 1 AS \"DELETE\"",
                    "SELECT a AS \"select\" FROM t",
                    "SELECT a b FROM t x JOIN u y ON x.id = y.id")) {
                assertThat(passesTheGate(SqlCompiler.compile(sql, "sybase"))).as(sql).isTrue();
            }
        }

        /**
         * Purpose: invariant — SAP IQ(SQL Anywhere 계열)도 세미콜론 없는 배치를 Transact-SQL 방언으로 받으므로, 인용 없는
         * 예약어 별칭 뒤의 문장이 한 문장의 조회로 통과하지 않는다. IQ 실서버 동작은 확인하지 못했다 — 예약어를 인용 없이
         * 별칭으로 쓰면 어차피 IQ 가 거절하므로 막아도 잃는 조회가 없다.
         */
        @Test
        @DisplayName("SAP IQ — 인용 없는 예약어 별칭 뒤에 숨은 다음 문장은 조회가 아니다")
        void sapIqStatementHiddenAsBareAliasIsNotReadOnly() {
            for (String sql : List.of(
                    "SELECT 1 DELETE FROM t",
                    "SELECT 1 DELETE FROM t WHERE a = 1",
                    "SELECT TOP 1 1 DELETE FROM t",
                    "SELECT 1 a, 2 DELETE",
                    "SELECT 1 TRUNCATE",
                    "SELECT 1 COMMIT",
                    "SELECT 1 CHECKPOINT",
                    "SELECT * FROM t DROP",
                    "SELECT * FROM (SELECT 1 a) DELETE")) {
                SqlCompiler.Compilation compilation = SqlCompiler.compile(sql, "sap_iq");

                assertThat(compilation.readOnly()).as(sql).isFalse();
                assertThat(passesTheGate(compilation)).as(sql).isFalse();
            }
        }

        @Test
        @DisplayName("SAP IQ — 인용한 예약어 별칭·예약어가 아닌 별칭은 조회다")
        void sapIqQuotedOrOrdinaryAliasesStayReadOnly() {
            for (String sql : List.of(
                    "SELECT 1 AS \"DELETE\"",
                    "SELECT a AS [select] FROM t",
                    "SELECT a b FROM t x JOIN u y ON x.id = y.id")) {
                assertThat(passesTheGate(SqlCompiler.compile(sql, "sap_iq"))).as(sql).isTrue();
            }
        }

        @Test
        @DisplayName("여러 문장은 개수로 막힌다 — 뒤에 붙은 쓰기 문장이 통과하지 않게")
        void multipleStatementsAreCounted() {
            SqlCompiler.Compilation compilation = compile("SELECT 1; DROP TABLE t");

            assertThat(compilation.statementCount()).isEqualTo(2);
            assertThat(compilation.readOnly()).as("무엇에 대한 판정인지가 없다").isNull();
            assertThat(passesTheGate(compilation)).isFalse();
        }

        @Test
        @DisplayName("문자열·주석 안의 세미콜론은 문장을 가르지 않는다")
        void semicolonsInsideStringsAndCommentsDoNotSplit() {
            assertThat(compile("SELECT ';' AS a").statementCount()).isEqualTo(1);
            assertThat(compile("SELECT 1 -- ; DROP TABLE t").statementCount()).isEqualTo(1);
            assertThat(compile("SELECT 1 /* ; */ FROM t").statementCount()).isEqualTo(1);
        }

        @Test
        @DisplayName("읽지 못한 SQL 은 통과하지 않는다 — 판정이 서지 않으면 거절이다")
        void unparseableIsRejected() {
            SqlCompiler.Compilation compilation = compile("SELECT FROM users WHERE");

            assertThat(compilation.valid()).isFalse();
            assertThat(compilation.errors()).isNotEmpty();
            assertThat(passesTheGate(compilation)).isFalse();
        }

        /**
         * 깨지는 방식마다 잡는 층이 다르다 — 괄호는 파서가, 닫히지 않은 따옴표는 토크나이저가
         * 잡는다. 한 케이스로 뭉뚱그리면 한쪽 층이 통째로 새도 다른 쪽이 가려 준다.
         */
        @Test
        @DisplayName("괄호가 안 맞거나 따옴표가 안 닫혀도 각각 잡힌다")
        void brokenSyntaxIsRejectedAtEitherLayer() {
            assertThat(compile("SELECT (a + b FROM t").valid()).as("닫히지 않은 괄호").isFalse();
            assertThat(compile("SELECT 'abc FROM t").valid()).as("닫히지 않은 문자열").isFalse();
            assertThat(compile("SELECT * FROM").valid()).as("테이블 이름 없는 FROM").isFalse();
        }

        @Test
        @DisplayName("빈 입력도 통과하지 않는다")
        void emptyInputIsRejected() {
            assertThat(passesTheGate(compile("   "))).isFalse();
        }

        @Test
        @DisplayName("모르는 방언은 통과하지 않는다")
        void unknownDialectIsRejected() {
            assertThat(passesTheGate(SqlCompiler.compile("SELECT 1", "nosuchdb"))).isFalse();
        }
    }

    @Nested
    @DisplayName("통과시키는 것")
    class WhatItAllows {

        @Test
        @DisplayName("단일 SELECT")
        void singleSelect() {
            SqlCompiler.Compilation compilation = compile("SELECT id FROM users WHERE id = 1");

            assertThat(passesTheGate(compilation)).isTrue();
            assertThat(compilation.statementType()).isEqualTo("SELECT");
            assertThat(compilation.errors()).isEmpty();
        }

        @Test
        @DisplayName("집합 연산 · CTE · 괄호 친 질의도 조회다")
        void everyQueryShape() {
            for (String sql : List.of(
                    "SELECT 1 AS a UNION ALL SELECT 2 AS a",
                    "SELECT a FROM t EXCEPT SELECT b FROM u",
                    "WITH c AS (SELECT 1 AS x) SELECT x FROM c",
                    "(SELECT a FROM t)",
                    "VALUES (1), (2)")) {
                assertThat(passesTheGate(compile(sql))).as(sql).isTrue();
            }
        }

        @Test
        @DisplayName("방언 문법도 조회다 — Postgres 배열 · Oracle 계층 질의")
        void dialectSpecificQueries() {
            assertThat(passesTheGate(compile(
                    "SELECT col FROM t WHERE k LIKE ANY(ARRAY['%a%','%b%'])"))).isTrue();
            assertThat(passesTheGate(SqlCompiler.compile(
                    "SELECT id FROM emp START WITH mgr IS NULL CONNECT BY PRIOR id = mgr",
                    "oracle"))).isTrue();
        }

        /** 같은 자리의 잠금 절이지만 잠그지 않겠다는 선언이다 — 막으면 Db2 사용자의 정상 질의가 거절된다. */
        @Test
        @DisplayName("FOR READ ONLY · FOR FETCH ONLY 는 조회다")
        void readOnlyDeclarationsAreQueries() {
            assertThat(passesTheGate(SqlCompiler.compile("SELECT a FROM t FOR READ ONLY", "db2"))).isTrue();
            assertThat(passesTheGate(SqlCompiler.compile("SELECT a FROM t FOR FETCH ONLY", "db2"))).isTrue();
        }

        /** 차단 목록은 이름으로 고른다 — 넓게 막으면 집계·분석 질의와 업무 함수를 쓰는 정상 조회가 거절된다. */
        @Test
        @DisplayName("집계·윈도 함수·사용자 함수·잠그지 않는 힌트·평범한 주석은 조회다")
        void ordinaryFunctionsAndHintsStayReadOnly() {
            Map<String, List<String>> byDialect = Map.of(
                    "postgres", List.of(
                            "SELECT count(*), sum(a), avg(b) FROM t GROUP BY c",
                            "SELECT a, row_number() OVER (PARTITION BY b ORDER BY c) AS rn FROM t",
                            "SELECT calc_tax(a) FROM t",
                            "SELECT erp.calc_tax(a) FROM t",
                            "SELECT current_setting('search_path')",
                            "SELECT coalesce(a, 0), upper(b) FROM t"),
                    "mysql", List.of(
                            "SELECT a FROM t /* FOR UPDATE */",
                            "SELECT '/*!50000 FOR UPDATE */' AS a FROM t",
                            "SELECT IFNULL(a, 0) FROM t"),
                    "oracle", List.of(
                            "SELECT s.CURRVAL FROM dual",
                            "SELECT /*+ INDEX(t ix_t) */ a FROM t",
                            "SELECT NVL(a, 0) FROM t"),
                    "sap_iq", List.of("SELECT s.CURRVAL"),
                    "cubrid", List.of(
                            "SELECT s.CURRENT_VALUE",
                            "SELECT SERIAL_CURRENT_VALUE(s)"),
                    "tsql", List.of(
                            "SELECT a FROM t WITH (NOLOCK)",
                            "SELECT a FROM t WITH (READPAST)",
                            "SELECT a FROM t (NOLOCK)",
                            "SELECT a FROM t o (READPAST)",
                            "SELECT a FROM t (NOLOCK) o JOIN u (NOLOCK) ON o.a = u.a",
                            "SELECT a FROM t (INDEX(ix))",
                            "SELECT a FROM t o CROSS APPLY dbo.fn(o.id, snapshot) f (updlock_count, b)",
                            "SELECT serializable FROM (SELECT 1) d (serializable)",
                            "SELECT a FROM t WITH (NOLOCK) JOIN u WITH (NOLOCK) ON t.a = u.a"));
            byDialect.forEach((dialect, sqls) -> {
                for (String sql : sqls) {
                    assertThat(passesTheGate(SqlCompiler.compile(sql, dialect))).as(dialect + ": " + sql).isTrue();
                }
            });
        }

        @Test
        @DisplayName("T-SQL — 인용한 예약어 별칭·예약어가 아닌 별칭·예약어 함수는 조회다")
        void tsqlQuotedOrOrdinaryAliasesStayReadOnly() {
            for (String sql : List.of(
                    "SELECT 1 [DELETE]",
                    "SELECT 1 \"DELETE\"",
                    "SELECT a AS [select] FROM t",
                    "SELECT a b FROM t x JOIN u y ON x.id = y.id",
                    "SELECT CURRENT_TIMESTAMP, COALESCE(a, 1) v, CONVERT(int, b) w, LEFT(c, 2) z FROM t")) {
                assertThat(passesTheGate(SqlCompiler.compile(sql, "tsql"))).as(sql).isTrue();
            }
        }

        /** 백틱 식별자를 못 읽으면 BigQuery 사용자는 <b>정상 질의가 거절되는</b> 편집기를 본다. */
        @Test
        @DisplayName("BigQuery 의 백틱 식별자 — 세 부분 이름도 한 이름이다")
        void bigQueryBacktickIdentifiers() {
            assertThat(passesTheGate(SqlCompiler.compile(
                    "SELECT `col` FROM `proj.dataset.table`", "bigquery"))).isTrue();
        }
    }

    @Nested
    @DisplayName("출력 컬럼 — 실행 없이 보여 줄 헤더")
    class OutputColumns {

        @Test
        @DisplayName("명시 projection 은 별칭까지 순서대로")
        void explicitProjectionsInOrder() {
            assertThat(compile("SELECT id, name AS nm FROM users").outputColumns())
                    .containsExactly("id", "nm");
        }

        @Test
        @DisplayName("캐스트는 헤더를 옮기지 않는다 — DB 도 원래 이름을 준다")
        void castIsTransparent() {
            assertThat(compile("SELECT CAST(a AS INT), b FROM t").outputColumns())
                    .containsExactly("a", "b");
        }

        @Test
        @DisplayName("집합 연산의 헤더는 첫 갈래가 정한다")
        void setOperationTakesTheFirstBranch() {
            assertThat(compile("SELECT a FROM t UNION SELECT b FROM u").outputColumns())
                    .containsExactly("a");
        }

        @Test
        @DisplayName("하나라도 단정할 수 없으면 전부 버린다 — 자리와 이름이 어긋난 목록은 없느니만 못하다")
        void allOrNothing() {
            // 스키마 없이 `*` 를 펼 수 없고, 이름 없는 식은 실행 시 DB 가 이름을 정한다.
            assertThat(compile("SELECT * FROM users").outputColumns()).isNull();
            assertThat(compile("SELECT count(*) FROM users").outputColumns()).isNull();
            assertThat(compile("SELECT id, count(*) FROM users GROUP BY id").outputColumns()).isNull();
            assertThat(compile("SELECT t.* FROM t").outputColumns()).isNull();
        }

        @Test
        @DisplayName("별칭이 붙으면 이름이 선다")
        void aliasesRescueUnnamedExpressions() {
            assertThat(compile("SELECT count(*) AS n FROM users").outputColumns())
                    .containsExactly("n");
        }

        @Test
        @DisplayName("조회가 아니면 헤더도 없다")
        void nonQueriesHaveNoHeader() {
            assertThat(compile("DROP TABLE users").outputColumns()).isNull();
            assertThat(compile("SELECT 1; SELECT 2").outputColumns()).isNull();
        }
    }

    @Nested
    @DisplayName("wire 모양")
    class Wire {

        @Test
        @DisplayName("소비자가 읽는 키가 모두 있다")
        void keysConsumersRead() {
            Map<String, Object> wire = SqlCompiler.toWire(compile("SELECT id FROM users"));

            assertThat(wire).containsKeys("success", "parse", "statement_count",
                    "statement_type", "output_columns", "read_only");
            assertThat(wire).containsEntry("read_only", true);
        }

        @Test
        @DisplayName("판정하지 못한 자리는 키가 빠지는 게 아니라 null 이다 — 없음과 거짓을 가른다")
        void undecidedFieldsAreNullNotMissing() {
            Map<String, Object> wire = SqlCompiler.toWire(compile("SELECT 1; SELECT 2"));

            assertThat(wire).containsKey("read_only");
            assertThat(wire.get("read_only")).isNull();
        }
    }
}
