package com.daquv.quvi.service.sql;

import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService.CompileSqlResult;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — what the read-only check cannot pass is a write only when the check read it: text it cannot read,
 * several statements, a write, definition, permission or transaction verb, a locking SELECT, a MySQL executable comment
 * and a SELECT calling a function with a side effect are writes a person may be asked about. A check that could not run
 * — no analyzer, or the analyzer failed — is no write and is never asked; empty text is no write either.
 *
 * Rule: SX-C3
 */
class ReadOnlyVerdictTellsAWriteFromUnjudgedTest {

    private static final SqlAnalysisService POSTGRES = new SqlAnalysisService(null, "postgres");
    private static final SqlAnalysisService MYSQL = new SqlAnalysisService(null, "mysql");

    @ParameterizedTest
    @ValueSource(strings = {
            "DELETE FROM orders WHERE id = 1",
            "CREATE TABLE t (id INT)",
            "GRANT SELECT ON orders TO user1",
            "COMMIT",
            "SELECT 1; SELECT 2",
            "SELECT * FROM orders FOR UPDATE",
            "SELECT nextval('s')",
            "SELEC * FRM orders WHERE"})
    void whatTheCheckReadAndRefusedIsAWrite(String sql) {
        SqlReadOnlyGuard.Verdict verdict = SqlReadOnlyGuard.check(POSTGRES, sql);

        assertThat(verdict.passed()).isFalse();
        assertThat(verdict.write()).as(sql).isTrue();
        assertThat(verdict.analyzable()).isTrue();
    }

    @Test
    void aMySqlExecutableCommentIsAWrite() {
        assertThat(SqlReadOnlyGuard.check(MYSQL, "SELECT 1 /*! , SLEEP(1) */").write()).isTrue();
    }

    @Test
    void aReadOnlySelectPassesAndIsNoWrite() {
        SqlReadOnlyGuard.Verdict verdict = SqlReadOnlyGuard.check(POSTGRES, "SELECT id FROM orders");

        assertThat(verdict.passed()).isTrue();
        assertThat(verdict.write()).isFalse();
    }

    @Test
    void aCheckThatCouldNotRunIsNoWrite() {
        SqlAnalysisService crashing = new SqlAnalysisService(null, "postgres") {
            @Override
            public CompileSqlResult compile(String sql) {
                throw new IllegalStateException("analyzer down");
            }
        };

        assertThat(SqlReadOnlyGuard.check(null, "DELETE FROM orders").write()).isFalse();
        assertThat(SqlReadOnlyGuard.check(crashing, "DELETE FROM orders").write()).isFalse();
    }

    @Test
    void textWithNoStatementIsNoWrite() {
        SqlReadOnlyGuard.Verdict verdict = SqlReadOnlyGuard.check(POSTGRES, "-- nothing here");

        assertThat(verdict.passed()).isFalse();
        assertThat(verdict.write()).isFalse();
    }
}
