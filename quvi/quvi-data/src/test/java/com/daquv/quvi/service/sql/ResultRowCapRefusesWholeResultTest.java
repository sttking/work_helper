package com.daquv.quvi.service.sql;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.ResultRowCapExceededException;
import com.daquv.quvi.fixture.ConnectionFixtures;
import org.h2.Driver;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — a result over the DB Source's result row cap is refused whole: the count is the whole result
 * (offset rows and rows past a page included), never more rows than the cap are handed on, and a statement the
 * product wrote itself is not judged.
 *
 * Rule: SX-C8
 */
class ResultRowCapRefusesWholeResultTest {

    private static final String URL = "jdbc:h2:mem:result_row_cap;DB_CLOSE_DELAY=-1";
    private static final int ROWS = 5;
    private static final String SQL = "SELECT n FROM t ORDER BY n";
    private static Connection keepAlive;

    @BeforeAll
    static void createTable() throws Exception {
        keepAlive = DriverManager.getConnection(URL);
        try (Statement s = keepAlive.createStatement()) {
            s.execute("CREATE TABLE t (n INTEGER)");
            for (int i = 1; i <= ROWS; i++) {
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

    private static SqlExecutor executor(ProxyService proxy) {
        JdbcTemplateResolver resolver =
                JdbcTemplateResolvers.over(new JdbcTemplate(new SimpleDriverDataSource(new Driver(), URL)));
        return new SqlExecutor(resolver, mock(BigQueryService.class), mock(SalesforceService.class), proxy,
                JdbcSubjectSessions.off(), 0);
    }

    private static DbSource capped(Long cap) {
        DbSource source = DbSource.builder().id(7L).connectionType(ConnectionType.JDBC).dbType(DbType.POSTGRESQL)
                .databaseName("db").build();
        source.applyResultRowCap(cap);
        return source;
    }

    private static final class Collecting implements SqlExecutor.RowBatchHandler {
        private final List<Object[]> rows = new ArrayList<>();

        @Override
        public void onHeader(List<ColumnHeader> columns) {
        }

        @Override
        public void onBatch(List<Object[]> batch) {
            rows.addAll(batch);
        }
    }

    @Test
    @DisplayName("결과 전체를 모으는 실행 — 상한을 넘으면 거절하고, 상한과 같으면 전부 준다")
    void wholeResult() {
        SqlExecutor executor = executor(mock(ProxyService.class));

        assertThatThrownBy(() -> executor.execute(ExecutableSqlFixtures.authored(SQL), capped(4L), "wf", "u",
                Exemption.because("test"))).isInstanceOf(ResultRowCapExceededException.class);

        SqlResult atCap = executor.execute(ExecutableSqlFixtures.authored(SQL), capped(5L), "wf", "u",
                Exemption.because("test"));
        assertThat(atCap.rowCount()).isEqualTo(ROWS);
    }

    @Test
    @DisplayName("제품이 쓴 문장은 판정하지 않는다 — 미리보기가 테이블 크기 때문에 거절되지 않는다")
    void productStatementIsNotJudged() {
        SqlResult result = executor(mock(ProxyService.class)).execute(ExecutableSqlFixtures.of(SQL), capped(1L),
                "wf", "u", Exemption.because("test"));

        assertThat(result.rowCount()).isEqualTo(ROWS);
    }

    @Test
    @DisplayName("한 page 만 읽어도 결과 전체를 센다 — page 뒤의 행과 건너뛴 앞 행까지")
    void onePageCountsTheWholeResult() {
        SqlExecutor executor = executor(mock(ProxyService.class));
        Collecting page = new Collecting();

        assertThatThrownBy(() -> executor.streamBounded(ExecutableSqlFixtures.authored(SQL), capped(4L),
                new SqlExecutor.BoundedRead(2), "wf", "u", page, Exemption.because("test")))
                .isInstanceOf(ResultRowCapExceededException.class);
        assertThatThrownBy(() -> executor.streamBounded(ExecutableSqlFixtures.authored(SQL), capped(4L),
                new SqlExecutor.BoundedRead(List.of(), 1, 3, 0), "wf", "u", new Collecting(),
                Exemption.because("test"))).isInstanceOf(ResultRowCapExceededException.class);

        Collecting under = new Collecting();
        boolean more = executor.streamBounded(ExecutableSqlFixtures.authored(SQL), capped(5L),
                new SqlExecutor.BoundedRead(2), "wf", "u", under, Exemption.because("test"));
        assertThat(under.rows).hasSize(2);
        assertThat(more).isTrue();
    }

    @Test
    @DisplayName("흘려 받는 실행 — 거절되고, 상한보다 많은 행은 넘어가지 않는다")
    void streamingNeverHandsOnMoreThanTheCap() {
        Collecting sink = new Collecting();

        assertThatThrownBy(() -> executor(mock(ProxyService.class)).executeStreaming(
                ExecutableSqlFixtures.authored(SQL), capped(3L), "wf", "u", 2, sink, Exemption.because("test")))
                .isInstanceOf(ResultRowCapExceededException.class);
        assertThat(sink.rows.size()).isLessThanOrEqualTo(3);
    }

    @Test
    @DisplayName("전체 행 수를 먼저 아는 source 는 첫 행 전에 거절한다")
    void knownTotalIsRefusedBeforeAnyRow() {
        Collecting sink = new Collecting();
        SqlExecutor.RowBatchHandler counting = ResultRowCap.counting(3L, sink);

        assertThatThrownBy(() -> counting.onTotalRows(4)).isInstanceOf(ResultRowCapExceededException.class);
        assertThat(sink.rows).isEmpty();
    }

    @Test
    @DisplayName("위임 연결 — 받은 행이 상한을 넘거나, 잘렸다고 밝힌 결과가 상한에 닿으면 거절한다")
    void delegatedTransportJudgesTheRowsReceived() {
        DbSource proxied = ConnectionFixtures.createProxyConnection();
        proxied.applyResultRowCap(2L);

        assertThatThrownBy(() -> executor(proxyReturning(3, false)).execute(ExecutableSqlFixtures.authored("SELECT n FROM t"),
                proxied, "wf", "u", Exemption.because("test"))).isInstanceOf(ResultRowCapExceededException.class);
        assertThatThrownBy(() -> executor(proxyReturning(2, true)).execute(ExecutableSqlFixtures.authored("SELECT n FROM t"),
                proxied, "wf", "u", Exemption.because("test"))).isInstanceOf(ResultRowCapExceededException.class);

        SqlResult below = executor(proxyReturning(1, true)).execute(ExecutableSqlFixtures.authored("SELECT n FROM t"),
                proxied, "wf", "u", Exemption.because("test"));
        assertThat(below.rowCount()).isEqualTo(1);
    }

    private static ProxyService proxyReturning(int rows, boolean truncated) {
        List<Object[]> body = new ArrayList<>();
        for (int i = 0; i < rows; i++) {
            body.add(new Object[] {i});
        }
        ProxyService proxy = mock(ProxyService.class);
        when(proxy.executeQuery(any(), anyString(), any(), any(), any()))
                .thenReturn(new SqlResult(List.of(new ColumnHeader("n", ColumnType.INTEGER)), body, truncated));
        return proxy;
    }
}
