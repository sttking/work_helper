package com.daquv.quvi.service.dbbrowse;

import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.universe.UniverseSourceViewService;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.ExecutableSql;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: property — 저장 문장을 {@code offset} 자리부터 다시 읽을 때, 문장 안에서 행을 건너뛸 수 있는 방언이면
 * 그 건너뛰기가 SQL 에 실려 DB 가 앞 행을 만들지도 보내지도 않는다. 드라이버가 앞 행을 읽고 버리는 길은 SQL 로
 * 건너뛸 수 없는 방언·문장에만 남는다. offset 에는 상한이 없으므로 int 끝 값에서도 수가 넘치지 않는다.
 *
 * <p>방언 하나가 빠지면 그 고객사에서만 큰 offset 한 번이 원격 DB 의 행 수백만 개를 네트워크로 끌어오므로 열거로 잠근다.
 *
 * <p>재현(2026-10-14): 이어 읽기 offset 이 SQL 에 없고 드라이버가 앞 offset 행을 모두 읽고 버렸다.
 */
class DbBrowseStoredRowWindowTest {

    private static final String USER = "u-reader";
    private static final String ORDERED = "SELECT n FROM t ORDER BY n";

    /** 문장 안에서 건너뛸 수 없는 방언 — ASE 는 TOP 뿐이고, IQ 의 START AT 은 SELECT 목록 자리라 덧붙일 수 없다. */
    private static final Set<DbType> DRIVER_SKIP = Set.of(DbType.SYBASE, DbType.SAP_IQ);

    private final ArgumentCaptor<ExecutableSql> sent = ArgumentCaptor.forClass(ExecutableSql.class);
    private final ArgumentCaptor<SqlExecutor.BoundedRead> read = ArgumentCaptor.forClass(SqlExecutor.BoundedRead.class);

    @ParameterizedTest
    @EnumSource(DbType.class)
    void offsetGoesIntoTheSqlWhereTheDialectCanSkip(DbType dbType) {
        reread(conn(ConnectionType.JDBC, dbType), ORDERED, 1_000_000, 10);

        if (DRIVER_SKIP.contains(dbType)) {
            assertThat(sent.getValue().sql()).isEqualTo(ORDERED);
            assertThat(read.getValue().offset()).isEqualTo(1_000_000);
            return;
        }
        assertThat(sent.getValue().sql())
                .as("%s 이어 읽기 SQL 에 offset 이 없다 — 드라이버가 앞 행을 전부 읽고 버린다", dbType)
                .startsWith(ORDERED)
                .contains("1000000")
                .contains("11");
        assertThat(read.getValue().offset()).isZero();
        assertThat(read.getValue().maxRows()).isEqualTo(10);
    }

    @Test
    void eachDialectFamilyGetsItsOwnSyntaxAfterTheUsersOrderBy() {
        assertThat(windowed(ConnectionType.JDBC, DbType.POSTGRESQL, ORDERED, 40, 10))
                .isEqualTo(ORDERED + "\nLIMIT 11 OFFSET 40");
        assertThat(windowed(ConnectionType.JDBC, DbType.MARIA, ORDERED, 40, 10))
                .isEqualTo(ORDERED + "\nLIMIT 11 OFFSET 40");
        assertThat(windowed(ConnectionType.JDBC, DbType.ORACLE, ORDERED, 40, 10))
                .isEqualTo(ORDERED + "\nOFFSET 40 ROWS FETCH NEXT 11 ROWS ONLY");
        assertThat(windowed(ConnectionType.JDBC, DbType.MSSQL, ORDERED, 40, 10))
                .isEqualTo(ORDERED + "\nOFFSET 40 ROWS FETCH NEXT 11 ROWS ONLY");
    }

    @ParameterizedTest
    @EnumSource(value = DbType.class, names = {"POSTGRESQL", "MYSQL", "ORACLE", "MSSQL", "DB2", "SNOWFLAKE"})
    void statementsShapedLikeConversationSqlTakeTheTail(DbType dbType) {
        for (String sql : List.of(
                "WITH x AS (SELECT a, b FROM s WHERE a > 2) SELECT x.b, COUNT(*) AS c FROM x"
                        + " JOIN u ON u.a = x.a GROUP BY x.b HAVING COUNT(*) > 1 ORDER BY c DESC, x.b",
                "SELECT a FROM s UNION ALL SELECT a FROM u ORDER BY a",
                "SELECT CASE WHEN a > 1 THEN 'y' ELSE 'n' END AS f, SUM(b) AS s FROM s GROUP BY a ORDER BY 2 -- 끝")) {
            assertThat(windowed(ConnectionType.JDBC, dbType, sql, 40, 10))
                    .as("%s: %s", dbType, sql)
                    .startsWith(sql + "\n")
                    .contains("40");
        }
    }

    @Test
    void offsetAtTheIntLimitDoesNotOverflow() {
        assertThat(windowed(ConnectionType.JDBC, DbType.POSTGRESQL, ORDERED, Integer.MAX_VALUE, Integer.MAX_VALUE))
                .isEqualTo(ORDERED + "\nLIMIT 2147483648 OFFSET 2147483647");
        assertThat(windowed(ConnectionType.PROXY, DbType.SAP_IQ, "SELECT n FROM t", Integer.MAX_VALUE, 10))
                .isEqualTo("SELECT TOP 11 START AT 2147483648 * FROM (\nSELECT n FROM t\n) quvi_editor_q");
    }

    @Test
    void theFirstPageIsUnchanged() {
        reread(conn(ConnectionType.JDBC, DbType.POSTGRESQL), ORDERED, 0, 10);

        assertThat(sent.getValue().sql()).isEqualTo(ORDERED);
        assertThat(read.getValue().offset()).isZero();
    }

    @Test
    void aStatementThatCannotTakeATailIsNotWrappedOnJdbc() {
        // 감싸면 사용자 정렬이 서브쿼리로 내려가고(MariaDB 는 버린다) 같은 이름의 컬럼 둘이 거부된다 —
        // JDBC 는 감싸지 않고 드라이버에서 건너뛴다.
        String limited = "SELECT n FROM t ORDER BY n LIMIT 500";
        reread(conn(ConnectionType.JDBC, DbType.POSTGRESQL), limited, 40, 10);
        assertThat(sent.getValue().sql()).isEqualTo(limited);
        assertThat(read.getValue().offset()).isEqualTo(40);

        // MSSQL 의 OFFSET 은 ORDER BY 뒤에만 온다.
        String unordered = "SELECT n FROM t";
        reread(conn(ConnectionType.JDBC, DbType.MSSQL), unordered, 40, 10);
        assertThat(sent.getValue().sql()).isEqualTo(unordered);
        assertThat(read.getValue().offset()).isEqualTo(40);
    }

    @Test
    void proxyWrapsWhatItCannotAppendTo() {
        assertThat(windowed(ConnectionType.PROXY, DbType.POSTGRESQL, "SELECT n FROM t ORDER BY n LIMIT 500", 40, 10))
                .isEqualTo("SELECT * FROM (\nSELECT n FROM t ORDER BY n LIMIT 500\n) quvi_editor_q LIMIT 11 OFFSET 40");
        assertThat(windowed(ConnectionType.PROXY, DbType.MSSQL, "SELECT n FROM t", 40, 10))
                .isEqualTo("SELECT * FROM (\nSELECT n FROM t\n) quvi_editor_q"
                        + " ORDER BY (SELECT NULL) OFFSET 40 ROWS FETCH NEXT 11 ROWS ONLY");
        assertThat(read.getValue().offset()).isZero();
    }

    @Test
    void proxyWithoutAnInStatementSkipKeepsTheOffsetInsideItsCap() {
        reread(conn(ConnectionType.PROXY, DbType.SYBASE), "SELECT n FROM t", 40, 10);

        assertThat(sent.getValue().sql()).isEqualTo("SELECT TOP 51 * FROM (\nSELECT n FROM t\n) quvi_editor_q");
        assertThat(read.getValue().offset()).isEqualTo(40);
    }

    private String windowed(ConnectionType type, DbType dbType, String sql, int offset, int maxRows) {
        reread(conn(type, dbType), sql, offset, maxRows);
        return sent.getValue().sql();
    }

    private void reread(DbSource conn, String sql, int offset, int maxRows) {
        SemanticSqlGateway semantic = mock(SemanticSqlGateway.class);
        when(semantic.rewrite(any())).thenReturn(ExecutableSqlFixtures.rewritten(sql));
        when(semantic.toExecutable(any(), any())).thenReturn(ExecutableSqlFixtures.executable(sql));

        SqlExecutor executor = mock(SqlExecutor.class);
        when(executor.streamBounded(sent.capture(), any(), read.capture(), anyString(), anyString(), any(), any()))
                .thenReturn(false);

        AccessShapingService shaping = mock(AccessShapingService.class);
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.empty());

        new DbBrowseService(mock(DbSourceService.class), mock(UniverseSourceViewService.class),
                mock(SettingService.class), mock(InformationSchemaService.class), executor,
                semantic, mock(PhysicalSqlGateway.class), mock(TableRemarkService.class), shaping,
                mock(ReverseCodeMappingApplier.class))
                .readStoredStatement(conn, USER, sql, null, offset, maxRows, false, sink());
    }

    private static DbSource conn(ConnectionType type, DbType dbType) {
        return DbSource.builder().id(7L).connectionType(type).dbType(dbType).databaseName("db").build();
    }

    private static SqlExecutor.RowBatchHandler sink() {
        return new SqlExecutor.RowBatchHandler() {
            @Override
            public void onHeader(List<ColumnHeader> columns) {
            }

            @Override
            public void onBatch(List<Object[]> batch) {
            }
        };
    }
}
