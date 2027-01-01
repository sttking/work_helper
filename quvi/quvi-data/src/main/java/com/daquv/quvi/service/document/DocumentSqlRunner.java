package com.daquv.quvi.service.document;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.duckdb.DuckDBDriver;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.DuckDbHeaders;
import com.daquv.quvi.dto.query.SqlResult;

/**
 * 문서 함수를 풀어 낸 문장({@link DocumentFunctions#expand})을 상태 없는 in-memory DuckDB 에서 실행한다.
 *
 * <p>문장마다 연결을 새로 열고 닫는다 — 이 연결에는 표가 없고 문장이 품은 literal 만 있다. 문장의 저자가 agent 이므로
 * 로컬 파일시스템과 external access 를 닫아 파일시스템 탈출을 막는다(닫는 것은 되돌릴 수 없어 {@code SET} 은 모두 그 앞에 두고 마지막에 설정을 잠근다).
 */
@Component
public class DocumentSqlRunner {

    private static final Pattern MEMORY_LIMIT = Pattern.compile("\\d+(\\.\\d+)?\\s*[KMGT]i?B", Pattern.CASE_INSENSITIVE);

    // 이 연결에는 표가 하나도 없다 — 표 자리의 이름을 못 찾았다면 고객 DB 의 table 이나 semantic table 을 읽으려 한 것이다.
    // 엔진 메시지("Did you mean information_schema...")를 그대로 돌려주면 agent 는 이름을 바꿔 같은 문장을 되풀이한다.
    private static final Pattern MISSING_TABLE =
            Pattern.compile("Table with name (.+?) does not exist!|Catalog \"(.+?)\" does not exist!");

    // 드라이버를 직접 부른다 — DriverManager 는 사용자 DB 전용 통로이고 이건 임베디드 엔진이다(FederationSubstrate 와 같다).
    private final DuckDBDriver driver = new DuckDBDriver();

    // DuckDB JDBC 1.0.0 은 setMaxRows·setQueryTimeout 을 무시한다 — 행 수는 읽으면서 끊고, 시간은 감시 스레드가 cancel 로 끊는다.
    private static final ScheduledExecutorService WATCHDOG = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "document-sql-watchdog");
        t.setDaemon(true);
        return t;
    });

    private final String memoryLimit;
    private final int maxRows;
    private final long timeoutMillis;

    public DocumentSqlRunner(@Value("${quvi.document.sql.memory-limit:256MB}") String memoryLimit,
                             @Value("${quvi.document.sql.max-rows:10000}") int maxRows,
                             @Value("${quvi.document.sql.timeout-millis:10000}") long timeoutMillis) {
        if (!MEMORY_LIMIT.matcher(memoryLimit.trim()).matches()) {
            throw new IllegalArgumentException("quvi.document.sql.memory-limit 은 '256MB' 같은 절대값이어야 합니다: " + memoryLimit);
        }
        if (maxRows < 1 || timeoutMillis < 1) {
            throw new IllegalArgumentException("quvi.document.sql.max-rows·timeout-millis 는 1 이상이어야 합니다");
        }
        this.memoryLimit = memoryLimit.trim();
        this.maxRows = maxRows;
        this.timeoutMillis = timeoutMillis;
    }

    public SqlResult run(String sql) {
        Properties props = new Properties();
        // air-gap — 확장 자동 설치·적재는 네트워크를 부른다.
        props.setProperty("autoinstall_known_extensions", "false");
        props.setProperty("autoload_known_extensions", "false");
        try (Connection con = driver.connect("jdbc:duckdb:", props)) {
            exec(con, "SET memory_limit = '" + memoryLimit + "'");
            exec(con, "SET threads = 1");
            // spill 을 끈다 — 기본은 작업 디렉토리 .tmp 에 디스크가 허락하는 만큼 쓴다. 이 연결의 입력은 문장이 품은 literal 뿐이라
            // 상한을 넘는 문장은 디스크로 내리지 않고 메모리 부족으로 끝나는 쪽이 맞다.
            exec(con, "SET temp_directory = ''");
            // external access 차단은 sniff_csv 를 막지 않는다(DuckDB 1.0.0) — 로컬 파일 존재와 열 이름이 결과로 나간다(#8889).
            // 파일시스템 자체를 끈다: spill 을 껐고 입력은 literal 뿐이라 이 연결은 디스크를 쓰지 않는다. substrate 는 spill 하므로 못 끈다.
            exec(con, "SET disabled_filesystems = 'LocalFileSystem'");
            exec(con, "SET enable_external_access = false");
            // 문장이 SET 을 앞세워 상한을 올릴 수 있다 — 설정을 잠가 agent 문장이 엔진 설정을 못 바꾸게 한다.
            exec(con, "SET lock_configuration = true");
            AtomicBoolean timedOut = new AtomicBoolean();
            try (Statement st = con.createStatement()) {
                ScheduledFuture<?> cut = WATCHDOG.schedule(() -> {
                    timedOut.set(true);
                    try {
                        st.cancel();
                    } catch (SQLException ignore) {
                        // 이미 끝났거나 닫혔다 — 끊을 것이 없다.
                    }
                }, timeoutMillis, TimeUnit.MILLISECONDS);
                try (ResultSet rs = st.executeQuery(sql)) {
                    return readCapped(rs);
                } catch (SQLException e) {
                    if (timedOut.get()) {
                        throw new DocumentSqlException(timeoutMillis + "ms 안에 끝나지 않아 중단했습니다 — 조건을 좁히세요", e);
                    }
                    throw e;
                } finally {
                    cut.cancel(false);
                }
            }
        } catch (SQLException e) {
            String table = missingTable(e.getMessage());
            if (table != null) {
                throw new TableReference(table, e);
            }
            throw new DocumentSqlException(e.getMessage(), e);
        }
    }

    /** 문서 함수 문장이 table 을 함께 읽으려 했다 — 메시지가 문장을 나누라고 말한다. */
    public static final class TableReference extends DocumentSqlException {

        TableReference(String table, Throwable cause) {
            super("DOCUMENT_SEARCH·DOCUMENT_READ 를 부르는 문장은 table 을 함께 읽을 수 없습니다 (읽으려 한 table: " + table
                    + "). Document 함수만 부르는 문장과 table 을 읽는 문장을 따로 실행하고, 두 결과를 직접 합치세요.", cause);
        }
    }

    private static String missingTable(String message) {
        if (message == null) {
            return null;
        }
        Matcher m = MISSING_TABLE.matcher(message);
        if (!m.find()) {
            return null;
        }
        return m.group(1) != null ? m.group(1) : m.group(2);
    }

    private SqlResult readCapped(ResultSet rs) throws SQLException {
        List<ColumnHeader> columns = DuckDbHeaders.of(rs.getMetaData());
        List<Object[]> rows = new ArrayList<>();
        while (rs.next()) {
            if (rows.size() >= maxRows) {
                throw new DocumentSqlException("결과가 " + maxRows + "행을 넘어 중단했습니다 — LIMIT 이나 조건으로 좁히세요", null);
            }
            Object[] row = new Object[columns.size()];
            for (int i = 0; i < columns.size(); i++) {
                row[i] = rs.getObject(i + 1);
            }
            rows.add(row);
        }
        return new SqlResult(columns, rows);
    }

    private static void exec(Connection con, String sql) throws SQLException {
        try (Statement st = con.createStatement()) {
            st.execute(sql);
        }
    }
}
