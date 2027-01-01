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
import com.daquv.quvi.service.sql.BigQueryService;
import com.daquv.quvi.service.sql.SalesforceService;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.JdbcSubjectSessions;
import com.daquv.quvi.service.sql.JdbcTemplateResolver;
import com.daquv.quvi.service.sql.JdbcTemplateResolvers;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.ProxyService;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import org.h2.Driver;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: refactor-safety — 저장 문장을 {@code offset} 자리부터 다시 읽은 page 는, 문장을 처음부터 끝까지 읽어
 * {@code offset} 행을 건너뛴 것과 같은 행·같은 순서이고 "더 있음" 판정도 같다. 건너뛰기를 SQL 로 내린 방언 형태
 * (LIMIT…OFFSET · OFFSET…FETCH)와 드라이버에서 건너뛰는 형태가 실제 DB(H2) 위에서 같은 결과를 낸다.
 */
class DbBrowseStoredRowWindowH2Test {

    private static final String URL = "jdbc:h2:mem:dbbrowse_row_window;DB_CLOSE_DELAY=-1";
    private static final int ROWS = 25;
    private static Connection keepAlive;

    @BeforeAll
    static void createTable() throws Exception {
        keepAlive = DriverManager.getConnection(URL);
        try (Statement s = keepAlive.createStatement()) {
            s.execute("CREATE TABLE t (n INTEGER, grp VARCHAR(10), label VARCHAR(20))");
            // 넣는 순서와 정렬 순서를 다르게 — 정렬을 잃으면 page 가 달라진다.
            for (int i = 0; i < ROWS; i++) {
                int n = (i * 7) % ROWS;
                s.execute("INSERT INTO t VALUES (" + n + ", 'g" + (n % 3) + "', 'row-" + n + "')");
            }
        }
    }

    @AfterAll
    static void dropTable() throws Exception {
        try (Statement s = keepAlive.createStatement()) {
            s.execute("DROP TABLE t");
        }
        keepAlive.close();
    }

    static Stream<Arguments> statements() {
        String ordered = "SELECT n, label FROM t ORDER BY n DESC";
        String commented = "SELECT n, label FROM t ORDER BY n -- 정렬";
        String cte = "WITH x AS (SELECT n, grp FROM t WHERE n > 2) SELECT x.grp, COUNT(*) AS c, MAX(x.n) AS top_n"
                + " FROM x JOIN t ON t.n = x.n GROUP BY x.grp ORDER BY c DESC, x.grp";
        String union = "SELECT n FROM t WHERE n < 10 UNION ALL SELECT n FROM t WHERE n >= 10 ORDER BY n";
        String limited = "SELECT n FROM t ORDER BY n LIMIT 20";
        return Stream.of(DbType.POSTGRESQL, DbType.ORACLE, DbType.MSSQL)
                .flatMap(dbType -> Stream.of(ordered, commented, cte, union, limited)
                        .map(sql -> Arguments.of(dbType, sql)));
    }

    @ParameterizedTest
    @MethodSource("statements")
    void aPageFromTheOffsetMatchesSkippingTheFullResult(DbType dbType, String sql) throws Exception {
        List<List<Object>> all = readAllDirectly(sql);

        for (int offset : new int[] {0, 3, 7, 14, 21, 24, 25, 40}) {
            List<List<Object>> page = new ArrayList<>();
            boolean truncated = reread(dbType, sql, offset, 7, page);

            List<List<Object>> expected = all.subList(Math.min(offset, all.size()),
                    Math.min(offset + 7, all.size()));
            assertThat(page).as("%s offset %d", dbType, offset).isEqualTo(expected);
            assertThat(truncated).as("%s offset %d 더 있음", dbType, offset).isEqualTo(offset + 7 < all.size());
        }
    }

    private static boolean reread(DbType dbType, String sql, int offset, int maxRows, List<List<Object>> into) {
        SemanticSqlGateway semantic = mock(SemanticSqlGateway.class);
        when(semantic.rewrite(any())).thenReturn(ExecutableSqlFixtures.rewritten(sql));
        when(semantic.toExecutable(any(), any())).thenReturn(ExecutableSqlFixtures.executable(sql));
        AccessShapingService shaping = mock(AccessShapingService.class);
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.empty());

        JdbcTemplateResolver resolver =
                JdbcTemplateResolvers.over(new JdbcTemplate(new SimpleDriverDataSource(new Driver(), URL)));
        SqlExecutor executor = new SqlExecutor(resolver, mock(BigQueryService.class), mock(SalesforceService.class), mock(ProxyService.class),
                JdbcSubjectSessions.off(), 0);

        DbSource conn = DbSource.builder().id(9L).connectionType(ConnectionType.JDBC).dbType(dbType)
                .databaseName("db").build();
        return new DbBrowseService(mock(DbSourceService.class), mock(UniverseSourceViewService.class),
                mock(SettingService.class), mock(InformationSchemaService.class), executor,
                semantic, mock(PhysicalSqlGateway.class), mock(TableRemarkService.class), shaping,
                mock(ReverseCodeMappingApplier.class))
                .readStoredStatement(conn, "u-reader", sql, null, offset, maxRows, false,
                        new SqlExecutor.RowBatchHandler() {
                            @Override
                            public void onHeader(List<ColumnHeader> columns) {
                            }

                            @Override
                            public void onBatch(List<Object[]> batch) {
                                batch.forEach(row -> into.add(Arrays.asList(row)));
                            }
                        });
    }

    private static List<List<Object>> readAllDirectly(String sql) throws Exception {
        List<List<Object>> rows = new ArrayList<>();
        try (Statement s = keepAlive.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            int columns = rs.getMetaData().getColumnCount();
            while (rs.next()) {
                List<Object> row = new ArrayList<>();
                for (int i = 1; i <= columns; i++) {
                    row.add(rs.getObject(i));
                }
                rows.add(row);
            }
        }
        return rows;
    }
}
