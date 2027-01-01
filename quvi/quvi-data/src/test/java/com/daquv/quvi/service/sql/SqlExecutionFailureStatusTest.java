package com.daquv.quvi.service.sql;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.federation.FederationSliceSink;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident (2026-08-27) — SQL 편집기에서 실패한 조회가 화면에 "요청 처리 중 오류가
 * 발생했습니다." 로만 떴다. quvi-data 는 사유를 알고 있었지만(BigQuery 가 준 "Table ... must be qualified
 * with a dataset") 그것을 5xx 로 올렸고, web_quvi 는 5xx upstream body 를 통째로 버린다.
 *
 * <p>잠그는 주장: <b>DB 가 문장을 거부한 실패는 4xx 로 나가고, DB 가 준 사유를 그대로 싣는다.</b>
 * 5xx 로 되돌리면 사유가 사용자 화면에 닿지 못해 쿼리를 고칠 단서가 없어진다 — 그런데 그 소실은
 * 이 저장소가 아니라 web_quvi 에서 일어나므로 여기서는 아무 증상도 안 보인다.
 *
 * <p>실제 드라이버로 실패시킨다(임베디드라 컨테이너가 필요 없다) — 어느 SQLException 이 어느 status
 * 로 번역되는지가 요점이라 예외를 흉내내면 잠글 것이 안 남는다.
 */
class SqlExecutionFailureStatusTest {

    private static Path dbFile;

    @BeforeAll
    static void createDatabase(@TempDir Path tmp) throws Exception {
        dbFile = tmp.resolve("failure.duckdb");
        try (Connection c = DriverManager.getConnection("jdbc:duckdb:" + dbFile);
             Statement s = c.createStatement()) {
            s.execute("CREATE TABLE orders(id INTEGER)");
            s.execute("INSERT INTO orders VALUES (1)");
        }
    }

    private static final DbSource CONNECTION = DbSource.builder()
            .id(1L)
            .dbType(DbType.DUCKDB)
            .databaseName("failure.duckdb")
            .build();

    /** 운영 경로와 같은 조립 — resolver 만 이 파일 DB 를 가리키게 바꾼다. */
    private static SqlExecutor executor() throws Exception {
        JdbcTemplate jdbcTemplate = new JdbcTemplate(new SimpleDriverDataSource(
                DriverManager.getDriver("jdbc:duckdb:" + dbFile), "jdbc:duckdb:" + dbFile));
        JdbcTemplateResolver resolver = mock(JdbcTemplateResolver.class);
        when(resolver.getJdbcTemplateByConnection(any())).thenReturn(jdbcTemplate);
        return new SqlExecutor(resolver, mock(BigQueryService.class), mock(SalesforceService.class), mock(ProxyService.class),
                JdbcSubjectSessions.off(), 0);
    }

    private static void assertCarriesReasonAs4xx(BusinessException e) {
        assertThat(e.getHttpStatus().is4xxClientError())
                .as("5xx 면 web_quvi 가 본문을 버려 사유가 화면에 닿지 않는다: %s", e.getHttpStatus())
                .isTrue();
        // 어느 테이블이 없다는 것인지 — 사용자가 문장을 고치는 데 쓰는 유일한 단서다.
        assertThat(e.getMessage()).contains("no_such_table");
    }

    @Test
    @DisplayName("한 페이지 읽기(SQL 편집기·미리보기 경로)에서 거부된 문장은 사유를 실은 4xx 다")
    void boundedReadRejectionCarriesTheReasonAs4xx() throws Exception {
        SqlExecutor executor = executor();
        SqlExecutor.RowBatchHandler handler = new SqlExecutor.RowBatchHandler() {
            @Override
            public void onHeader(List<ColumnHeader> columns) {
            }

            @Override
            public void onBatch(List<Object[]> batch) {
            }
        };

        assertThatThrownBy(() -> executor.streamBounded(new ExecutableSql("SELECT * FROM no_such_table"), CONNECTION,
                new SqlExecutor.BoundedRead(10), "wf", "user", handler, Exemption.because("test")))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertCarriesReasonAs4xx((BusinessException) e));
    }

    @Test
    @DisplayName("전량 읽기(에이전트 실행 경로)에서 거부된 문장도 사유를 실은 4xx 다")
    void bufferedReadRejectionCarriesTheReasonAs4xx() throws Exception {
        SqlExecutor executor = executor();

        assertThatThrownBy(() -> executor.execute(new ExecutableSql("SELECT * FROM no_such_table"), CONNECTION,
                "wf", "user", Exemption.because("test")))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertCarriesReasonAs4xx((BusinessException) e));
    }

    @Test
    @DisplayName("federation 추출에서 거부된 문장도 사유를 실은 4xx 다")
    void federationFetchRejectionCarriesTheReasonAs4xx() throws Exception {
        SqlExecutor executor = executor();
        FederationSliceSink sink = new FederationSliceSink() {
            @Override
            public void open(List<ColumnHeader> columns) {
            }

            @Override
            public void accept(List<Object[]> batch) {
            }

            @Override
            public void close() {
            }
        };

        assertThatThrownBy(() -> executor.executeForFederationStreaming(
                new ExecutableSql("SELECT * FROM no_such_table"), CONNECTION, "wf", "user", 1000, sink,
                Exemption.because("test")))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertCarriesReasonAs4xx((BusinessException) e));
    }
}
