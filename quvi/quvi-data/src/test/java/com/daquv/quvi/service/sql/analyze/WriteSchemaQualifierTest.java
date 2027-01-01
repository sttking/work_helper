package com.daquv.quvi.service.sql.analyze;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — on a dialect whose session has no default schema, a write reaches its DB Source's schema the way
 * a session default schema would: every unqualified table name gets that schema, and nothing else in the text changes.
 * A name already qualified, a CTE, an alias, the dialect's pseudo-table, a system catalog every account reads unqualified,
 * a session-local table (a SQL Server temp table or table variable)
 * and a name that is no table (sequence, function, index, user) keep their text, as does a statement that cannot be read.
 *
 * Rule: SX-C6, DB-C7
 */
class WriteSchemaQualifierTest {

    @ParameterizedTest(name = "{0}: {1}")
    @CsvSource(delimiter = '|', textBlock = """
            cubrid | UPDATE statistic_item SET v = 1 WHERE id = 2 | UPDATE sales.statistic_item SET v = 1 WHERE id = 2
            cubrid | UPDATE other.statistic_item SET v = 1 | UPDATE other.statistic_item SET v = 1
            cubrid | INSERT INTO t (a) SELECT a FROM s WHERE NOT EXISTS (SELECT 1 FROM t x WHERE x.a = s.a) | INSERT INTO sales.t (a) SELECT a FROM sales.s WHERE NOT EXISTS (SELECT 1 FROM sales.t x WHERE x.a = s.a)
            cubrid | DELETE FROM a; DELETE FROM b | DELETE FROM sales.a; DELETE FROM sales.b
            cubrid | INSERT INTO t (a) SELECT 1 FROM db_root | INSERT INTO sales.t (a) SELECT 1 FROM db_root
            cubrid | UPDATE `Item` SET v = 1 | UPDATE sales.`Item` SET v = 1
            oracle | INSERT INTO t (id, a) SELECT seq.NEXTVAL, 1 FROM dual | INSERT INTO sales.t (id, a) SELECT seq.NEXTVAL, 1 FROM dual
            oracle | UPDATE t SET a = 1 WHERE id IN (WITH c AS (SELECT id FROM s) SELECT id FROM c) | UPDATE sales.t SET a = 1 WHERE id IN (WITH c AS (SELECT id FROM sales.s) SELECT id FROM c)
            oracle | MERGE INTO t USING s ON (t.id = s.id) WHEN MATCHED THEN UPDATE SET t.a = s.a | MERGE INTO sales.t USING sales.s ON (t.id = s.id) WHEN MATCHED THEN UPDATE SET t.a = s.a
            oracle | CREATE TABLE t (id NUMBER) | CREATE TABLE sales.t (id NUMBER)
            oracle | CREATE INDEX i ON t (a) | CREATE INDEX i ON sales.t (a)
            oracle | DROP SEQUENCE seq | DROP SEQUENCE seq
            oracle | GRANT SELECT ON t TO user1 | GRANT SELECT ON sales.t TO user1
            sybase | UPDATE x SET a = 1 FROM t x WHERE x.id = 2 | UPDATE x SET a = 1 FROM sales.t x WHERE x.id = 2
            sap_iq | INSERT INTO t (a) SELECT 1 FROM dummy | INSERT INTO sales.t (a) SELECT 1 FROM dummy
            oracle | UPDATE t t SET t.a = 1 | UPDATE sales.t t SET t.a = 1
            oracle | INSERT INTO t SELECT owner FROM all_tables | INSERT INTO sales.t SELECT owner FROM all_tables
            oracle | INSERT INTO t SELECT sid FROM v$session | INSERT INTO sales.t SELECT sid FROM v$session
            cubrid | INSERT INTO t SELECT class_name FROM db_class | INSERT INTO sales.t SELECT class_name FROM db_class
            sybase | INSERT INTO t SELECT name FROM sysobjects | INSERT INTO sales.t SELECT name FROM sysobjects
            tsql | UPDATE t SET a = 1 WHERE id = 2 | UPDATE sales.t SET a = 1 WHERE id = 2
            tsql | UPDATE x SET a = 1 FROM t x WHERE x.id = 2 | UPDATE x SET a = 1 FROM sales.t x WHERE x.id = 2
            tsql | UPDATE [Item] SET v = 1 | UPDATE sales.[Item] SET v = 1
            tsql | CREATE TABLE t (id INT) | CREATE TABLE sales.t (id INT)
            tsql | INSERT INTO t SELECT name FROM sysobjects | INSERT INTO sales.t SELECT name FROM sysobjects
            tsql | INSERT INTO t SELECT name FROM sys.objects | INSERT INTO sales.t SELECT name FROM sys.objects
            tsql | INSERT INTO ##shared SELECT a FROM s | INSERT INTO ##shared SELECT a FROM sales.s
            tsql | INSERT INTO #tmp SELECT a FROM s | INSERT INTO #tmp SELECT a FROM sales.s
            tsql | INSERT INTO @t SELECT a FROM s | INSERT INTO @t SELECT a FROM sales.s
            """)
    void anUnqualifiedTableNameGetsTheSchema(String dialect, String sql, String qualified) {
        assertThat(WriteSchemaQualifier.qualify(sql, dialect, "sales")).isEqualTo(qualified);
    }

    @ParameterizedTest(name = "{0}: {1}")
    @CsvSource(delimiter = '|', textBlock = """
            oracle | demo   | DELETE FROM t | DELETE FROM demo.t
            oracle | my-app | DELETE FROM t | DELETE FROM "my-app".t
            oracle |        | DELETE FROM t | DELETE FROM t
            oracle | demo   | DELETE FROM | DELETE FROM
            """)
    void theSchemaIsWrittenAsTheDialectReadsIt(String dialect, String schema, String sql, String qualified) {
        assertThat(WriteSchemaQualifier.qualify(sql, dialect, schema)).isEqualTo(qualified);
    }
}
