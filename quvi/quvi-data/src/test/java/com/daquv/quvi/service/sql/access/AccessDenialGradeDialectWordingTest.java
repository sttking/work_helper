package com.daquv.quvi.service.sql.access;

import com.daquv.quvi.entity.DbType;
import com.microsoft.sqlserver.jdbc.SQLServerException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.lang.reflect.Constructor;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: boundary — 열람 컬럼 제한이 걸린 실행이 이름 해소 실패로 죽으면 <b>어느 방언에서든</b> 같은 열 권한 등급으로 돌아간다.
 * 한 방언이라도 그 "그런 컬럼 없음" 문구를 못 알아보면 같은 위반이 그 배포에서만 도구 실패로 보인다.
 *
 * <p>드라이버가 클래스패스에 있는 내장형(H2·DuckDB·SQLite)은 실제 엔진이 낸 문구로 확인한다. 나머지는 각 엔진의 문구를 옮겨 적은
 * 것이다 — 실제 엔진 왕복은 container 가 필요하다.
 *
 * Rule: AS-I14, AS-A9
 */
class AccessDenialGradeDialectWordingTest {

    private static final AccessDenialGrade.ColumnRuleTables COLUMN_RULE_TABLES =
            new AccessDenialGrade.ColumnRuleTables(List.of("assets"), Map.of());

    /** 이름이 실리는 문구를 아직 확인하지 못한 방언 — 여기 이름이 남아 있는 동안 그 배포의 위반은 도구 실패로 보인다. */
    private static final Set<DbType> UNVERIFIED = Set.of(DbType.TIBERO);

    private record Wording(String message, String column) {
    }

    /** db_type → 그 엔진이 "그런 컬럼 없음" 으로 내는 문구와, 거기서 읽어야 할 컬럼. */
    private static final Map<DbType, List<Wording>> WORDINGS = Map.ofEntries(
            entry(DbType.POSTGRESQL, List.of(
                    new Wording("ERROR: column \"purchase_amount\" does not exist\n  Position: 8", "purchase_amount"),
                    new Wording("ERROR: column a.purchase_amount does not exist\n  Position: 8", "purchase_amount"))),
            entry(DbType.REDSHIFT, List.of(
                    new Wording("ERROR: column \"purchase_amount\" does not exist in assets", "purchase_amount"))),
            entry(DbType.MYSQL, List.of(
                    new Wording("Unknown column 'a.purchase_amount' in 'field list'", "purchase_amount"))),
            entry(DbType.MARIA, List.of(
                    new Wording("(conn=12) Unknown column 'purchase_amount' in 'field list'", "purchase_amount"))),
            entry(DbType.MSSQL, List.of(
                    new Wording("Invalid column name 'purchase_amount'.", "purchase_amount"))),
            entry(DbType.SYBASE, List.of(
                    new Wording("Invalid column name 'purchase_amount'.\n", "purchase_amount"))),
            entry(DbType.ORACLE, List.of(
                    new Wording("ORA-00904: \"E\".\"PURCHASE_AMOUNT\": invalid identifier", "PURCHASE_AMOUNT"))),
            entry(DbType.SNOWFLAKE, List.of(
                    new Wording("SQL compilation error: error line 1 at position 7\n"
                            + "invalid identifier 'PURCHASE_AMOUNT'", "PURCHASE_AMOUNT"),
                    new Wording("SQL compilation error: error line 1 at position 7\n"
                            + "invalid identifier 'A.PURCHASE_AMOUNT'", "PURCHASE_AMOUNT"),
                    new Wording("SQL compilation error: error line 1 at position 7\n"
                            + "invalid identifier '\"a\".\"고객번호\"'", "고객번호"))),
            entry(DbType.SALESFORCE, List.of(
                    new Wording("INVALID_FIELD: \nSELECT purchase_amount FROM Account\n       ^\nERROR at Row:1:Column:8\n"
                            + "No such column 'purchase_amount' on entity 'Account'. If you are attempting to use a custom"
                            + " field, be sure to append the '__c' after the custom field name.", "purchase_amount"))),
            entry(DbType.BIGQUERY, List.of(
                    new Wording("Unrecognized name: purchase_amount at [1:8]", "purchase_amount"),
                    new Wording("Unrecognized name: purchase_amount; Did you mean purchase_amt? at [1:8]",
                            "purchase_amount"),
                    new Wording("Name purchase_amount not found inside a at [1:10]", "purchase_amount"))),
            entry(DbType.DB2, List.of(
                    new Wording("DB2 SQL Error: SQLCODE=-206, SQLSTATE=42703, SQLERRMC=PURCHASE_AMOUNT, DRIVER=4.33.31",
                            "PURCHASE_AMOUNT"),
                    new Wording("\"A.PURCHASE_AMOUNT\" is not valid in the context where it is used.. "
                            + "SQLCODE=-206, SQLSTATE=42703, DRIVER=4.33.31", "PURCHASE_AMOUNT"))),
            entry(DbType.DATABRICKS, List.of(
                    new Wording("[UNRESOLVED_COLUMN.WITH_SUGGESTION] A column, variable, or function parameter with "
                            + "name `purchase_amount` cannot be resolved. Did you mean one of the following? [`id`]. "
                            + "SQLSTATE: 42703; line 1 pos 7", "purchase_amount"),
                    new Wording("[UNRESOLVED_COLUMN.WITH_SUGGESTION] A column or function parameter with name "
                            + "`a`.`purchase_amount` cannot be resolved. Did you mean one of the following? [`a`.`id`].",
                            "purchase_amount"),
                    new Wording("cannot resolve '`purchase_amount`' given input columns: [a.id]; line 1 pos 7",
                            "purchase_amount"))),
            entry(DbType.CLICKHOUSE, List.of(
                    new Wording("Code: 47. DB::Exception: Unknown expression identifier `purchase_amount` in scope "
                            + "SELECT purchase_amount FROM assets. Maybe you meant: ['id']. (UNKNOWN_IDENTIFIER)",
                            "purchase_amount"),
                    new Wording("Code: 47. DB::Exception: Identifier 'a.purchase_amount' cannot be resolved from "
                            + "table with name a. In scope SELECT a.purchase_amount FROM assets AS a. "
                            + "(UNKNOWN_IDENTIFIER)", "purchase_amount"),
                    new Wording("Code: 47. DB::Exception: Missing columns: 'purchase_amount' while processing query: "
                            + "'SELECT purchase_amount FROM assets', required columns: 'purchase_amount'. "
                            + "(UNKNOWN_IDENTIFIER)", "purchase_amount"))),
            entry(DbType.SAP_IQ, List.of(
                    new Wording("SQL Anywhere Error -143: Column 'purchase_amount' not found", "purchase_amount"))),
            entry(DbType.CUBRID, List.of(
                    new Wording("Semantic: before ' from assets'\npurchase_amount is not defined. "
                            + "select purchase_amount from assets", "purchase_amount"),
                    new Wording("Semantic: before ' from assets a'\na.purchase_amount is not defined. "
                            + "select a.purchase_amount from assets a", "purchase_amount"))),
            entry(DbType.DUCKDB, List.of(
                    new Wording("Binder Error: Referenced column \"purchase_amount\" not found in FROM clause!\n"
                            + "Candidate bindings: \"assets.id\"", "purchase_amount"),
                    new Wording("Binder Error: Table \"a\" does not have a column named \"purchase_amount\"",
                            "purchase_amount"))),
            entry(DbType.SQLITE, List.of(
                    new Wording("[SQLITE_ERROR] SQL error or missing database (no such column: a.purchase_amount)",
                            "purchase_amount"))));

    @Test
    void everyDbTypeHasAWordingOrIsNamedAsUnverified() {
        Set<DbType> missing = Arrays.stream(DbType.values())
                .filter(type -> WORDINGS.getOrDefault(type, List.of()).isEmpty())
                .collect(Collectors.toSet());

        assertThat(missing).isEqualTo(UNVERIFIED);
    }

    static Stream<Arguments> wordings() {
        return WORDINGS.entrySet().stream().flatMap(e -> e.getValue().stream()
                .map(w -> Arguments.of(e.getKey(), w.message(), w.column())));
    }

    @ParameterizedTest(name = "{0}: {1}")
    @MethodSource("wordings")
    void eachDialectsUnknownColumnWordingAnswersAtTheColumnGrade(DbType type, String dbMessage, String column) {
        AccessDenialGrade.ColumnDenied denied = AccessDenialGrade.fromDbError(COLUMN_RULE_TABLES, List.of(),
                new RuntimeException("bad SQL grammar", new SQLException(dbMessage)));

        assertThat(denied).as(type + " 의 문구를 알아보지 못했다").isNotNull();
        assertThat(denied.columns()).containsExactly(column);
        assertThat(denied.dbMessage()).isEqualTo(dbMessage);
    }

    static Stream<Arguments> localizedFailures() throws ReflectiveOperationException {
        return Stream.of(
                Arguments.of(new SQLException("오류: \"purchase_amount\" 이름의 칼럼은 없습니다\n  Position: 8", "42703")),
                Arguments.of(new SQLException("오류: a.purchase_amount 칼럼 없음\n"
                        + "  Hint: \"a.purchase_amt\" 칼럼", "42703")),
                Arguments.of(new SQLException("ERROR: 列a.purchase_amountは存在しません", "42703")),
                Arguments.of(new SQLException("FEHLER: Spalte »purchase_amount« existiert nicht", "42703")),
                Arguments.of(new SQLException("ERREUR: la colonne «\u00a0purchase_amount\u00a0» n'existe pas", "42703")),
                Arguments.of(new SQLException("ERREUR: la colonne a.purchase_amount n'existe pas", "42703")),
                Arguments.of(new SQLException("Unbekanntes Tabellenfeld 'a.purchase_amount' in field list", "42S22", 1054)),
                Arguments.of(sqlServerFailure("열 이름 'purchase_amount'이(가) 잘못되었습니다.", 207)));
    }

    // 문구와 번호를 함께 받는 생성자가 공개돼 있지 않다.
    private static SQLException sqlServerFailure(String message, int number) throws ReflectiveOperationException {
        Constructor<SQLServerException> constructor = SQLServerException.class.getDeclaredConstructor(
                String.class, String.class, int.class, Throwable.class);
        constructor.setAccessible(true);
        return constructor.newInstance(message, "S0001", number, null);
    }

    /** 서버나 로그인의 언어가 영어가 아니어도 코드로 알아보고, 이름은 그 언어의 문구에서 꺼낸다. */
    @ParameterizedTest(name = "{0}")
    @MethodSource("localizedFailures")
    void aFailureInAnotherLanguageAnswersAtTheColumnGrade(SQLException failure) {
        AccessDenialGrade.ColumnDenied denied = AccessDenialGrade.fromDbError(COLUMN_RULE_TABLES, List.of(),
                new RuntimeException("bad SQL grammar", failure));

        assertThat(denied).isNotNull();
        assertThat(denied.columns()).containsExactly("purchase_amount");
    }

    /** 이름을 꺼내지 못하면 목록을 모르는 테이블에서만 같은 등급이다 — 아는 목록은 대조할 이름이 없어 DB 의 실패 그대로다. */
    @Test
    void aFailureWithoutAReadableNameIsDeniedOnlyWhereTheListIsUnknown() {
        SQLException failure = new SQLException("오류: 칼럼 없음", "42703");

        AccessDenialGrade.ColumnDenied denied = AccessDenialGrade.fromDbError(COLUMN_RULE_TABLES, List.of(), failure);

        assertThat(denied).isNotNull();
        assertThat(denied.columns()).isEmpty();
        assertThat(denied.detail()).contains("assets", failure.getMessage()).doesNotContain("null");
        assertThat(AccessDenialGrade.fromDbError(new AccessDenialGrade.ColumnRuleTables(List.of(),
                Map.of("assets", Map.of("purchase_amount", "assets.purchase_amount"))), List.of(), failure)).isNull();
    }

    /** 207 은 SQL Server·Sybase 에서만 "그런 컬럼 없음" 이다 — ClickHouse 는 모호한 이름에 같은 번호를 쓴다. */
    @Test
    void anotherDriversSameNumberIsNotAColumnSignal() {
        SQLException failure = new SQLException("Code: 207. DB::Exception: Ambiguous identifier 'id'", "HY000", 207);

        assertThat(AccessDenialGrade.fromDbError(COLUMN_RULE_TABLES, List.of(), failure)).isNull();
    }

    @ParameterizedTest(name = "{0}: {1}")
    @CsvSource(delimiter = '|', value = {
            "jdbc:h2:mem:as_grade_wording_1|SELECT purchase_amount FROM assets|PURCHASE_AMOUNT",
            "jdbc:h2:mem:as_grade_wording_2|SELECT a.purchase_amount FROM assets a|PURCHASE_AMOUNT",
            "jdbc:h2:mem:as_grade_wording_3|SELECT \"고객번호\" FROM assets|고객번호",
            "jdbc:duckdb:|SELECT purchase_amount FROM assets|purchase_amount",
            "jdbc:duckdb:|SELECT a.purchase_amount FROM assets a|purchase_amount",
            "jdbc:duckdb:|SELECT \"고객번호\" FROM assets|고객번호",
            "jdbc:sqlite::memory:|SELECT purchase_amount FROM assets|purchase_amount",
            "jdbc:sqlite::memory:|SELECT a.purchase_amount FROM assets a|purchase_amount"})
    void anEmbeddedEnginesOwnWordingAnswersAtTheColumnGrade(String url, String sql, String column)
            throws SQLException {
        SQLException failure = failureOf(url, sql);

        AccessDenialGrade.ColumnDenied denied = AccessDenialGrade.fromDbError(COLUMN_RULE_TABLES, List.of(), failure);

        assertThat(denied).as(failure.getMessage()).isNotNull();
        assertThat(denied.columns()).containsExactly(column);
    }

    /** "그런 table 없음" 은 열 권한 신호가 아니다 — 넓게 잡으면 다른 실패까지 권한 문제로 보고된다. */
    @ParameterizedTest(name = "{0}")
    @CsvSource({
            "jdbc:h2:mem:as_grade_wording_4",
            "jdbc:duckdb:",
            "jdbc:sqlite::memory:"})
    void anEmbeddedEnginesMissingTableIsNotAColumnSignal(String url) throws SQLException {
        SQLException failure = failureOf(url, "SELECT id FROM no_such_table");

        assertThat(AccessDenialGrade.fromDbError(COLUMN_RULE_TABLES, List.of(), failure))
                .as(failure.getMessage()).isNull();
    }

    private static SQLException failureOf(String url, String sql) throws SQLException {
        try (Connection connection = DriverManager.getConnection(url)) {
            try (Statement statement = connection.createStatement()) {
                statement.execute("CREATE TABLE assets (id INT, \"고객명\" INT)");
            }
            try (Statement statement = connection.createStatement()) {
                statement.executeQuery(sql).close();
            } catch (SQLException e) {
                return e;
            }
        }
        throw new AssertionError(url + " 가 '" + sql + "' 를 거절하지 않았다");
    }
}
