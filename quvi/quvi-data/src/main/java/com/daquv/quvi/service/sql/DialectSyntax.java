package com.daquv.quvi.service.sql;

import java.util.Optional;
import java.util.regex.Pattern;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;

/**
 * 대상 DB 방언에 따라 갈리는 SQL 조각 — 식별자 인용, 테이블 한정, 문자열 CAST, 문자 길이.
 *
 * <p>계약 — 모든 {@code switch} 는 {@code default} 를 두지 않는다. 새 {@link DbType} 이 추가되면
 * 여기서 컴파일이 깨져야 한다: 조용히 기본값으로 떨어지면 그 방언에서만 런타임에 실패한다.
 */
public final class DialectSyntax {

    private static final Pattern SAFE_IDENTIFIER = Pattern.compile("^[A-Za-z0-9_-]+$");

    // 인용 없이 써도 이름 하나로 읽히는 모양.
    private static final Pattern BARE_IDENTIFIER = Pattern.compile("[\\p{L}_][\\p{L}\\p{N}_$#]*");

    private DialectSyntax() {}

    /**
     * 식별자 한 조각을 방언 quote 로 감싼다. 목적은 <b>대소문자 보존</b> — unquoted 면 PostgreSQL 은
     * 소문자로, Oracle 은 대문자로 접어버려 카탈로그가 준 이름과 어긋난다.
     *
     * <p>함정 — 인용부호를 transport 술어({@code isBigQuery()})로 고르면 PROXY 으로 붙은 BigQuery
     * DbSource 가 큰따옴표를 받아 통째로 깨진다. {@code transport()} 가 PROXY 을 먼저 반환하므로
     * 그 조합에서 {@code isBigQuery()} 는 영원히 false 다.
     */
    public static String quoteIdentifier(DbSource conn, String identifier) {
        String q = identifierQuote(conn);
        return q + identifier + q;
    }

    /** 감쌀 인용부호가 없어 식별자가 맨이름으로 SQL 에 실리는 방언인가 — 그런 방언에서는 연산자·괄호도 이름을 가른다. */
    public static boolean leavesIdentifiersBare(DbSource conn) {
        return identifierQuote(conn).isEmpty();
    }

    private static String identifierQuote(DbSource conn) {
        return switch (conn.getDbType()) {
            // ANSI_QUOTES 가 꺼져 있으면 MySQL/MariaDB 에서 " 는 문자열 리터럴이 된다 → 백틱.
            // BigQuery 는 컬럼/별칭 조각이 백틱이고(테이블 경로는 통째로 감싸는 규칙이 따로 있다),
            // Databricks(Spark SQL)도 기본 설정에서 " 가 문자열 리터럴이다.
            // CUBRID 는 셋(`…` · "…" · [ … ]) 다 받지만 백틱만 설정과 무관하게 식별자다 — `ansi_quotes`
            // 를 끈 배포에서 "…" 는 문자열이 되고, 그러면 WHERE 가 에러 없이 상수 비교로 바뀐다.
            // SQLite 도 셋 다 받지만 "…" 는 그 이름의 컬럼이 없으면 문자열로 되읽힌다 — 백틱은 그러지 않는다.
            case MYSQL, MARIA, BIGQUERY, DATABRICKS, CUBRID, SQLITE -> "`";
            // SAP IQ 는 quoted_identifier 기본 on 이라 "…" 가 식별자다 — 같은 jConnect 로 붙는 ASE 와 반대다.
            case POSTGRESQL, MSSQL, ORACLE, DB2, REDSHIFT, SNOWFLAKE, DUCKDB, TIBERO, CLICKHOUSE, SAP_IQ -> "\"";
            // ASE 기본값(quoted_identifier off)에서 "…" 는 문자열이고 대괄호는 없다 — 감쌀 부호가 없어
            // 그대로 낸다. 감싸면 에러 없이 문자열 리터럴이 되어 WHERE 가 상수 비교로 바뀐다.
            // SOQL 에는 인용 식별자 자체가 없다.
            case SYBASE, SALESFORCE -> "";
        };
    }

    /** {@code catalog.schema.table} 한정. schema 가 없으면 catalog 도 붙이지 않는다 — 가운데를 비운
     *  {@code "cat".."tbl"} 은 어느 방언에서도 안 된다. */
    public static String qualify(DbSource conn, String schema, String table) {
        return qualify(conn, resolveCatalog(conn), schema, table);
    }

    /** {@link #qualify(DbSource, String, String)} 과 같되 catalog 를 연결에서 유도하지 않고 받는다. null 이면 붙이지 않는다. */
    public static String qualify(DbSource conn, String catalog, String schema, String table) {
        // BigQuery 는 project.dataset.table 전체를 백틱 하나로 감싼다 (`p.d.t`) — 조각별 quote 가 아니다.
        if (conn.getDbType() == DbType.BIGQUERY) {
            String path = (catalog != null ? catalog + "." : "")
                    + (schema == null || schema.isBlank() ? "" : schema + ".")
                    + table;
            return "`" + path + "`";
        }
        String qualified = quoteIdentifier(conn, table);
        if (schema == null || schema.isBlank()) {
            return qualified;
        }
        qualified = quoteIdentifier(conn, schema) + "." + qualified;
        return catalog != null ? quoteIdentifier(conn, catalog) + "." + qualified : qualified;
    }

    /**
     * {@link #qualify(DbSource, String, String, String)} 과 같되 schema 가 DB Source 의 기본 schema 다. 카탈로그가 준 철자가 아니라
     * 사람이 적은 이름이라 quote 하면 대소문자만 다르게 적은 연결(Oracle 의 {@code sales})이 깨진다 — 질의 경로처럼 맨이름으로 싣는다.
     */
    public static String qualifyInDefaultSchema(DbSource conn, String catalog, String schema, String table) {
        if (conn.getDbType() == DbType.BIGQUERY || schema == null || !BARE_IDENTIFIER.matcher(schema).matches()) {
            return qualify(conn, catalog, schema, table);
        }
        String qualified = schema + "." + quoteIdentifier(conn, table);
        return catalog != null ? quoteIdentifier(conn, catalog) + "." + qualified : qualified;
    }

    /** FROM 절 앞자리에 실을 catalog. 없으면 null — catalog 미한정(2-part)이 안전 기본이다. */
    public static String resolveCatalog(DbSource conn) {
        // gateway session 이 current catalog 를 안 걸면 2-part 가 조용히 실패하므로 quvi-data 가 공급한다.
        if (conn.isProxy()) {
            return conn.resolveCatalogQualifier();
        }
        // BigQuery SDK client 는 이미 project 로 만들어져 dataset.table 로도 해석된다 → 미심쩍으면 생략.
        String project = conn.getDatabaseName();
        return conn.isBigQuery() && project != null && SAFE_IDENTIFIER.matcher(project).matches()
                ? project : null;
    }

    /** 값 비교·목록을 전부 문자열로 맞추기 위한 방언별 CAST. CAST 가 없는 방언은 값 그대로다. */
    public static String castToString(DbSource conn, String ref) {
        String type = switch (conn.getDbType()) {
            // SOQL 에는 CAST 가 없다 — 문자열이 아닌 field 를 문자열과 견주면 Salesforce 가 거절한다.
            case SALESFORCE -> null;
            // MySQL/MariaDB 의 CAST 는 VARCHAR(n) 을 받지 않는다 (CHAR/DECIMAL/... 만).
            case MYSQL, MARIA -> "CHAR";
            case ORACLE, TIBERO -> "VARCHAR2(4000)";
            case BIGQUERY -> "STRING";
            // ASE 의 varchar 상한은 페이지 크기에 매인다 — 2K 페이지 서버(12.5 계열 기본)에서 1962 바이트.
            case SYBASE -> "VARCHAR(1900)";
            // ClickHouse 의 문자열은 길이를 받지 않는다 — VARCHAR(n) 을 쓰면 그 방언에서만 CAST 가 깨진다.
            case CLICKHOUSE -> "String";
            // 타입 이름이 아니라 affinity 로 읽는다 — VARCHAR(4000) 도 받지만 길이는 무시된다.
            case SQLITE -> "TEXT";
            case POSTGRESQL, MSSQL, DB2, REDSHIFT, SNOWFLAKE, DATABRICKS, DUCKDB, CUBRID, SAP_IQ -> "VARCHAR(4000)";
        };
        return type == null ? ref : "CAST(" + ref + " AS " + type + ")";
    }

    /**
     * 문자열 길이 함수. ANSI {@code CHAR_LENGTH} 를 모든 방언이 들지는 않아 방언별로 이름이 갈린다.
     *
     * <p>계약 — 이 값은 <b>같은 내용이면 어느 방언에서나 같아야</b> 하는 용도(변경 토큰)로 쓰인다.
     * 그래서 바이트 길이 함수({@code LENGTHB}·{@code DATALENGTH})를 고르지 않는다 — 같은 문자열이
     * 인코딩에 따라 다른 수를 낸다.
     */
    public static String charLength(DbSource conn, String ref) {
        String fn = switch (conn.getDbType()) {
            case MSSQL, SYBASE -> "LEN";
            // SQLite 의 LENGTH 는 문자열이면 글자 수다(바이트는 BLOB 일 때만).
            case ORACLE, TIBERO, BIGQUERY, DATABRICKS, SNOWFLAKE, SQLITE -> "LENGTH";
            case MYSQL, MARIA, POSTGRESQL, DB2, REDSHIFT, DUCKDB, CLICKHOUSE, CUBRID, SAP_IQ -> "CHAR_LENGTH";
            case SALESFORCE -> throw new IllegalArgumentException("SOQL 에는 문자열 길이 함수가 없습니다.");
        };
        return fn + "(" + ref + ")";
    }

    /**
     * SQL 문장 안에 넣는 행 상한 조각. transport 가 상한을 걸 수 있으면 빈 조각이고, gateway 처럼
     * 결과를 통째로 materialize 하는 transport 에서만 실제 문법이 나온다
     * ({@link DbSource#requiresRowCapInSql()}).
     *
     * <p>둘로 나눈 이유는 MSSQL 이다: {@code TOP (n)} 은 SELECT 목록 자리라 문장 끝에 덧붙일 수 없다.
     * 그래서 <b>SQL 을 조립하는 쪽이</b> 상한을 제 자리에 넣는다 — 나중에 서브쿼리로 감싸 붙이면
     * 정렬이 한 겹 내려가 "상위 N" 이 아닌 임의의 N 이 잘려 나온다.
     */
    public record RowCap(String prefix, String suffix) {
        public boolean isNone() {
            return prefix.isEmpty() && suffix.isEmpty();
        }
    }

    private static final RowCap NO_CAP = new RowCap("", "");

    /** {@code rows} 행까지만. JDBC/BigQuery 는 transport 가 끊으므로 빈 조각이다. */
    public static RowCap rowCap(DbSource conn, int rows) {
        if (!conn.requiresRowCapInSql()) {
            return NO_CAP;
        }
        return switch (conn.getDbType()) {
            // TOP 은 SELECT 목록 자리 — 괄호를 쓰는 형태가 표준이다.
            case MSSQL -> new RowCap("TOP (" + rows + ") ", "");
            // ASE 는 12.5.3 부터 TOP 을 받고 괄호는 받지 않는다. 그 이전 판은 SET ROWCOUNT 뿐이라
            // 문장 안에 상한을 넣을 수 없다 — 그런 배포가 오면 여기가 아니라 gateway 가 끊어야 한다.
            case SYBASE -> new RowCap("TOP " + rows + " ", "");
            // IQ 도 괄호 없는 TOP 이다. LIMIT 은 판·옵션에 따라 갈려 고르지 않는다.
            case SAP_IQ -> new RowCap("TOP " + rows + " ", "");
            // ANSI 형태. Oracle 은 12.1+ 에서만 지원한다(11g 이하는 ROWNUM 이 필요). Tibero 는 6 이상.
            case ORACLE, DB2, TIBERO -> new RowCap("", " FETCH FIRST " + rows + " ROWS ONLY");
            case POSTGRESQL, MYSQL, MARIA, BIGQUERY, REDSHIFT, SNOWFLAKE, DATABRICKS, DUCKDB,
                 CLICKHOUSE, CUBRID, SQLITE, SALESFORCE -> new RowCap("", " LIMIT " + rows);
        };
    }

    /**
     * 앞 {@code offset} 행을 건너뛰고 {@code rows} 행까지 — 질의 <b>끝에 덧붙이는</b> 절. 문장 안에서 건너뛸 수 없는
     * 방언이면 empty 다(호출자가 드라이버에서 건너뛴다).
     *
     * <p>계약 — {@code ordered} 는 최외곽 질의가 {@code ORDER BY} 로 끝나는가다. MSSQL 의 {@code OFFSET} 은 그 뒤에만
     * 올 수 있어 정렬 없는 질의엔 empty 다.
     */
    public static Optional<String> rowWindowTail(DbType dbType, long offset, long rows, boolean ordered) {
        return switch (dbType) {
            // Oracle 12.1+·Tibero 6+·Db2 11.1+ — FETCH FIRST 상한(rowCap)과 같은 판 하한이다.
            case ORACLE, TIBERO, DB2 -> Optional.of(ansiWindow(offset, rows));
            // 2012+. OFFSET 은 ORDER BY 의 일부라 정렬 없이 붙이면 문법 오류다.
            case MSSQL -> ordered ? Optional.of(ansiWindow(offset, rows)) : Optional.empty();
            // Databricks 는 Runtime 11.3+ 에서 OFFSET 을 받는다.
            case POSTGRESQL, MYSQL, MARIA, BIGQUERY, REDSHIFT, SNOWFLAKE, DATABRICKS, DUCKDB,
                 CLICKHOUSE, CUBRID, SQLITE, SALESFORCE -> Optional.of("LIMIT " + rows + " OFFSET " + offset);
            // ASE 는 TOP 뿐이다. IQ 의 START AT 은 SELECT 목록 자리라 끝에 덧붙일 수 없다(rowWindow 가 감싸서 건다).
            case SYBASE, SAP_IQ -> Optional.empty();
        };
    }

    /**
     * {@link #rowWindowTail} 의 감싸는 형태 — 바깥 {@code SELECT * FROM (...)} 에 거는 조각. 감싼 바깥 질의엔 정렬이
     * 없으므로 MSSQL 은 순서를 정하지 않는 {@code ORDER BY (SELECT NULL)} 을 함께 낸다.
     */
    public static Optional<RowCap> rowWindow(DbType dbType, long offset, long rows) {
        return switch (dbType) {
            case MSSQL -> Optional.of(new RowCap("", " ORDER BY (SELECT NULL) " + ansiWindow(offset, rows)));
            // START AT 은 1 부터 센다.
            case SAP_IQ -> Optional.of(new RowCap("TOP " + rows + " START AT " + (offset + 1) + " ", ""));
            // SOQL 은 FROM 에 질의를 두지 못해 감쌀 수 없다.
            case SYBASE, SALESFORCE -> Optional.empty();
            case ORACLE, TIBERO, DB2, POSTGRESQL, MYSQL, MARIA, BIGQUERY, REDSHIFT, SNOWFLAKE, DATABRICKS, DUCKDB,
                 CLICKHOUSE, CUBRID, SQLITE ->
                    rowWindowTail(dbType, offset, rows, false).map(tail -> new RowCap("", " " + tail));
        };
    }

    private static String ansiWindow(long offset, long rows) {
        return "OFFSET " + offset + " ROWS FETCH NEXT " + rows + " ROWS ONLY";
    }
}
