package com.daquv.quvi.service.sql.analyze;

import com.daquv.quvi.sqlast.AstNodes;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.Token;
import com.daquv.quvi.sqlast.TokenType;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Alias;
import com.daquv.quvi.sqlast.exp.Anonymous;
import com.daquv.quvi.sqlast.exp.BareTableHint;
import com.daquv.quvi.sqlast.exp.Cast;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.Identifier;
import com.daquv.quvi.sqlast.exp.Literal;
import com.daquv.quvi.sqlast.exp.Lock;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.SetOperation;
import com.daquv.quvi.sqlast.exp.Star;
import com.daquv.quvi.sqlast.exp.Subquery;
import com.daquv.quvi.sqlast.exp.Table;
import com.daquv.quvi.sqlast.exp.TableAlias;
import com.daquv.quvi.sqlast.exp.TryCast;
import com.daquv.quvi.sqlast.exp.Var;
import com.daquv.quvi.sqlast.exp.WithTableHint;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * DB 에 붙지 않고 SQL 을 읽어 <b>문법이 성립하는가</b>와 <b>읽기 전용인가</b>만 판정한다.
 * SQL 편집기가 사용자 SQL 을 실행하기 전에 통과해야 하는 문이다.
 *
 * <p><b>못 읽으면 거절이다.</b> 판정이 서지 않는 SQL 을 통과시키면 편집기가 그대로 쓰기 통로가
 * 된다. 그래서 여기서 애매한 쪽은 언제나 "아니오" 다 — 파싱 실패도, 문장이 여럿인 것도,
 * 질의가 아닌 것도 다 거절이다.
 *
 * <p>대가는 정직하게 적어 둔다: <b>우리가 못 읽는 정상 SQL 은 실행되지 않는다.</b> 그래서 이
 * 판정의 값어치는 파서의 문법 넓이에 직접 달려 있고, 그 넓이는
 * {@code SqlAstGoldenTest}·{@code SqlAstDialectGrammarTest} 가 잰다.
 */
@Slf4j
public final class SqlCompiler {

    private SqlCompiler() {
    }

    /**
     * @param errors        {@code valid} 면 비거나, 조회 모양인데 읽기 전용이 아닌 이유 하나다
     * @param readOnly      단일 문장일 때만 정해진다 — 문장이 여럿이면 "무엇에 대한 판정인가" 가
     *                      없다. {@code null} 은 통과가 아니라 <b>판정 없음</b>이다
     * @param outputColumns 최외곽 SELECT 의 출력 컬럼 이름. {@code null} 은 "열거할 수 없다" 다 —
     *                      스키마 없이 {@code *} 를 펼 수 없고, 이름 없는 식은 DB 가 실행 시에
     *                      이름을 정한다
     * @param row           쓰기로 읽은 까닭이 SX-C3 의 몇째 줄인가. 0 은 줄을 가리지 않았다는 뜻이다
     */
    public record Compilation(boolean valid, List<String> errors, Integer statementCount,
                              Boolean readOnly, String statementType, List<String> outputColumns, int row) {

        public Compilation(boolean valid, List<String> errors, Integer statementCount,
                           Boolean readOnly, String statementType, List<String> outputColumns) {
            this(valid, errors, statementCount, readOnly, statementType, outputColumns, 0);
        }
    }

    /** 조회 모양의 문장이 쓰기인 까닭과 그것을 가른 SX-C3 의 줄. */
    private record Reading(int row, String reason) {
    }

    /**
     * 쓰기·정의·권한·트랜잭션 문장을 여는 낱말.
     *
     * <p>파서에는 이 문장들의 node 가 없다 — 읽기만 하면 되는 곳에 쓰기 문법을 들이지 않았다.
     * 그래서 그냥 두면 {@code DROP TABLE t} 가 <b>문법 오류</b>로 거절된다. 결과(거절)는 같지만
     * 사용자가 보는 이유가 틀리다: "문법이 틀렸다" 가 아니라 "조회가 아니다" 다. 여는 낱말만으로
     * 그 구분이 서므로, 문장 전체를 읽지 않고 여기서 가른다.
     */
    private static final Set<String> WRITE_VERBS = Set.of(
            "INSERT", "UPDATE", "DELETE", "MERGE", "UPSERT", "REPLACE", "TRUNCATE", "COPY",
            "CREATE", "ALTER", "DROP", "RENAME", "COMMENT",
            "GRANT", "REVOKE",
            "COMMIT", "ROLLBACK", "SAVEPOINT", "BEGIN", "START", "SET", "LOCK",
            "CALL", "EXEC", "EXECUTE", "DECLARE", "USE", "ANALYZE", "VACUUM", "EXPLAIN");

    /**
     * SELECT 안에서 불러도 DB·session·DB 밖의 상태를 바꾸는 내장 함수 — 방언 토큰별, 이름 → 그것이 하는 일(쓰기를 승인할
     * 사람에게 보이는 영어 사실 한 줄). 이름은 대문자이고, {@code 패키지.함수} 는 한정된 호출에만, {@code *} 로 끝나면 접두로
     * 맞춘다. 한정자 없이 적힌 이름은 어느 schema 로 불러도 막는다({@code pg_catalog.nextval}).
     *
     * <p>사용자 정의 함수는 이름으로 부작용을 알 수 없어 여기 없다 — 그 방어는 배포의 최소 권한 계정이다.
     */
    private static final Map<String, Map<String, String>> SIDE_EFFECT_FUNCTIONS = Map.ofEntries(
            Map.entry("postgres", new Effects()
                    .of("changes a sequence value", "NEXTVAL", "SETVAL")
                    .of("ends another session or query", "PG_TERMINATE_BACKEND", "PG_CANCEL_BACKEND")
                    .of("changes a session setting that stays on the pooled connection", "SET_CONFIG")
                    .of("notifies another session", "PG_NOTIFY")
                    .of(SideEffect.RUNS_SQL_STRING + " on another database connection",
                            "DBLINK", "DBLINK_EXEC", "DBLINK_CONNECT", "DBLINK_CONNECT_U", "DBLINK_SEND_QUERY")
                    .of("reads or writes large objects and server files", "LO_IMPORT", "LO_EXPORT", "LO_UNLINK",
                            "LO_CREATE", "LO_CREAT", "LO_FROM_BYTEA", "LO_PUT", "LOWRITE", "LO_OPEN")
                    .of("takes an advisory lock that can outlive the statement", "PG_ADVISORY_*", "PG_TRY_ADVISORY_*")
                    .of("changes server configuration, logs, WAL, backup or replication state",
                            "PG_RELOAD_CONF", "PG_ROTATE_LOGFILE", "PG_SWITCH_WAL", "PG_SWITCH_XLOG",
                            "PG_CREATE_RESTORE_POINT", "PG_BACKUP_START", "PG_BACKUP_STOP", "PG_START_BACKUP",
                            "PG_STOP_BACKUP", "PG_LOG_STANDBY_SNAPSHOT",
                            "PG_PROMOTE", "PG_WAL_REPLAY_PAUSE", "PG_WAL_REPLAY_RESUME",
                            "PG_XLOG_REPLAY_PAUSE", "PG_XLOG_REPLAY_RESUME",
                            "PG_CREATE_PHYSICAL_REPLICATION_SLOT", "PG_CREATE_LOGICAL_REPLICATION_SLOT",
                            "PG_DROP_REPLICATION_SLOT", "PG_REPLICATION_SLOT_ADVANCE", "PG_LOGICAL_SLOT_GET_CHANGES",
                            "PG_COPY_PHYSICAL_REPLICATION_SLOT", "PG_COPY_LOGICAL_REPLICATION_SLOT",
                            "PG_LOGICAL_SLOT_GET_BINARY_CHANGES", "PG_LOGICAL_SLOT_PEEK_CHANGES",
                            "PG_LOGICAL_SLOT_PEEK_BINARY_CHANGES", "PG_SYNC_REPLICATION_SLOTS",
                            "PG_REPLICATION_ORIGIN_*", "PG_LOGICAL_EMIT_MESSAGE", "PG_EXPORT_SNAPSHOT",
                            "PG_LOG_BACKEND_MEMORY_CONTEXTS")
                    .of("resets statistics", "PG_STAT_RESET*", "PG_STAT_STATEMENTS_RESET")
                    .of("writes server files", "PG_FILE_*")
                    .of(SideEffect.RUNS_SQL_STRING, "QUERY_TO_XML*", "TS_STAT", "TS_REWRITE")
                    .of(SideEffect.READS_UNSEEN_TABLES, "TABLE_TO_XML*", "SCHEMA_TO_XML*", "DATABASE_TO_XML*",
                            "CURSOR_TO_XML*")
                    .of("reads server files", "PG_READ_FILE", "PG_READ_BINARY_FILE", "PG_LS_*", "PG_STAT_FILE")
                    .of("changes indexes or the catalog", "BRIN_SUMMARIZE_NEW_VALUES", "BRIN_SUMMARIZE_RANGE",
                            "BRIN_DESUMMARIZE_RANGE", "GIN_CLEAN_PENDING_LIST", "PG_IMPORT_SYSTEM_COLLATIONS")
                    // pgsql-http 확장과 pg_net 확장(net.http_get 처럼 schema 가 붙어도 이름만으로 맞는다)
                    .of("sends an HTTP request out of the DB server", "HTTP", "HTTP_GET", "HTTP_POST", "HTTP_PUT",
                            "HTTP_PATCH", "HTTP_DELETE", "HTTP_HEAD")
                    .build()),
            Map.entry("mysql", new Effects()
                    .of("takes or releases a named lock that lasts until the connection ends",
                            "GET_LOCK", "RELEASE_LOCK", "RELEASE_ALL_LOCKS")
                    .of("blocks on replication state", "MASTER_POS_WAIT", "SOURCE_POS_WAIT")
                    .of("reads a server file", "LOAD_FILE")
                    .of("changes a sequence value", "NEXTVAL", "SETVAL")
                    .build()),
            Map.entry("cubrid", new Effects().of("changes a serial value", "SERIAL_NEXT_VALUE").build()),
            Map.entry("oracle", new Effects()
                    .of("uses a pipe shared with another session", "DBMS_PIPE.SEND_MESSAGE", "DBMS_PIPE.RECEIVE_MESSAGE")
                    .of("takes a user lock that stays on the session", "DBMS_LOCK.REQUEST", "DBMS_LOCK.CONVERT")
                    .of("sends a request out of the DB server (HTTP, DNS, TCP, mail, LDAP)",
                            "UTL_HTTP.*", "UTL_INADDR.*", "UTL_TCP.*", "UTL_SMTP.*", "UTL_MAIL.*", "DBMS_LDAP.*",
                            "HTTPURITYPE", "HTTPURITYPE.*")
                    .of("reads or writes server files", "UTL_FILE.*")
                    .of(SideEffect.RUNS_SQL_STRING, "DBMS_XMLGEN.*", "DBMS_XMLQUERY.*", "DBMS_SQL.*")
                    .build()),
            Map.entry("tsql", new Effects()
                    .of(SideEffect.RUNS_SQL_STRING + " on a linked server", "OPENQUERY", "OPENROWSET", "OPENDATASOURCE")
                    .of("reads server event, audit or trace files",
                            "FN_XE_FILE_TARGET_READ_FILE", "FN_GET_AUDIT_FILE", "FN_TRACE_GETTABLE")
                    .build()),
            // 테이블 함수가 서버에서 URL·파일·다른 DB 에 닿는다. 접두는 ...Cluster·...S3 같은 변형을 한꺼번에 맞춘다.
            Map.entry("clickhouse", new Effects()
                    .of("makes the DB server read a URL, a server file or another database, or run a program",
                            "URL", "URLCLUSTER", "REMOTE", "REMOTESECURE", "FILE", "FILECLUSTER", "FILESYSTEM",
                            "S3*", "GCS", "OSS", "COSN", "HDFS*", "AZUREBLOBSTORAGE*",
                            "DELTALAKE*", "ICEBERG*", "HUDI*", "PAIMON*",
                            "MYSQL", "POSTGRESQL", "MONGODB", "REDIS", "SQLITE", "JDBC", "ODBC",
                            "YTSAURUS", "ARROWFLIGHT", "BIGQUERY", "ELASTICSEARCH", "EXECUTABLE", "EXECUTABLEPOOL")
                    .of("sends the query to other nodes", "CLUSTER", "CLUSTERALLREPLICAS")
                    .build()),
            // 서버의 module 루틴 — 파일·메일·pipe·동적 SQL. SYSPROC.ADMIN_CMD 는 CALL 로만 불리지만 SELECT 모양으로 와도 막는다.
            Map.entry("db2", new Effects()
                    .of("runs an administrative command", "SYSPROC.ADMIN_CMD")
                    .of("reads or writes server files", "UTL_FILE.*", "UTL_DIR.*")
                    .of("sends mail", "UTL_SMTP.*", "UTL_MAIL.*")
                    .of("uses a pipe or alert shared with another session", "DBMS_PIPE.*", "DBMS_ALERT.*")
                    .of(SideEffect.RUNS_SQL_STRING, "DBMS_SQL.*")
                    .of("schedules a job", "DBMS_JOB.*")
                    .build()),
            // QUERY·QUERY_TABLE 은 안쪽 문자열을 이 검사가 못 봐서 막힌 이름이 거기서 다시 불린다.
            Map.entry("duckdb", new Effects()
                    .of("reads a file, a URL or another database", "READ_*", "PARQUET_*", "GLOB", "SNIFF_CSV",
                            "ICEBERG_*", "DELTA_SCAN", "SQLITE_SCAN", "POSTGRES_*", "MYSQL_*")
                    .of(SideEffect.RUNS_SQL_STRING, "QUERY", "QUERY_TABLE")
                    .of("reads the process environment, registered secrets or settings",
                            "GETENV", "DUCKDB_SECRETS", "DUCKDB_SETTINGS", "CURRENT_SETTING")
                    .build()),
            Map.entry("sqlite", new Effects()
                    .of("loads native code", "LOAD_EXTENSION", "FTS3_TOKENIZER")
                    .of("reads a file", "READFILE")
                    .of("writes a file", "WRITEFILE")
                    .build()),
            Map.entry("snowflake", new Effects()
                    .of("ends other queries, sessions or transactions", "SYSTEM$CANCEL_QUERY",
                            "SYSTEM$CANCEL_ALL_QUERIES", "SYSTEM$ABORT_SESSION", "SYSTEM$ABORT_TRANSACTION")
                    .of("sends mail", "SYSTEM$SEND_EMAIL")
                    .of("writes trace or event log data", "SYSTEM$SET_SPAN_ATTRIBUTES", "SYSTEM$LOG", "SYSTEM$LOG_*")
                    .of("resumes a pipe", "SYSTEM$PIPE_FORCE_RESUME")
                    .of("changes an account setting",
                            "SYSTEM$ENABLE_BEHAVIOR_CHANGE_BUNDLE", "SYSTEM$DISABLE_BEHAVIOR_CHANGE_BUNDLE")
                    .build()),
            // read_files·read_kafka 같은 읽기 함수는 서버가 URL·bucket·broker 에 닿고, remote_query 는 다른 DB 에서
            // 문자열 SQL 을 돌린다.
            // secret 은 비밀 값을 돌려주고 reflect 계열은 정적 Java 메서드를 부른다.
            Map.entry("databricks", new Effects()
                    .of("makes the server read a URL, a bucket or a stream", "READ_*")
                    .of("sends an HTTP request", "HTTP_REQUEST")
                    .of(SideEffect.RUNS_SQL_STRING + " on another database", "REMOTE_QUERY")
                    .of("returns a secret value", "SECRET")
                    .of("calls a static Java method", "REFLECT", "JAVA_METHOD", "TRY_REFLECT")
                    .build()),
            Map.entry("sap_iq", new Effects()
                    .of("reads a client-side file", "READ_CLIENT_FILE")
                    .of("writes a client-side file", "WRITE_CLIENT_FILE")
                    .build()),
            // 두 번째 인자인 SQL 문자열은 대상 연결에서 돌아 이 검사가 안을 못 본다.
            Map.entry("bigquery", new Effects()
                    .of(SideEffect.RUNS_SQL_STRING + " on another connection", "EXTERNAL_QUERY")
                    .build()));

    private static final class Effects {
        private final Map<String, String> byName = new LinkedHashMap<>();

        Effects of(String effect, String... names) {
            for (String name : names) {
                byName.put(name, effect);
            }
            return this;
        }

        Map<String, String> build() {
            return Map.copyOf(byName);
        }
    }

    /**
     * SX-C5 의 호출 하나 — 원문 이름({@code nextval()})과 그것이 하는 일. {@code node} 는 트리에서 찾은 함수 호출이고, 토큰에서
     * 찾았거나 호출 모양이 아니면 null 이다.
     */
    record SideEffect(String call, String effect, Expression node) {

        SideEffect(String call, String effect) {
            this(call, effect, null);
        }

        static final String RUNS_SQL_STRING = "runs a SQL string the check cannot see into";

        // Access Rule 은 문장의 테이블 자리에만 걸린다 — 인자로 짚은 테이블은 규칙 없이 읽힌다.
        static final String READS_UNSEEN_TABLES = "reads tables the check cannot see in the statement";

        /** 이 호출이 어느 테이블에 닿는지 이 검사가 모른다. */
        boolean hidesTables() {
            return effect.startsWith(RUNS_SQL_STRING) || effect.equals(READS_UNSEEN_TABLES);
        }

        String fact() {
            return call + " " + effect;
        }
    }

    /** {@code seq.NEXTVAL} 이 시퀀스를 올리는 방언과 그 이름 — 함수가 아니라 한정된 column 모양이다. */
    private static final Map<String, Set<String>> NEXTVAL_PSEUDO_COLUMN = Map.of(
            "oracle", Set.of("NEXTVAL"),
            "snowflake", Set.of("NEXTVAL"),
            "sap_iq", Set.of("NEXTVAL"),
            "db2", Set.of("NEXTVAL"),
            "cubrid", Set.of("NEXTVAL", "NEXT_VALUE"));

    /** 잠그지 않는 테이블 힌트 — 나머지는 모르는 힌트라도 잠금으로 본다. */
    private static final Set<String> NON_LOCKING_TABLE_HINTS = Set.of(
            "NOLOCK", "READUNCOMMITTED", "READCOMMITTED", "READPAST", "NOWAIT", "SNAPSHOT",
            "NOEXPAND", "FORCESEEK", "FORCESCAN", "ROWLOCK", "PAGLOCK",
            // Sybase 의 괄호 없는 낱말
            "NOHOLDLOCK", "SHARED", "PARALLEL");

    /**
     * SQL Server 예약어. SQL Server 는 이 낱말을 인용 없이 별칭으로 받지 않고 <b>다음 문장의 시작</b>으로 읽는다
     * — T-SQL 은 문장 사이에 세미콜론이 필요 없다.
     *
     * <p>함정: 우리 파서는 이 낱말을 인용 없는 별칭으로 받아 준다. 그래서 {@code SELECT 1 DELETE FROM t} 가
     * "별칭이 DELETE 인 SELECT 한 문장" 으로 읽혀 통과하고, DB 에서는 {@code DELETE FROM t} 까지 실행된다.
     * 정상 T-SQL 에는 인용 없는 예약어 별칭이 나올 수 없으므로 여기서 막아도 잃는 문장이 없다.
     */
    private static final Set<String> TSQL_RESERVED = Set.of(
            "ADD", "ALL", "ALTER", "AND", "ANY", "AS", "ASC", "AUTHORIZATION", "BACKUP", "BEGIN", "BETWEEN",
            "BREAK", "BROWSE", "BULK", "BY", "CASCADE", "CASE", "CHECK", "CHECKPOINT", "CLOSE", "CLUSTERED",
            "COALESCE", "COLLATE", "COLUMN", "COMMIT", "COMPUTE", "CONSTRAINT", "CONTAINS", "CONTAINSTABLE",
            "CONTINUE", "CONVERT", "CREATE", "CROSS", "CURRENT", "CURRENT_DATE", "CURRENT_TIME",
            "CURRENT_TIMESTAMP", "CURRENT_USER", "CURSOR", "DATABASE", "DBCC", "DEALLOCATE", "DECLARE",
            "DEFAULT", "DELETE", "DENY", "DESC", "DISK", "DISTINCT", "DISTRIBUTED", "DOUBLE", "DROP", "DUMP",
            "ELSE", "END", "ERRLVL", "ESCAPE", "EXCEPT", "EXEC", "EXECUTE", "EXISTS", "EXIT", "EXTERNAL",
            "FETCH", "FILE", "FILLFACTOR", "FOR", "FOREIGN", "FREETEXT", "FREETEXTTABLE", "FROM", "FULL",
            "FUNCTION", "GOTO", "GRANT", "GROUP", "HAVING", "HOLDLOCK", "IDENTITY", "IDENTITY_INSERT",
            "IDENTITYCOL", "IF", "IN", "INDEX", "INNER", "INSERT", "INTERSECT", "INTO", "IS", "JOIN", "KEY",
            "KILL", "LABEL", "LEFT", "LIKE", "LINENO", "LOAD", "MERGE", "NATIONAL", "NOCHECK", "NONCLUSTERED",
            "NOT", "NULL", "NULLIF", "OF", "OFF", "OFFSETS", "ON", "OPEN", "OPENDATASOURCE", "OPENQUERY",
            "OPENROWSET", "OPENXML", "OPTION", "OR", "ORDER", "OUTER", "OVER", "PERCENT", "PIVOT", "PLAN",
            "PRECISION", "PRIMARY", "PRINT", "PROC", "PROCEDURE", "PUBLIC", "RAISERROR", "READ", "READTEXT",
            "RECONFIGURE", "REFERENCES", "REPLICATION", "RESTORE", "RESTRICT", "RETURN", "REVERT", "REVOKE",
            "RIGHT", "ROLLBACK", "ROWCOUNT", "ROWGUIDCOL", "RULE", "SAVE", "SCHEMA", "SECURITYAUDIT", "SELECT",
            "SEMANTICKEYPHRASETABLE", "SEMANTICSIMILARITYDETAILSTABLE", "SEMANTICSIMILARITYTABLE",
            "SESSION_USER", "SET", "SETUSER", "SHUTDOWN", "SOME", "STATISTICS", "SYSTEM_USER", "TABLE",
            "TABLESAMPLE", "TEXTSIZE", "THEN", "TO", "TOP", "TRAN", "TRANSACTION", "TRIGGER", "TRUNCATE",
            "TRY_CONVERT", "TSEQUAL", "UNION", "UNIQUE", "UNPIVOT", "UPDATE", "UPDATETEXT", "USE", "USER",
            "VALUES", "VARYING", "VIEW", "WAITFOR", "WHEN", "WHERE", "WHILE", "WITH", "WRITETEXT");

    /** Sybase ASE 예약어 — {@link #TSQL_RESERVED} 와 같은 함정이다(ASE 도 문장 사이에 세미콜론이 필요 없다). */
    private static final Set<String> SYBASE_RESERVED = Set.of(
            "ADD", "ALL", "ALTER", "AND", "ANY", "ARITH_OVERFLOW", "AS", "ASC", "AT", "AUTHORIZATION", "BEGIN",
            "BETWEEN", "BREAK", "BROWSE", "BULK", "BY", "CASCADE", "CASE", "CHAR_CONVERT", "CHECK", "CHECKPOINT",
            "CLOSE", "CLUSTERED", "COALESCE", "COMMIT", "COMPUTE", "CONFIRM", "CONNECT", "CONSTRAINT", "CONTINUE",
            "CONTROLROW", "CONVERT", "CREATE", "CURRENT", "CURSOR", "DATABASE", "DBCC", "DEALLOCATE", "DECLARE",
            "DEFAULT", "DELETE", "DESC", "DETERMINISTIC", "DISK", "DISTINCT", "DOUBLE", "DROP", "DUMMY", "DUMP",
            "ELSE", "END", "ENDTRAN", "ERRLVL", "ERRORDATA", "ERROREXIT", "ESCAPE", "EXCEPT", "EXCLUSIVE", "EXEC",
            "EXECUTE", "EXISTS", "EXIT", "EXP_ROW_SIZE", "EXTERNAL", "FETCH", "FILLFACTOR", "FOR", "FOREIGN",
            "FROM", "GOTO", "GRANT", "GROUP", "HAVING", "HOLDLOCK", "IDENTITY", "IDENTITY_GAP", "IDENTITY_INSERT",
            "IDENTITY_START", "IF", "IN", "INDEX", "INOUT", "INSENSITIVE", "INSERT", "INSTALL", "INTERSECT", "INTO",
            "IS", "ISOLATION", "JAR", "JOIN", "KEY", "KILL", "LEVEL", "LIKE", "LINENO", "LOAD", "LOCK",
            "MAX_ROWS_PER_PAGE", "MIRROR", "MIRROREXIT", "MODIFY", "NATIONAL", "NEW", "NOHOLDLOCK", "NONCLUSTERED",
            "NONSCROLLABLE", "NON_SENSITIVE", "NOT", "NULL", "NULLIF", "NUMERIC_TRUNCATION", "OF", "OFF", "OFFSETS",
            "ON", "ONCE", "ONLINE", "ONLY", "OPEN", "OPTION", "OR", "ORDER", "OUT", "OUTPUT", "OVER", "PARTITION",
            "PERM", "PERMANENT", "PLAN", "PREPARE", "PRIMARY", "PRINT", "PRIVILEGES", "PROC", "PROCEDURE",
            "PROCESSEXIT", "PROXY_TABLE", "PUBLIC", "QUIESCE", "RAISERROR", "READ", "READPAST", "READTEXT",
            "RECONFIGURE", "REFERENCES", "REMOVE", "REORG", "REPLACE", "REPLICATION", "RESERVEPAGEGAP", "RETURN",
            "RETURNS", "REVOKE", "ROLE", "ROLLBACK", "ROWCOUNT", "ROWS", "RULE", "SAVE", "SCHEMA", "SCROLL",
            "SCROLLABLE", "SELECT", "SEMI_SENSITIVE", "SET", "SETUSER", "SHARED", "SHUTDOWN", "SOME", "STATISTICS",
            "STRINGSIZE", "STRIPE", "SYB_IDENTITY", "SYB_RESTREE", "SYB_TERMINATE", "SYNONYM", "TABLE", "TEMP",
            "TEMPORARY", "TEXTSIZE", "TO", "TRACEFILE", "TRAN", "TRANSACTION", "TRIGGER", "TRUNCATE", "TSEQUAL",
            "UNION", "UNIQUE", "UNPARTITION", "UPDATE", "USE", "USER", "USER_OPTION", "USING", "VALUES", "VARYING",
            "VIEW", "WAITFOR", "WHEN", "WHERE", "WHILE", "WITH", "WORK", "WRITETEXT");

    /**
     * SAP IQ 예약어(16.x) — IQ 는 SQL Anywhere 계열이라 세미콜론 없는 배치를 Transact-SQL 방언으로 받는다. 예약어는
     * 인용 없이 별칭이 될 수 없으므로 여기에 든 낱말을 인용 없는 별칭으로 읽은 문장은 DB 가 거절하거나 다음 문장으로
     * 쪼갠다 — 어느 쪽인지 가리지 않고 조회로 보지 않는다.
     */
    private static final Set<String> SAP_IQ_RESERVED = Set.of(
            "ADD", "ALL", "ALTER", "AND", "ANY", "ARRAY", "AS", "ASC", "ATTACH", "BACKUP", "BEGIN", "BETWEEN",
            "BIGINT", "BINARY", "BIT", "BOTTOM", "BREAK", "BY", "CALL", "CAPABILITY", "CASCADE", "CASE", "CAST",
            "CHAR", "CHAR_CONVERT", "CHARACTER", "CHECK", "CHECKPOINT", "CLOSE", "COMMENT", "COMMIT", "COMPRESSED",
            "CONFLICT", "CONNECT", "CONSTRAINT", "CONTAINS", "CONTINUE", "CONVERT", "CREATE", "CROSS", "CUBE",
            "CURRENT", "CURRENT_TIMESTAMP", "CURRENT_USER", "CURSOR", "DATE", "DATETIMEOFFSET", "DBSPACE",
            "DEALLOCATE", "DEC", "DECIMAL", "DECLARE", "DEFAULT", "DELETE", "DELETING", "DESC", "DETACH", "DISTINCT",
            "DO", "DOUBLE", "DROP", "DYNAMIC", "ELSE", "ELSEIF", "ENCRYPTED", "END", "ENDIF", "ESCAPE", "EXCEPT",
            "EXCEPTION", "EXEC", "EXECUTE", "EXISTING", "EXISTS", "EXTERNLOGIN", "FETCH", "FIRST", "FLOAT", "FOR",
            "FORCE", "FOREIGN", "FORWARD", "FROM", "FULL", "GOTO", "GRANT", "GROUP", "HAVING", "HOLDLOCK",
            "IDENTIFIED", "IF", "IN", "INDEX", "INNER", "INOUT", "INSENSITIVE", "INSERT", "INSERTING", "INSTALL",
            "INSTEAD", "INT", "INTEGER", "INTEGRATED", "INTERSECT", "INTO", "IS", "ISOLATION", "JOIN", "JSON",
            "KERBEROS", "KEY", "LATERAL", "LEFT", "LIKE", "LIMIT", "LOCK", "LOGIN", "LONG", "MATCH", "MEMBERSHIP",
            "MERGE", "MESSAGE", "MODE", "MODIFY", "NATURAL", "NCHAR", "NEW", "NO", "NOHOLDLOCK", "NOT", "NOTIFY",
            "NULL", "NUMERIC", "NVARCHAR", "OF", "OFF", "ON", "OPEN", "OPENSTRING", "OPENXML", "OPTION", "OPTIONS",
            "OR", "ORDER", "OTHERS", "OUT", "OUTER", "OVER", "PASSTHROUGH", "PRECISION", "PREPARE", "PRIMARY",
            "PRINT", "PRIVILEGES", "PROC", "PROCEDURE", "PUBLICATION", "RAISERROR", "READTEXT", "REAL", "REFERENCE",
            "REFERENCES", "REFRESH", "RELEASE", "REMOTE", "REMOVE", "RENAME", "REORGANIZE", "RESOURCE", "RESTORE",
            "RESTRICT", "RETURN", "REVOKE", "RIGHT", "ROLLBACK", "ROLLUP", "ROW", "ROWTYPE", "SAVE", "SAVEPOINT",
            "SCROLL", "SELECT", "SENSITIVE", "SESSION", "SET", "SETUSER", "SHARE", "SMALLINT", "SOME", "SPATIAL",
            "SQLCODE", "SQLSTATE", "START", "STOP", "SUBTRANS", "SUBTRANSACTION", "SYNCHRONIZE", "TABLE",
            "TEMPORARY", "THEN", "TIME", "TIMESTAMP", "TINYINT", "TO", "TOP", "TRAN", "TREAT", "TRIGGER", "TRUNCATE",
            "TSEQUAL", "UNBOUNDED", "UNION", "UNIQUE", "UNIQUEIDENTIFIER", "UNKNOWN", "UNNEST", "UNSIGNED", "UPDATE",
            "UPDATING", "USER", "USING", "VALIDATE", "VALUES", "VARBINARY", "VARBIT", "VARCHAR", "VARIABLE",
            "VARRAY", "VARYING", "VIEW", "WAIT", "WAITFOR", "WHEN", "WHERE", "WHILE", "WINDOW", "WITH", "WITHIN",
            "WORK", "WRITETEXT", "XML");

    /** 문장 사이에 세미콜론이 필요 없어 예약어 별칭이 다음 문장의 시작이 되는 방언의 예약어. */
    private static final Map<String, Set<String>> STATEMENT_START_RESERVED = Map.of(
            "tsql", TSQL_RESERVED,
            "sybase", SYBASE_RESERVED,
            "sap_iq", SAP_IQ_RESERVED);

    public static Compilation compile(String sql, String dialectToken) {
        Dialect dialect;
        try {
            dialect = Dialect.of(dialectToken);
        } catch (IllegalArgumentException e) {
            return new Compilation(false, List.of(e.getMessage()), null, null, null, null);
        }

        List<List<Token>> segments;
        try {
            segments = statements(sql, dialect);
        } catch (RuntimeException e) {
            return new Compilation(false, List.of(String.valueOf(e.getMessage())), null, null, null, null);
        }
        if (segments.isEmpty()) {
            return new Compilation(false, List.of("문장이 없다"), 0, null, null, null);
        }
        if (segments.size() != 1) {
            return new Compilation(true, List.of(), segments.size(), null, null, null, 1);
        }

        String verb = writeVerb(segments.get(0));
        if (verb != null) {
            return new Compilation(true, List.of(), 1, false, verb, null, 2);
        }
        if (hasExecutableComment(sql, dialect)) {
            return new Compilation(true, List.of("실행 주석(/*! … */)은 MySQL 이 실행하므로 읽기 전용으로 판정할 수 없다"),
                    1, false, segments.get(0).get(0).text().toUpperCase(Locale.ROOT), null, 4);
        }

        Expression root;
        try {
            root = SqlAst.parseOne(sql, dialect);
        } catch (RuntimeException e) {
            return new Compilation(false, List.of(String.valueOf(e.getMessage())), 1, null, null, null);
        }
        Reading writes = AstNodes.isQuery(root) ? writesWhileReading(root, dialect.token()) : null;
        boolean readOnly = AstNodes.isQuery(root) && writes == null;
        int row = readOnly ? 0 : writes == null ? 2 : writes.row();
        return new Compilation(true, writes == null ? List.of() : List.of(writes.reason()), 1, readOnly,
                root.kind().toUpperCase(Locale.ROOT), readOnly ? outputColumns(root) : null, row);
    }

    /**
     * 조회 모양의 문장이 실행되며 무언가를 바꾸는 이유 — 없으면 {@code null}. 운영 DB 연결은 읽기 전용이 아니라서
     * 여기서 새면 그대로 고객사 DB 에 닿는다.
     */
    private static Reading writesWhileReading(Expression root, String dialectToken) {
        String hidden = statementHiddenAsAlias(root, dialectToken);
        if (hidden != null) {
            // DB 는 그 별칭에서 문장이 하나 더 시작한다고 읽는다 — 문장이 여럿이라는 줄이다.
            return new Reading(1, "인용 없는 별칭 " + hidden + " 은 DB 가 다음 문장의 시작으로 읽는다 — 별칭이면 인용해서 적는다");
        }
        if (locksRows(root)) {
            return new Reading(3, "잠금 절·잠금 힌트가 행을 잠근다");
        }
        String call = sideEffectCall(root, dialectToken);
        return call == null ? null : new Reading(5, call + " 은 DB 또는 그 밖의 상태를 바꾸는 함수다");
    }

    /** 인용 없이 예약어로 적힌 컬럼·테이블 별칭 — 없으면 {@code null}. 세미콜론 없이 문장이 끝나는 방언만 본다. */
    private static String statementHiddenAsAlias(Expression root, String dialectToken) {
        Set<String> reserved = STATEMENT_START_RESERVED.get(dialectToken);
        if (reserved == null) {
            return null;
        }
        List<Expression> names = new ArrayList<>();
        for (Alias alias : root.findAll(Alias.class)) {
            names.add(alias.node("alias"));
        }
        for (TableAlias alias : root.findAll(TableAlias.class)) {
            names.add(alias.node("this"));
        }
        for (Expression name : names) {
            if (name instanceof Identifier identifier && !identifier.quoted()
                    && reserved.contains(identifier.name().toUpperCase(Locale.ROOT))) {
                return identifier.name();
            }
        }
        return null;
    }

    /**
     * 원문의 토큰 사이(주석·공백만 사는 자리)에 MySQL·MariaDB 실행 주석이 있는가. 토크나이저는 이것을 주석으로
     * 버리므로 트리에서는 보이지 않는다 — 원문에서 가린다. 문자열 안의 같은 글자는 토큰 안이라 걸리지 않는다.
     */
    public static boolean hasExecutableComment(String sql, Dialect dialect) {
        if (!"mysql".equals(dialect.token())) {
            return false;
        }
        int gapStart = 0;
        for (Token token : dialect.tokenizer(sql).tokenize()) {
            if (token.start() > gapStart && opensExecutableComment(sql.substring(gapStart, token.start()))) {
                return true;
            }
            gapStart = Math.max(gapStart, token.end());
        }
        return gapStart < sql.length() && opensExecutableComment(sql.substring(gapStart));
    }

    private static boolean opensExecutableComment(String gap) {
        String upper = gap.toUpperCase(Locale.ROOT);
        return upper.contains("/*!") || upper.contains("/*M!");
    }

    /** 차단 목록에 든 호출의 원문 이름(괄호 포함) — 없으면 {@code null}. */
    private static String sideEffectCall(Expression root, String dialectToken) {
        List<SideEffect> found = sideEffects(root, dialectToken);
        return found.isEmpty() ? null : found.get(0).call();
    }

    /** 트리 안의 SX-C5 호출 전부, 찾은 순서대로. */
    static List<SideEffect> sideEffects(Expression root, String dialectToken) {
        Map<String, String> blocked = SIDE_EFFECT_FUNCTIONS.getOrDefault(dialectToken, Map.of());
        List<SideEffect> found = new ArrayList<>();
        for (Anonymous call : root.findAll(Anonymous.class)) {
            String name = call.string("this").toUpperCase(Locale.ROOT);
            String qualifier = qualifierOf(call);
            String effect = effectOf(blocked, name);
            if (effect == null && qualifier != null) {
                effect = effectOf(blocked, qualifier.toUpperCase(Locale.ROOT) + "." + name);
            }
            if (effect != null) {
                found.add(new SideEffect(call.string("this") + "()", effect, call));
            }
        }
        if ("databricks".equals(dialectToken)) {
            String path = pathQueriedTable(root);
            if (path != null) {
                found.add(new SideEffect(path, "reads a file by path"));
            }
        }
        Set<String> pseudoColumns = NEXTVAL_PSEUDO_COLUMN.get(dialectToken);
        if (pseudoColumns != null) {
            for (Column column : root.findAll(Column.class)) {
                if (column.qualifier() != null && column.name() != null
                        && pseudoColumns.contains(column.name().toUpperCase(Locale.ROOT))) {
                    found.add(new SideEffect(column.qualifier() + "." + column.name(), "changes a sequence value"));
                }
            }
        }
        return found;
    }

    /**
     * 읽지 않은 원문 조각의 토큰에서 찾은 SX-C5 호출 — 트리가 없어도 {@code 이름(} 과 {@code seq.NEXTVAL} 모양은 보인다.
     * 문자열 안의 같은 글자는 토큰 안이라 걸리지 않는다.
     */
    static List<SideEffect> sideEffects(List<Token> tokens, String dialectToken) {
        Map<String, String> blocked = SIDE_EFFECT_FUNCTIONS.getOrDefault(dialectToken, Map.of());
        Set<String> pseudoColumns = NEXTVAL_PSEUDO_COLUMN.getOrDefault(dialectToken, Set.of());
        List<SideEffect> found = new ArrayList<>();
        for (int index = 0; index < tokens.size(); index++) {
            Token token = tokens.get(index);
            if (token.type() != TokenType.IDENTIFIER && token.type() != TokenType.KEYWORD) {
                continue;
            }
            String name = token.text().toUpperCase(Locale.ROOT);
            boolean qualified = index >= 2 && tokens.get(index - 1).type() == TokenType.DOT;
            String qualifier = qualified ? tokens.get(index - 2).text().toUpperCase(Locale.ROOT) : null;
            if (index + 1 < tokens.size() && tokens.get(index + 1).type() == TokenType.L_PAREN) {
                String effect = effectOf(blocked, name);
                if (effect == null && qualifier != null) {
                    effect = effectOf(blocked, qualifier + "." + name);
                }
                if (effect != null) {
                    found.add(new SideEffect(token.text() + "()", effect));
                }
            } else if (qualified && pseudoColumns.contains(name)) {
                found.add(new SideEffect(tokens.get(index - 2).text() + "." + token.text(), "changes a sequence value"));
            }
        }
        return found;
    }

    /** 파일 형식 이름을 schema 자리에 쓴 {@code delta.`s3://…`} — 함수 호출이 아니라 {@code READ_*} 에 안 걸리는 파일 직접 조회. */
    private static final Set<String> DATABRICKS_FILE_FORMATS = Set.of(
            "DELTA", "PARQUET", "CSV", "JSON", "TEXT", "ORC", "AVRO", "BINARYFILE");

    private static String pathQueriedTable(Expression root) {
        for (Table table : root.findAll(Table.class)) {
            if (table.node("catalog") == null && table.node("db") instanceof Identifier format
                    && DATABRICKS_FILE_FORMATS.contains(format.name().toUpperCase(Locale.ROOT))
                    && table.node("this") instanceof Identifier) {
                return format.name() + ".`…`";
            }
        }
        return null;
    }

    /** 그 이름이 하는 일 — 목록에 없으면 {@code null}. */
    private static String effectOf(Map<String, String> blocked, String name) {
        String exact = blocked.get(name);
        if (exact != null) {
            return exact;
        }
        for (Map.Entry<String, String> entry : blocked.entrySet()) {
            String pattern = entry.getKey();
            if (pattern.endsWith("*") && name.startsWith(pattern.substring(0, pattern.length() - 1))) {
                return entry.getValue();
            }
        }
        return null;
    }

    /** 호출의 바로 위 한정자 — FROM 의 행 반환 함수는 한정자를 감싼 {@link Table} 이 든다. */
    private static String qualifierOf(Anonymous call) {
        Expression db = call.node("db");
        if (db == null && call.parent() instanceof Table table && table.node("this") == call) {
            db = table.node("db");
        }
        return db instanceof Identifier identifier ? identifier.name() : null;
    }

    /**
     * 세미콜론으로 문장을 가른다 — 문자열·주석 안의 세미콜론에 속지 않으려고 토크나이저를 쓴다.
     * 개수 자체가 게이트의 판정 재료라 이 셈이 틀리면 여러 문장이 한 문장으로 통과한다.
     */
    static List<List<Token>> statements(String sql, Dialect dialect) {
        List<List<Token>> segments = new ArrayList<>();
        List<Token> current = new ArrayList<>();
        for (Token token : dialect.tokenizer(sql).tokenize()) {
            if (token.type() == TokenType.EOF) {
                break;
            }
            if (token.type() == TokenType.SEMICOLON) {
                if (!current.isEmpty()) {
                    segments.add(current);
                    current = new ArrayList<>();
                }
                continue;
            }
            current.add(token);
        }
        if (!current.isEmpty()) {
            segments.add(current);
        }
        return segments;
    }

    private static String writeVerb(List<Token> statement) {
        String first = statement.get(0).text().toUpperCase(Locale.ROOT);
        return WRITE_VERBS.contains(first) ? first : null;
    }

    /**
     * 트리 어느 SELECT 든 잠금 절이나 잠금 테이블 힌트가 있는가 — 하위 질의·CTE 안의 잠금도 문장 전체를 잠그는
     * 질의로 만든다.
     *
     * <p>잠그지 않는다는 선언({@code FOR READ ONLY}·{@code FOR FETCH ONLY}·{@code WITH (NOLOCK)} 류)만 빼고
     * 나머지는 모르는 잠금이라도 잠금으로 본다. 운영 DB 연결은 읽기 전용이 아니라서 여기서 새면 고객사 테이블에
     * 행 잠금이 걸린다.
     */
    private static boolean locksRows(Expression root) {
        for (Lock lock : root.findAll(Lock.class)) {
            String mode = lock.string("this");
            if (!"READ ONLY".equalsIgnoreCase(mode) && !"FETCH ONLY".equalsIgnoreCase(mode)) {
                return true;
            }
        }
        for (WithTableHint hint : root.findAll(WithTableHint.class)) {
            for (Expression item : hint.list("expressions")) {
                if (!(item instanceof Var word) || !NON_LOCKING_TABLE_HINTS.contains(
                        word.string("this").toUpperCase(Locale.ROOT))) {
                    return true;
                }
            }
        }
        for (BareTableHint hint : root.findAll(BareTableHint.class)) {
            if (!NON_LOCKING_TABLE_HINTS.contains(hint.string("this").toUpperCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 최외곽 SELECT 의 출력 컬럼 이름을 <b>순서대로</b>. 하나라도 이름을 단정할 수 없으면 전부
     * 버린다({@code null}) — 자리와 이름이 어긋난 목록은 없는 것보다 나쁘다.
     */
    private static List<String> outputColumns(Expression root) {
        Select select = outermostSelect(root);
        if (select == null) {
            return null;
        }
        List<Expression> projections = select.projections();
        if (projections.isEmpty()) {
            return null;
        }
        List<String> names = new ArrayList<>();
        for (Expression projection : projections) {
            String name = outputName(projection);
            if (name == null) {
                return null;
            }
            names.add(name);
        }
        return names;
    }

    /** 집합 연산의 헤더는 <b>첫 갈래</b>가 정한다 — 뒤 갈래의 이름은 결과에 안 나온다. */
    private static Select outermostSelect(Expression node) {
        Expression at = node;
        for (int guard = 0; guard < 64 && at != null; guard++) {
            if (at instanceof Select select) {
                return select;
            }
            at = at instanceof SetOperation || at instanceof Subquery ? at.node("this") : null;
        }
        return null;
    }

    /**
     * 이 projection 이 결과 헤더에 <b>어떤 이름</b>으로 나오나. 단정할 수 없으면 {@code null}.
     *
     * <p>캐스트는 값을 옮기지 않으므로 헤더도 옮기지 않는다 — {@code CAST(a AS INT)} 의 헤더는
     * DB 에서도 {@code a} 다. 이걸 "이름 없는 식" 으로 접으면 캐스트 하나 때문에 목록 전체가
     * 버려진다.
     */
    private static String outputName(Expression projection) {
        Expression node = projection;
        for (int guard = 0; guard < 16; guard++) {
            if (node instanceof Alias alias) {
                return SelectAliasTrace.aliasNameOf(alias);
            }
            if (node instanceof Cast || node instanceof TryCast) {
                node = node.node("this");
                continue;
            }
            break;
        }
        if (node instanceof Star) {
            return null;  // 스키마 없이 펼 수 없다
        }
        if (node instanceof Column column) {
            return column.node("this") instanceof Star ? null : column.name();
        }
        if (node instanceof Literal literal) {
            // 상수 자리는 DB 마다 이름이 다르지만(`?column?` 등) 미리보기에는 적힌 값을 보인다.
            return literal.value();
        }
        return null;  // 이름 없는 식 — 실행 시 DB 가 이름을 정한다
    }

    /** 응답 wire 모양 — 소비자가 읽는 키 이름은 계약이다. */
    public static Map<String, Object> toWire(Compilation compilation) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("success", true);
        Map<String, Object> parse = new LinkedHashMap<>();
        parse.put("valid", compilation.valid());
        parse.put("errors", compilation.errors());
        out.put("parse", parse);
        out.put("statement_count", compilation.statementCount());
        out.put("statement_type", compilation.statementType());
        out.put("output_columns", compilation.outputColumns());
        out.put("read_only", compilation.readOnly());
        return out;
    }
}
