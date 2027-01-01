package com.daquv.quvi.service.dbbrowse;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.ResultRowCapExceededException;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sql.BigQueryService;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.sql.JdbcSubjectSessions;
import com.daquv.quvi.service.sql.JdbcTemplateResolver;
import com.daquv.quvi.service.sql.JdbcTemplateResolvers;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.ProxyService;
import com.daquv.quvi.service.sql.SalesforceService;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import org.h2.Driver;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — a reread page of a result over the DB Source's result row cap is refused whatever its offset
 * (the window is not pushed into the SQL, where the rows before it would go uncounted), and a download of such a
 * result hands no row to its sink — its count can run on its own, before the download response opens.
 *
 * Rule: SX-C8
 */
class DbBrowseResultRowCapH2Test {

    private static final String URL = "jdbc:h2:mem:dbbrowse_result_row_cap;DB_CLOSE_DELAY=-1";
    private static final int ROWS = 25;
    private static final String SQL = "SELECT n FROM t ORDER BY n";
    private static Connection keepAlive;

    @BeforeAll
    static void createTable() throws Exception {
        keepAlive = DriverManager.getConnection(URL);
        try (Statement s = keepAlive.createStatement()) {
            s.execute("CREATE TABLE t (n INTEGER)");
            for (int i = 0; i < ROWS; i++) {
                s.execute("INSERT INTO t VALUES (" + i + ")");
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

    @ParameterizedTest
    @EnumSource(value = DbType.class, names = {"POSTGRESQL", "ORACLE", "MSSQL"})
    @DisplayName("다시 읽은 page 는 offset 이 어디든 결과 전체로 판정한다")
    void rereadPageIsJudgedOnTheWholeResult(DbType dbType) {
        DbBrowseService service = service();

        for (int offset : new int[] {0, 14, 21}) {
            assertThatThrownBy(() -> service.readStoredStatement(conn(dbType, 20L), "u", SQL, null, offset, 3, false,
                    new Collecting()))
                    .as("%s offset %d", dbType, offset).isInstanceOf(ResultRowCapExceededException.class);
        }

        Collecting page = new Collecting();
        boolean more = service.readStoredStatement(conn(dbType, 25L), "u", SQL, null, 14, 3, false, page);
        assertThat(page.rows).extracting(r -> ((Number) r[0]).intValue()).containsExactly(14, 15, 16);
        assertThat(more).isTrue();
    }

    @ParameterizedTest
    @EnumSource(value = DbType.class, names = {"POSTGRESQL", "MSSQL"})
    @DisplayName("내려받기는 상한을 넘는 결과의 행을 한 행도 흘리지 않는다")
    void downloadOverTheCapSendsNoRow(DbType dbType) {
        Collecting sink = new Collecting();

        assertThatThrownBy(() -> service().prepareStoredStatement(conn(dbType, 24L), "u", SQL, null, false)
                .stream(sink)).isInstanceOf(ResultRowCapExceededException.class);
        assertThat(sink.headers).isZero();
        assertThat(sink.rows).isEmpty();

        Collecting whole = new Collecting();
        service().prepareStoredStatement(conn(dbType, 25L), "u", SQL, null, false).stream(whole);
        assertThat(whole.rows).hasSize(ROWS);
    }

    @ParameterizedTest
    @EnumSource(value = DbType.class, names = {"POSTGRESQL", "MSSQL"})
    @DisplayName("내려받기의 셈은 흘리기 전에 따로 할 수 있고, 센 뒤의 흘림은 행 전부를 준다")
    void downloadCanBeCountedBeforeItStreams(DbType dbType) {
        assertThatThrownBy(() -> service().prepareStoredStatement(conn(dbType, 24L), "u", SQL, null, false)
                .requireUnderRowCap()).isInstanceOf(ResultRowCapExceededException.class);

        DbBrowseService.StoredStatement counted = service().prepareStoredStatement(conn(dbType, 25L), "u", SQL, null,
                false);
        counted.requireUnderRowCap();
        Collecting whole = new Collecting();
        counted.stream(whole);
        assertThat(whole.rows).hasSize(ROWS);
    }

    private static DbSource conn(DbType dbType, Long cap) {
        DbSource conn = DbSource.builder().id(9L).connectionType(ConnectionType.JDBC).dbType(dbType)
                .databaseName("db").build();
        conn.applyResultRowCap(cap);
        return conn;
    }

    private static DbBrowseService service() {
        SemanticSqlGateway semantic = mock(SemanticSqlGateway.class);
        when(semantic.rewrite(any())).thenReturn(ExecutableSqlFixtures.rewritten(SQL));
        when(semantic.toExecutable(any(), any())).thenReturn(ExecutableSqlFixtures.authoredExecutable(SQL));
        AccessShapingService shaping = mock(AccessShapingService.class);
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.empty());

        JdbcTemplateResolver resolver =
                JdbcTemplateResolvers.over(new JdbcTemplate(new SimpleDriverDataSource(new Driver(), URL)));
        SqlExecutor executor = new SqlExecutor(resolver, mock(BigQueryService.class), mock(SalesforceService.class),
                mock(ProxyService.class), JdbcSubjectSessions.off(), 0);
        return new DbBrowseService(mock(DbSourceService.class), mock(UniverseSourceViewService.class),
                mock(SettingService.class), mock(InformationSchemaService.class), executor,
                semantic, mock(PhysicalSqlGateway.class), mock(TableRemarkService.class), shaping,
                mock(ReverseCodeMappingApplier.class));
    }

    private static final class Collecting implements SqlExecutor.RowBatchHandler {
        private int headers;
        private final List<Object[]> rows = new ArrayList<>();

        @Override
        public void onHeader(List<ColumnHeader> columns) {
            headers++;
        }

        @Override
        public void onBatch(List<Object[]> batch) {
            rows.addAll(batch);
        }
    }
}
