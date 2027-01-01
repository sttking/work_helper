package com.daquv.quvi.service.columnprofile;

import java.util.regex.Pattern;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.columnprofile.ColumnProfileTargets.Location;
import com.daquv.quvi.service.sql.DialectSyntax;

/**
 * Column Profile 을 모으는 quvi-data 의 문장 둘 — 물리 표 하나를 읽는 집계 SELECT 이고, 방언에 따라 갈리는 것은 식별자 quote 와
 * PROXY 에서의 값 상한 조각뿐이다.
 *
 * <p>⛔ 값 상한을 방언 문법으로 직접 적지 말 것 — 상한은 읽는 쪽이 건다(드라이버 max rows, 한도 + 1행). 읽는 쪽이 걸 수 없는
 * PROXY 만 {@link DialectSyntax#rowCap} 조각으로 문장에 한도 + 1행을 싣는다 — gateway 는 결과를 통째로 materialize 하므로
 * 문장 밖에서는 모든 값 묶음을 받아 온다.
 *
 * @param valuesSql 값별 행 수, 빈도 내림차순. NULL 은 세지 않는다 — null 수는 {@code countsSql} 이 낸다
 * @param countsSql 한 행: 전체 행 수, NULL 이 아닌 행 수
 * @param valueCap  남길 값 묶음의 상한 — 이보다 한 묶음 더 읽혀야 "더 있음" 이다
 */
public record ProfilingStatement(String valuesSql, String countsSql, int valueCap) {

    // Salesforce 의 집계 결과는 다음 page 를 받을 수 없어 한 page(2,000 묶음)가 끝이다 — "더 있음" 을 볼 한 묶음을 남긴다.
    static final int SOQL_VALUE_CAP = 1_999;

    // quote 는 대소문자를 지키려는 것이지 이름을 escape 하지 않는다 — 감싸는 부호나 문장 경계가 든 이름은 quote 밖으로 빠진다.
    private static final Pattern UNSAFE = Pattern.compile("[\"`\\[\\];\\p{Cntrl}\\x{80}-\\x{9F}]");

    /**
     * @param defaultSchema 그 DB Source 의 기본 schema({@code InformationSchemaService#resolveSchema}) — {@code location} 의 schema 가
     *                      비었을 때만 쓴다. 없으면 null
     * @throws IllegalArgumentException 이름에 quote 밖으로 빠질 문자가 있거나, 방언 quote 가 이름 하나로 지키지 못할 문자가 있으면
     */
    public static ProfilingStatement of(DbSource connection, Location location, String defaultSchema) {
        DbType dialect = connection.getDbType();
        requireSafe(location.schemaName(), "schema", dialect);
        requireSafe(location.dbName(), "database", dialect);
        requireSafe(location.tableName(), "table", dialect);
        requireSafe(location.columnName(), "column", dialect);
        String table = physicalTable(connection, location, defaultSchema);
        String column = DialectSyntax.quoteIdentifier(connection, location.columnName());
        // 객체 이름은 한정하지 않는다 — SOQL 에는 schema 가 없다.
        if (dialect == DbType.SALESFORCE) {
            return soql(location.tableName(), location.columnName());
        }
        // 한도 + 1 — 한도 다음 한 묶음의 실재가 "더 있음" 이다. JDBC·BigQuery 에서는 빈 조각이다.
        DialectSyntax.RowCap cap = DialectSyntax.rowCap(connection, ColumnProfileStore.VALUE_CAP + 1);
        return new ProfilingStatement(
                "SELECT " + cap.prefix() + column + ", COUNT(*) FROM " + table
                        + " WHERE " + column + " IS NOT NULL"
                        + " GROUP BY " + column
                        + " ORDER BY COUNT(*) DESC" + cap.suffix(),
                "SELECT COUNT(*), COUNT(" + column + ") FROM " + table, ColumnProfileStore.VALUE_CAP);
    }

    // 질의 경로(SemanticRewrite)가 그 Semantic Table 에 붙이는 이름과 같은 표를 가리켜야 한다. database 를 조용히 빼면 연결의
    // database 에 있는 동명 표를 읽는다 — 다른 database 를 못 읽는 DBMS 에서는 그 DB 가 문장을 거절해 수집 실패로 남는다.
    private static String physicalTable(DbSource connection, Location location, String defaultSchema) {
        String database = location.dbName();
        String schema = location.schemaName();
        String table = location.tableName();
        if (schema == null) {
            return tableWithoutSchema(connection, database, defaultSchema, table);
        }
        if (database == null) {
            return DialectSyntax.qualify(connection, schema, table);
        }
        return switch (connection.getDbType()) {
            // 이름이 두 자리뿐이고 앞자리가 database 다.
            case MYSQL, MARIA -> DialectSyntax.qualify(connection, database, table);
            // 이름에 database 자리가 없다 — 질의 경로도 schema 만 붙인다.
            case ORACLE, TIBERO, SALESFORCE -> DialectSyntax.qualify(connection, schema, table);
            case POSTGRESQL, MSSQL, BIGQUERY, DB2, REDSHIFT, SNOWFLAKE, DATABRICKS, SYBASE, SAP_IQ, CLICKHOUSE, DUCKDB,
                 CUBRID, SQLITE -> isOwnDatabase(connection, database)
                    ? DialectSyntax.qualify(connection, schema, table)
                    : DialectSyntax.qualify(connection, database, schema, table);
        };
    }

    // schema 를 비운 표는 DB Source 의 기본 schema 에 있다. 한정하지 않으면 session 에 기본 schema 를 걸지 못하는 DBMS(Oracle 등)와
    // 위임한 연결에서 접속 계정의 동명 표를 읽는다.
    private static String tableWithoutSchema(DbSource connection, String database, String defaultSchema, String table) {
        return switch (connection.getDbType()) {
            // 이름이 두 자리뿐이고 앞자리가 database 다 — 비우면 질의 경로처럼 session 의 database 를 읽는다.
            case MYSQL, MARIA -> DialectSyntax.qualify(connection, database, table);
            case CLICKHOUSE, SQLITE -> database != null
                    ? DialectSyntax.qualify(connection, database, table)
                    : inDefaultSchema(connection, null, defaultSchema, table);
            // 이름에 database 자리가 없다.
            case ORACLE, TIBERO, SALESFORCE -> inDefaultSchema(connection, null, defaultSchema, table);
            case POSTGRESQL, MSSQL, BIGQUERY, DB2, REDSHIFT, SNOWFLAKE, DATABRICKS, SYBASE, SAP_IQ, DUCKDB, CUBRID -> {
                if (database == null || isOwnDatabase(connection, database)) {
                    yield inDefaultSchema(connection, null, defaultSchema, table);
                }
                // 기본 schema 도 없으면 질의 경로처럼 database 만 붙인다 — 빼면 연결의 database 에 있는 동명 표를 읽는다.
                yield defaultSchema == null ? DialectSyntax.qualify(connection, database, table)
                        : inDefaultSchema(connection, database, defaultSchema, table);
            }
        };
    }

    /** @param database null 이면 연결에서 유도한다 */
    private static String inDefaultSchema(DbSource connection, String database, String defaultSchema, String table) {
        requireSafe(defaultSchema, "schema", connection.getDbType());
        return DialectSyntax.qualifyInDefaultSchema(connection,
                database != null ? database : DialectSyntax.resolveCatalog(connection), defaultSchema, table);
    }

    // 연결 자신의 database 는 적지 않아도 같은 표다 — 적으면 세 자리 이름을 받지 않는 DBMS 와 대소문자만 다르게 적은 이름이 깨진다.
    // 위임한 연결의 databaseName 은 표시용 이름일 수 있어 근거가 되지 못한다.
    private static boolean isOwnDatabase(DbSource connection, String database) {
        return !connection.isProxy() && DbSource.catalogCovered(database, connection.readCatalog());
    }

    /**
     * SOQL 판 — {@code COUNT(*)}·{@code IS NOT NULL} 이 없어 {@code COUNT(Id)}·{@code != null} 로 같은 것을 센다. 값 묶음에는
     * {@code LIMIT} 을 문장에 싣는다: 집계 결과는 다음 page 를 받을 수 없어 묶음이 한 page 를 넘으면 Salesforce 가 문장을 거절한다.
     * 그래서 상한도 한 page 안이다.
     * Salesforce 가 묶을 수 없는 field(긴 글·암호화 등)는 값 묶음을 Salesforce 가 거절하고, 그 거절이 수집 실패로 남는다.
     */
    private static ProfilingStatement soql(String table, String column) {
        return new ProfilingStatement(
                "SELECT " + column + ", COUNT(Id) FROM " + table
                        + " WHERE " + column + " != null"
                        + " GROUP BY " + column
                        + " ORDER BY COUNT(Id) DESC LIMIT " + (SOQL_VALUE_CAP + 1),
                "SELECT COUNT(Id), COUNT(" + column + ") FROM " + table, SOQL_VALUE_CAP);
    }

    private static void requireSafe(String name, String what, DbType dialect) {
        if (name == null) {
            return;
        }
        if (UNSAFE.matcher(name).find()) {
            throw new IllegalArgumentException(what + " 이름에 식별자로 쓸 수 없는 문자가 있습니다: " + name);
        }
        String splitter = splitter(name, dialect);
        if (splitter != null) {
            throw new IllegalArgumentException(what + " 이름의 " + splitter + " " + dialect.toPromptLabel()
                    + " 문장에서 이름을 여럿으로 가릅니다: " + name);
        }
    }

    // 이름 하나를 지키는 것은 방언의 quote 다 — 위임하는 문장도 이 DB Source 방언의 quote 로 짜므로 transport 는 보지 않는다.
    private static String splitter(String name, DbType dialect) {
        boolean dot = name.indexOf('.') >= 0;
        boolean space = name.chars().anyMatch(c -> Character.isWhitespace(c) || Character.isSpaceChar(c));
        return switch (dialect) {
            // 표 경로 전체가 backtick 한 쌍이라 '.' 이 경로를 가른다.
            case BIGQUERY -> dot ? "'.' 은" : null;
            // 감쌀 부호가 없다 — '.' 은 한정으로, 공백은 다음 토큰으로 읽힌다.
            case SYBASE, SALESFORCE -> dot ? "'.' 은" : space ? "공백은" : null;
            case POSTGRESQL, MSSQL, ORACLE, MYSQL, DB2, MARIA, REDSHIFT, SNOWFLAKE, DATABRICKS, TIBERO, CLICKHOUSE,
                 DUCKDB, CUBRID, SQLITE, SAP_IQ -> null;
        };
    }
}
