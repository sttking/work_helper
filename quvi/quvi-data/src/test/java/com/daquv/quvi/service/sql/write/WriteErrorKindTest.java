package com.daquv.quvi.service.sql.write;

import java.sql.SQLException;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.DbType;

import cubrid.jdbc.driver.CUBRIDException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: boundary — how each engine reports refusing an approved write, read into the three kinds the Audit Log keeps:
 * a permission refusal comes as SQLState 42501 or 42502, class 28, or the dialect's own vendor code under a broad or
 * empty SQLState; a syntax or unknown-object error comes as SQLState class 42; anything else is other. A vendor code
 * means permission only on its own dialect. CUBRID leaves SQLState empty and gives only a negative engine code, and
 * refuses a write it parses as semantic error -494 — the same code as an unknown table — so only its wording tells the
 * two apart.
 */
class WriteErrorKindTest {

    @ParameterizedTest(name = "{0} {1}/{2} → {4}")
    @CsvSource(delimiter = '|', nullValues = "null", textBlock = """
            POSTGRESQL | 42501 | 0      | permission denied for table orders | PERMISSION_DENIED
            REDSHIFT   | 42501 | 0      | permission denied for relation orders | PERMISSION_DENIED
            DATABRICKS | 42501 | 1003   | [INSUFFICIENT_PERMISSIONS] Insufficient privileges | PERMISSION_DENIED
            POSTGRESQL | 28000 | 0      | invalid authorization | PERMISSION_DENIED
            ORACLE     | 42000 | 1031   | ORA-01031: insufficient privileges | PERMISSION_DENIED
            ORACLE     | 42000 | 41900  | ORA-41900: missing UPDATE privilege on S.ORDERS | PERMISSION_DENIED
            TIBERO     | null  | -17004 | TBR-17004: Permission denied | PERMISSION_DENIED
            TIBERO     | null  | 8053   | TBR-8053: Not enough privilege | PERMISSION_DENIED
            MYSQL      | 42000 | 1142   | UPDATE command denied to user | PERMISSION_DENIED
            MARIA      | 42000 | 1044   | Access denied for user to database | PERMISSION_DENIED
            MSSQL      | S0001 | 229    | The UPDATE permission was denied on the object | PERMISSION_DENIED
            MSSQL      | S0001 | 230    | The UPDATE permission was denied on the column | PERMISSION_DENIED
            SYBASE     | ZZZZZ | 229    | UPDATE permission denied on object orders | PERMISSION_DENIED
            SYBASE     | ZZZZZ | 10330  | UPDATE permission denied on object orders | PERMISSION_DENIED
            SAP_IQ     | 42501 | -121   | Permission denied: you do not have permission to update | PERMISSION_DENIED
            SAP_IQ     | ZZZZZ | 262    | Permission denied | PERMISSION_DENIED
            DB2        | 42501 | -551   | does not have the required authorization | PERMISSION_DENIED
            DB2        | 42502 | -552   | does not have the privilege to perform operation | PERMISSION_DENIED
            SNOWFLAKE  | 42501 | 3001   | SQL access control error: Insufficient privileges | PERMISSION_DENIED
            SNOWFLAKE  | null  | 3102   | Grant not executed | PERMISSION_DENIED
            CLICKHOUSE | 22000 | 497    | Not enough privileges | PERMISSION_DENIED
            CLICKHOUSE | 07000 | 164    | Cannot execute query in readonly mode | PERMISSION_DENIED
            CUBRID     | null  | -494   | Semantic: UPDATE is not authorized on sales.orders. | PERMISSION_DENIED
            CUBRID     | null  | -494   | 시멘틱: UPDATE 은(는) sales.orders 에 대해 권한이 없습니다. | PERMISSION_DENIED
            CUBRID     | null  | -159   | Update authorization failure. | PERMISSION_DENIED
            CUBRID     | null  | -494   | Semantic: orders.nope is not defined. | SYNTAX
            MSSQL      | S0001 | 497    | Variables are not allowed in the TABLESAMPLE clause | SYNTAX
            CUBRID     | null  | -551   | Cannot find volume information | OTHER
            POSTGRESQL | 42601 | 0      | syntax error | SYNTAX
            POSTGRESQL | 42P01 | 0      | relation does not exist | SYNTAX
            MYSQL      | 42000 | 1064   | You have an error in your SQL syntax | SYNTAX
            MSSQL      | S0002 | 208    | Invalid object name | SYNTAX
            POSTGRESQL | 23505 | 0      | duplicate key | OTHER
            POSTGRESQL | 40001 | 0      | could not serialize access | OTHER
            """)
    void anEngineRefusalIsReadIntoItsKind(DbType dbType, String sqlState, int vendorCode, String message,
                                          WriteErrorKind kind) {
        assertThat(WriteErrorKind.of(new SQLException(message, sqlState, vendorCode), dbType)).isEqualTo(kind);
    }

    @Test
    void theRefusalIsFoundUnderAWrapper() {
        RuntimeException wrapped = new RuntimeException(new SQLException("denied", "42501", 0));

        assertThat(WriteErrorKind.of(wrapped, DbType.POSTGRESQL)).isEqualTo(WriteErrorKind.PERMISSION_DENIED);
        assertThat(WriteErrorKind.of(new RuntimeException("no SQL error"), DbType.POSTGRESQL))
                .isEqualTo(WriteErrorKind.OTHER);
    }

    // 2026-12-06: a CUBRID account without write grants refused an approved UPDATE, and the kind read "other" (#9409).
    @ParameterizedTest(name = "CUBRID {0} → {2}")
    @CsvSource(delimiter = '|', value = {
            "-494 | Semantic: UPDATE is not authorized on demo.statistic_item. update demo.statistic_item set a=1 | PERMISSION_DENIED",
            "-494 | Semantic: Select is not authorized on demo.assets. select a from demo.assets | PERMISSION_DENIED",
            "-159 | UPDATE authorization failure.                                                  | PERMISSION_DENIED",
            "-160 | INSERT authorization failure.                                                  | PERMISSION_DENIED",
            "-494 | Semantic: before ' set a=1' Unknown class \"demo.nope\". update demo.nope set a=1 | SYNTAX",
            "-493 | Syntax: In line 1, column 8 before ' demo.assets' Syntax error: unexpected 'demo' | SYNTAX",
            "-670 | Operation would have caused one or more unique constraint violations.           | OTHER"})
    void aCubridRefusalIsReadByItsEngineCodeAndWording(int engineCode, String message, WriteErrorKind kind) {
        SQLException refusal = new CUBRIDException(message, engineCode) {};

        assertThat(refusal.getSQLState()).isNull();
        assertThat(WriteErrorKind.of(new RuntimeException(refusal), DbType.CUBRID)).isEqualTo(kind);
    }

    @Test
    void cubridCodesAreNotReadOffAnotherEngine() {
        // SAP IQ -159 is "Invalid column number", not an authorization failure
        assertThat(WriteErrorKind.of(new SQLException("Invalid column number", "07009", -159), DbType.SAP_IQ))
                .isEqualTo(WriteErrorKind.OTHER);
    }
}
