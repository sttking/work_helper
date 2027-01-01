package com.daquv.quvi.service.sql;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.DbTransport;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.service.federation.FederationSliceSink;
import com.daquv.quvi.util.CancelScope;
import com.daquv.quvi.util.TemporalDisplay;
import com.daquv.quvi.util.ThreadContextSnapshot;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.cloud.bigquery.TableResult;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringWriter;
import java.sql.Array;
import java.sql.Blob;
import java.sql.Clob;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Struct;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.Objects;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * SQL 실행 transport — JDBC / BigQuery / PROXY gateway 를 한 표면 뒤로 감춘다.
 *
 * <p><b>상한은 언제나 "한도+1행"으로 건다</b> — 드라이버 캡이든 적재 중단이든 예외든,
 * {@code maxRows + 1} 행까지만 읽고 그 한 행의 실재로 "더 있음"을 판정한다. 전량을 힙에 올린 뒤
 * 세면 상한을 둔 의미가 사라진다. 아래 경로들은 그 판정을 <b>어떻게 알리는지만</b> 다르다.
 *
 * <p><b>실행 메서드는 {@link ExecutableSql} 만 받는다</b> — 후처리를 마친 문장에만 붙는 타입이라,
 * Agent을 안 탄 문자열은 여기 도달할 방법이 없다. 읽기 전용·단일 문장 판정도 그 관문
 * ({@link SqlReadOnlyGuard})에서 이미 끝나 있다. 여기는 transport 만 담당한다.
 *
 * <p>실행 메서드는 마지막 인자로 {@link ExecutionClearance} 를 받는다 — Query Guard 판정은 부르는 쪽이 하고, 여기는 판정을
 * 받았거나 면제 이유를 밝혔다는 증표만 요구한다. 판정을 여기로 옮기지 않는 것은 판정할 문장·단계·실측 범위·차단 표현이
 * 부르는 자리마다 달라서다.
 */
@Component
@Slf4j
public class SqlExecutor {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final JdbcTemplateResolver jdbcTemplateResolver;
    private final BigQueryService bigQueryService;
    private final SalesforceService salesforceService;
    private final ProxyService proxyService;
    private final JdbcSubjectSession subjectSession;

    /**
     * 한 statement 가 물 수 있는 시간의 상한(초). 0 이하면 상한 없음.
     *
     * <p>이 값 하나가 세 겹(드라이버 캡 · watchdog cancel · socket read)의 <b>공통 기준점</b>이다.
     * 겹마다 따로 설정하면 순서가 뒤집혀(예: socket 이 제일 먼저 끊김) 어느 겹이 실제로 동작하는지
     * 알 수 없게 된다 — 그래서 나머지 둘은 이 값에서 파생시킨다. socket read 겹은
     * {@link JdbcTemplateResolver} 가 같은 키를 읽어 만든다.
     */
    private final int queryTimeoutSeconds;

    /** 드라이버 캡이 스스로 끊을 기회를 준 뒤 watchdog 이 개입하기까지의 유예. */
    static final int WATCHDOG_GRACE_SECONDS = 15;

    private final int watchdogGraceSeconds;

    private final ScheduledThreadPoolExecutor statementWatchdog = newWatchdog();

    @Autowired
    public SqlExecutor(JdbcTemplateResolver jdbcTemplateResolver, BigQueryService bigQueryService,
                       SalesforceService salesforceService, ProxyService proxyService, JdbcSubjectSession subjectSession,
                       @Value("${app.db-pool.query-timeout-seconds:600}") int queryTimeoutSeconds) {
        this(jdbcTemplateResolver, bigQueryService, salesforceService, proxyService, subjectSession,
                queryTimeoutSeconds, WATCHDOG_GRACE_SECONDS);
    }

    SqlExecutor(JdbcTemplateResolver jdbcTemplateResolver, BigQueryService bigQueryService,
                SalesforceService salesforceService, ProxyService proxyService, JdbcSubjectSession subjectSession,
                int queryTimeoutSeconds, int watchdogGraceSeconds) {
        this.jdbcTemplateResolver = jdbcTemplateResolver;
        this.bigQueryService = bigQueryService;
        this.salesforceService = salesforceService;
        this.proxyService = proxyService;
        this.subjectSession = subjectSession;
        this.queryTimeoutSeconds = queryTimeoutSeconds;
        this.watchdogGraceSeconds = watchdogGraceSeconds;
    }

    private static ScheduledThreadPoolExecutor newWatchdog() {
        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1, runnable -> {
            Thread thread = new Thread(runnable, "sql-statement-watchdog");
            thread.setDaemon(true);
            return thread;
        });
        // 취소한 감시 작업을 큐에서 즉시 걷어낸다. 없으면 정상 종료한 statement 의 감시 작업이 제
        // 지연시간(기본 10분)만큼 큐에 남아, 짧은 쿼리가 많을수록 큐가 그 시간창만큼 부푼다.
        executor.setRemoveOnCancelPolicy(true);
        return executor;
    }

    @PreDestroy
    void shutdownWatchdog() {
        statementWatchdog.shutdownNow();
    }

    /**
     * statement 하나에 시간 상한을 건다. <b>세 겹으로 거는 이유</b>가 이 메서드의 전부다.
     *
     * <p>1겹 {@code setQueryTimeout} 은 드라이버가 지킬 때만 유효하다 — {@code setMaxRows} 를 조용히
     * 무시하는 드라이버가 있는 것과 같은 이유로 이것만을 상한의 근거로 삼을 수 없다. 게다가 규격상
     * execute 가 도는 동안만 유효해서, 첫 행을 받은 뒤 서버가 다음 행을 영영 주지 않는 streaming
     * 경로에는 애초에 닿지 않는다.
     *
     * <p>2겹 watchdog 은 유예 뒤 {@code Statement.cancel()} 을 직접 부른다. 취소된 statement 는
     * {@code SQLException} 으로 떨어져 호출부 catch 가 그대로 처리한다. <b>소비 루프 전체를 덮는
     * 유일한 겹</b>이라 arm 은 executeQuery 앞, disarm 은 소비가 끝난 뒤여야 한다.
     *
     * <p>3겹 socket read timeout({@link JdbcTemplateResolver})은 서버가 TCP 블랙홀이 된 경우를 받는다 —
     * 그 상황에서는 {@code cancel()} 도 응답을 못 받아 매달리므로 cancel 은 watchdog 스레드 밖에서 돈다.
     *
     * <p>⚠️ 상한은 <b>대량 streaming export 에도 그대로 걸린다</b>. 수천만 행 적재가 상한에 걸려
     * 죽는다면 그건 설정을 올릴 신호이지 이 겹을 걷어낼 신호가 아니다 — 걷어내면 무한 대기가 돌아온다.
     *
     * @return disarm 핸들(상한이 꺼져 있으면 null). 반드시 {@code finally} 에서 {@link #disarm} 한다 —
     *         안 하면 이미 끝난 statement 의 감시 작업이 남아 close 된 statement 에 cancel 이 날아간다.
     */
    private ScheduledFuture<?> armStatementTimeout(Statement stmt, DbSource dbSource) {
        if (queryTimeoutSeconds <= 0) {
            return null;
        }
        try {
            stmt.setQueryTimeout(queryTimeoutSeconds);
        } catch (SQLException | RuntimeException e) {
            // 미지원 드라이버 — 2·3겹이 남아 있으므로 실패로 취급하지 않는다.
            log.debug("setQueryTimeout 미지원 드라이버: {}", e.toString());
        }
        return scheduleCancel(stmt, dbSource.getId(), (long) queryTimeoutSeconds + watchdogGraceSeconds,
                TimeUnit.SECONDS);
    }

    ScheduledFuture<?> scheduleCancel(Statement stmt, Long dbSourceId, long delay, TimeUnit unit) {
        // cancel 을 도는 스레드에는 요청 문맥이 없다 — arm 한 스레드의 문맥(MDC 의 workflow·request)을 실어 가야
        // 상한 초과 WARN 이 어느 질문의 어느 문장이었는지 이어진다.
        ThreadContextSnapshot armedBy = ThreadContextSnapshot.capture();
        // watchdog 스레드는 JVM 에서 하나라 스케줄만 맡긴다 — cancel() 은 DB 왕복이라 응답 없는 서버에서는 매달리고,
        // 그 스레드에서 돌리면 다른 연결의 상한 감시도 함께 멈춘다.
        return statementWatchdog.schedule(() -> StatementCancelBinding.offload(() -> {
            try (ThreadContextSnapshot.Binding bound = armedBy.bind()) {
                cancelQuietly(stmt, dbSourceId);
            }
        }), delay, unit);
    }

    /** 아직 터지지 않은 감시 작업 수 — disarm 된 작업은 큐에서 즉시 빠지므로 끝난 statement 는 세지 않는다. */
    int pendingStatementWatches() {
        return statementWatchdog.getQueue().size();
    }

    /** {@link #armStatementTimeout} 의 짝. null 허용(상한 꺼짐). */
    private static void disarm(ScheduledFuture<?> watch) {
        if (watch != null) {
            watch.cancel(false);
        }
    }

    private void cancelQuietly(Statement stmt, Long dbSourceId) {
        // SQL 원문은 싣지 않는다 — 문장 속 값이 운영 log 에 남는다. 문장은 실어 온 MDC 의 workflow·request 로 찾아간다.
        log.warn("SQL 실행 시간 상한({}s) 초과 — statement 를 취소합니다 - dbSource={}", queryTimeoutSeconds, dbSourceId);
        try {
            stmt.cancel();
        } catch (SQLException | RuntimeException e) {
            log.warn("statement 취소 실패(이미 종료됐거나 드라이버 미지원): {}", e.toString());
        }
    }

    /**
     * 결과 전체를 힙에 모아 반환한다 — <b>상한 없음</b>(대량은 {@link #executeStreaming}).
     *
     * @param userId 실행 주체. PROXY 는 gateway 가 이 신원으로 권한을 고르고, JDBC 는 연결이 "실행 주체로
     *               실행" 을 켰을 때 session 을 이 신원으로 바꾼다({@link JdbcSubjectSession}). 꺼진 JDBC 연결에서는
     *               쓰이지 않는다. workflowId 는 audit/trace 용이라 권한을 정하지 않는다
     */
    public SqlResult execute(ExecutableSql executable, DbSource dbConnection,
                             String workflowId, String userId, ExecutionClearance clearance) {
        return execute(executable, dbConnection, workflowId, userId, null, clearance);
    }

    /**
     * 증표가 이 문장·이 연결에 낸 것인지 대조한다 — 연결을 잡기 전, transport 거부보다 먼저. 어긋나면 실행하지 않는다:
     * 다른 문장의 판정으로 나가는 문장은 Query Guard 를 지나지 않은 것이다.
     */
    private static void cleared(ExecutionClearance clearance, ExecutableSql executable, DbSource dbConnection) {
        Objects.requireNonNull(clearance, "ExecutionClearance 가 없습니다 — Query Guard 판정이나 면제 이유를 넘겨야 합니다.");
        if (!clearance.covers(executable, dbConnection)) {
            // 문장은 값을 담을 수 있어 글자 대신 hash 를 싣는다.
            throw new IllegalStateException("[SqlExecutor] ExecutionClearance 가 이 문장·DB Source 에 낸 것이 아니다 — "
                    + "실행하지 않는다. connectionId=" + (dbConnection == null ? null : dbConnection.getId())
                    + ", executed=sql#" + Integer.toHexString(executable.sql().hashCode())
                    + ", clearance=" + clearance.grounds());
        }
    }

    /** 지금 도는 문장 하나를 끊는 손잡이 — JDBC 는 {@code Statement.cancel()}, BigQuery 는 job 취소다. */
    @FunctionalInterface
    public interface RunningQuery {
        void cancel() throws Exception;
    }

    /**
     * 도는 문장의 손잡이를 밖에 넘겨 <b>다른 스레드가 취소</b>할 수 있게 하는 훅 — 실행 직전 1회 호출된다.
     *
     * <p>취소를 못 하는 transport({@link DbTransport.Operation#CANCEL} 불가, 지금은 PROXY)에서는 호출되지 않는다.
     * 호출자는 그 사실을 {@code DbSource#supports} 로 미리 알아 화면에 취소 버튼을 열지 말지 정한다.</p>
     */
    @FunctionalInterface
    public interface StatementHook {
        void bound(RunningQuery running);
    }

    /** {@link #execute} + 취소 훅. {@code hook} 은 null 허용. */
    public SqlResult execute(ExecutableSql executable, DbSource dbConnection,
                             String workflowId, String userId, StatementHook hook, ExecutionClearance clearance) {
        cleared(clearance, executable, dbConnection);
        final String sqlQuery = stripTrailingSemicolon(executable.sql());
        final long rowCap = ResultRowCap.of(executable, dbConnection);

        return switch (dbConnection.transport()) {
            // default 를 두지 않는다 — transport 가 늘면 여기서 컴파일이 멈춘다(조용히 JDBC 로 떨어지지 않게).
            case PROXY -> {
                SqlResult result = proxyService.executeQuery(dbConnection, sqlQuery, workflowId, userId,
                        executable.proxyParams());
                ResultRowCap.checkCut(rowCap, result.rowCount(), result.sourceTruncated());
                yield result;
            }
            case BIGQUERY -> {
                subjectSession.refuseIfEnabled(dbConnection);
                TableResult tableResult = bigQueryService.executeQuery(dbConnection, sqlQuery, List.of(), hook);
                ResultRowCap.check(rowCap, tableResult.getTotalRows());
                yield BigQueryService.toSqlResult(tableResult);
            }
            case SALESFORCE -> {
                subjectSession.refuseIfEnabled(dbConnection);
                yield salesforceService.execute(dbConnection, sqlQuery, rowCap);
            }
            case JDBC -> {
                JdbcTemplate jdbcTemplate = jdbcTemplateResolver.getJdbcTemplateByConnection(dbConnection);
                yield jdbcTemplate.execute((ConnectionCallback<SqlResult>) connection ->
                        asSubject(connection, dbConnection, userId, () -> {
                            try (PreparedStatement stmt = connection.prepareStatement(
                                    sqlQuery,
                                    ResultSet.TYPE_FORWARD_ONLY,
                                    ResultSet.CONCUR_READ_ONLY)) {
                                // executeQuery 전에 넘긴다 — 실행이 시작된 뒤에 넘기면 그 사이에 누른 취소를 놓친다.
                                if (hook != null) {
                                    hook.bound(stmt::cancel);
                                }
                                ScheduledFuture<?> watch = armStatementTimeout(stmt, dbConnection);
                                try (CancelScope.Registration onCancel = StatementCancelBinding.register(stmt::cancel);
                                     ResultSet rs = stmt.executeQuery()) {
                                    SqlResult data = toSqlResult(rs, rowCap);
                                    log.info("SQL Execution Result - {} rows", data.rowCount());
                                    if (data.isEmpty()) {
                                        log.debug("Query Result is empty");
                                    }
                                    return data;
                                } finally {
                                    disarm(watch);
                                }
                            } catch (SQLException e) {
                                throw new StatementRefusedException("Query Execution Failed: " + e.getMessage(), e);
                            }
                        }));
            }
        };
    }

    /**
     * 사람이 승인한 쓰기의 결과 — 문장마다 바뀐 행 수(모르면 null)와, 실패했으면 그 자리와 엔진의 오류.
     *
     * @param failedAt 실패한 문장의 자리(0 부터). 모두 commit 했으면 -1
     */
    public record WriteRun(List<Long> rowsChanged, int failedAt, SQLException error) {

        public boolean committed() {
            return failedAt < 0;
        }
    }

    /** 승인한 쓰기가 바꾼 행이 DB Source 의 결과 행 상한을 넘었다 — 엔진의 거절이 아니라 quvi-data 가 rollback 한 것이다. */
    public static final class RowsChangedOverCap extends SQLException {

        private final long cap;
        private final long changed;

        RowsChangedOverCap(long cap, long changed) {
            super("the statements changed " + changed + " rows, more than this DB Source's result row cap of " + cap);
            this.cap = cap;
            this.changed = changed;
        }

        public long cap() {
            return cap;
        }

        public long changed() {
            return changed;
        }
    }

    /** 승인한 쓰기가 남긴 행 가운데 그 사람이 볼 수 없는 것이 있다 — quvi-data 가 rollback 한 것이다. */
    public static final class RowOutsideRule extends SQLException {

        RowOutsideRule() {
            super("a row this write would leave is outside the rows this person may see by the table's Access Rule");
        }
    }

    /**
     * 사람이 승인한 쓰기 — 문장 모두를 한 transaction 에서 돌고, 다 되면 commit, 하나라도 실패하면 rollback 한다. 직결 JDBC 만
     * 받는다(트랜잭션을 이 연결에서 쥘 수 있는 transport 가 그것뿐이다). 실행 주체 전환과 실행 시간 상한은 읽기와 같다.
     *
     * <p>함정: 정의를 스스로 commit 하는 엔진(MySQL·Oracle 등)에서는 rollback 이 그 정의를 되돌리지 못한다 — 묻는 쪽이 그것을
     * 사람에게 먼저 말한다.
     */
    public WriteRun executeWrites(List<ExecutableSql> statements, DbSource dbConnection, String userId,
                                  ExecutionClearance clearance) {
        return executeWrites(statements, Set.of(), dbConnection, userId, clearance);
    }

    /**
     * @param answersRows 남긴 행마다 boolean 하나를 결과로 주는 문장의 자리(0 부터) — 참이 아닌 것이 하나라도 있으면
     *                    {@link RowOutsideRule} 로 모두 rollback 한다
     */
    public WriteRun executeWrites(List<ExecutableSql> statements, Set<Integer> answersRows, DbSource dbConnection,
                                  String userId, ExecutionClearance clearance) {
        for (ExecutableSql statement : statements) {
            cleared(clearance, statement, dbConnection);
        }
        if (!dbConnection.supports(DbTransport.Operation.WRITE_TRANSACTION)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "This DB Source's transport cannot run a statement that is not read-only in one transaction.");
        }
        subjectSession.refuseSessionControl(dbConnection, statements.stream().map(ExecutableSql::sql).toList());
        JdbcTemplate jdbcTemplate = jdbcTemplateResolver.getJdbcTemplateByConnection(dbConnection);
        return jdbcTemplate.execute((ConnectionCallback<WriteRun>) connection ->
                asSubject(connection, dbConnection, userId, () -> inOneTransaction(connection, statements,
                        answersRows, dbConnection, userId)));
    }

    /** 승인해도 {@link #executeWrites} 가 실행 주체를 벗어난다고 거부할 쓰기인가 — 사람에게 묻기 전에 본다. */
    public boolean leavesSubject(DbSource dbConnection, List<String> statements) {
        return subjectSession.leavesSubject(dbConnection, statements);
    }

    private WriteRun inOneTransaction(Connection connection, List<ExecutableSql> statements, Set<Integer> answersRows,
                                      DbSource dbConnection, String userId) throws SQLException {
        boolean autoCommit = connection.getAutoCommit();
        connection.setAutoCommit(false);
        List<Long> changed = new ArrayList<>();
        int at = 0;
        Long cap = dbConnection.getResultRowCap();
        long total = 0;
        try {
            JdbcSubjectSession.SubjectWatch subject = subjectSession.keep(connection, dbConnection, userId);
            for (ExecutableSql statement : statements) {
                String sql = stripTrailingSemicolon(statement.sql());
                subject.before(sql);
                Long count = runOne(connection, sql, dbConnection, answersRows.contains(at));
                subject.after();
                changed.add(count);
                total += count == null ? 0 : count;
                // 결과 행 상한은 그 DB 로 가는 모든 문의 한 답이다 — 쓰기는 바꾼 행 수로 잰다. 넘은 문장에서 멈추고 rollback 가지로 간다.
                if (cap != null && cap > 0 && total > cap) {
                    throw new RowsChangedOverCap(cap, total);
                }
                at++;
            }
            String deferred = subject.runsDeferred();
            if (deferred != null) {
                runOne(connection, deferred, dbConnection, false);
                subject.after();
            }
            connection.commit();
            log.info("승인된 쓰기 commit - dbSource={}, statements={}", dbConnection.getId(), statements.size());
            return new WriteRun(changed, -1, null);
        } catch (SQLException e) {
            try {
                connection.rollback();
            } catch (SQLException rollbackFailed) {
                e.addSuppressed(rollbackFailed);
            }
            log.info("승인된 쓰기 rollback - dbSource={}, failedAt={}, sqlState={}", dbConnection.getId(), at,
                    e.getSQLState());
            return new WriteRun(changed, at, e);
        } catch (RuntimeException | Error e) {
            // autocommit 을 다시 켜면 열린 transaction 이 commit 된다(JDBC) — 그 전에 되돌려야 반쯤 돈 쓰기가 남지 않는다.
            try {
                connection.rollback();
            } catch (SQLException rollbackFailed) {
                e.addSuppressed(rollbackFailed);
            }
            throw e;
        } finally {
            // pool 로 돌아가는 연결이 autocommit 꺼진 채면 다음 요청의 문장이 열린 transaction 에 쌓인다.
            connection.setAutoCommit(autoCommit);
        }
    }

    private Long runOne(Connection connection, String sql, DbSource dbConnection, boolean answersRows)
            throws SQLException {
        try (Statement stmt = connection.createStatement()) {
            ScheduledFuture<?> watch = armStatementTimeout(stmt, dbConnection);
            try (CancelScope.Registration onCancel = StatementCancelBinding.register(stmt::cancel)) {
                boolean rows = stmt.execute(sql);
                if (answersRows) {
                    return rowsWithinRule(stmt, rows);
                }
                int count = rows ? -1 : stmt.getUpdateCount();
                return count < 0 ? null : (long) count;
            } finally {
                disarm(watch);
            }
        }
    }

    // 답이 오지 않은 것도 규칙 밖으로 본다 — 확인하지 못한 행을 commit 하지 않는다.
    private static Long rowsWithinRule(Statement stmt, boolean answered) throws SQLException {
        if (!answered) {
            throw new RowOutsideRule();
        }
        long count = 0;
        try (ResultSet rows = stmt.getResultSet()) {
            while (rows.next()) {
                if (!rows.getBoolean(1)) {
                    throw new RowOutsideRule();
                }
                count++;
            }
        }
        return count;
    }

    /**
     * 실행 주체로 session 을 바꾼 채 {@code body} 를 돌린다 — 연결이 켰을 때만. JDBC 실행 경로 전부가 이
     * 한 자리를 지난다.
     */
    private <R> R asSubject(Connection connection, DbSource dbConnection, String userId,
                            JdbcSubjectSession.Body<R> body) throws SQLException {
        try {
            return subjectSession.run(connection, dbConnection, userId, body);
        } catch (SQLException | RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(ExceptionMessage.INTERNAL_ERROR,
                    "Result handling failed: " + e.getMessage(), e);
        }
    }

    /** streaming 실행에서 도착하는 컬럼 헤더·row batch 를 받는 콜백. 호출자(sink)는
     *  헤더를 durable store 에 적고 batch 를 흘려 JVM 힙에 전체를 적재하지 않는다.
     *  checked 예외 허용 — store 쓰기 전파용. */
    public interface RowBatchHandler {
        /** 컬럼 헤더(이름 + 소스 타입) — 스캔 시작 시 정확히 1회, {@link #onBatch} 전에.
         *  0행이어도 호출된다(스키마 보존). */
        void onHeader(List<ColumnHeader> columns) throws Exception;

        /**
         * 결과 전체 행 수 — 읽기 전에 그것을 아는 source(BigQuery·Salesforce)가 {@link #onHeader} 직후, 첫 {@link #onBatch} 전에
         * 한 번 알린다. 모르는 source 는 부르지 않는다.
         */
        default void onTotalRows(long totalRows) throws Exception {
        }

        /** 한 batch 의 행(positional {@code Object[]}). {@link #onHeader} 이후 0회 이상. */
        void onBatch(List<Object[]> batch) throws Exception;

        /**
         * 남은 행을 더 받아야 하는가. false 면 전체 행 수를 미리 아는 source(BigQuery)는 남은 행을 흘리지 않고
         * {@link #onRestSkipped} 를 부를 수 있다. 모르는 source 는 이 값과 무관하게 끝까지 흘린다.
         */
        default boolean wantsMore() {
            return true;
        }

        /** 남은 행을 건너뛸 때 함께 받을 결과의 마지막 행 수. */
        default int tailRows() {
            return 0;
        }

        /** 남은 행 대신 결과의 전체 행 수와 마지막 {@link #tailRows()} 행. 이 뒤로 {@link #onBatch} 는 오지 않는다. */
        default void onRestSkipped(long totalRows, List<Object[]> lastRows) throws Exception {
        }
    }

    /**
     * 단일 SQL 을 streaming 으로 실행 — 결과를 batch 단위로 {@code handler} 에 흘린다(행 수 한도 없음).
     *
     * <p>bounded-heap 이 되는 정도는 transport 마다 다르다. JDBC 는 dialect 별 server-side cursor 설정으로
     * 드라이버 내부 전체 버퍼링까지 막고, BigQuery 는 결과 페이지를 lazy 로 받는다. PROXY 는 gateway 가
     * 결과를 통째로 materialize 해 돌려주므로 흘려도 힙이 줄지 않는다 — 받는 쪽 모양만 같다.
     *
     * @param batchSize handler 에 넘길 batch 행 수 (= fetch 힌트). 0 이하면 1000.
     * @return 소스가 앞 행만 돌려주고 뒤에 더 있다고 밝혔는가(PROXY gateway 의 표시). true 면 handler 가 받은 행은
     *         전체가 아니다 — 받은 행을 전체로 세는 호출자는 {@link #sourceCutRefusal()} 로 거부한다
     */
    public boolean executeStreaming(ExecutableSql executable, DbSource dbConnection,
                                    String workflowId, String userId,
                                    int batchSize, RowBatchHandler sink, ExecutionClearance clearance) {
        cleared(clearance, executable, dbConnection);
        final String rawSqlQuery = executable.sql();
        final int fetch = batchSize > 0 ? batchSize : 1000;
        final long rowCap = ResultRowCap.of(executable, dbConnection);
        final RowBatchHandler handler = ResultRowCap.counting(rowCap, sink);
        return switch (dbConnection.transport()) {
            case PROXY -> {
                SqlResult result = proxyService.executeQuery(dbConnection,
                        stripTrailingSemicolon(rawSqlQuery), workflowId, userId, executable.proxyParams());
                ResultRowCap.checkCut(rowCap, result.rowCount(), result.sourceTruncated());
                try {
                    drainBuffered(result, Integer.MAX_VALUE, 0, fetch, handler);
                } catch (RuntimeException e) {
                    throw e;
                } catch (Exception e) {
                    throw new BusinessException(ExceptionMessage.INTERNAL_ERROR,
                            "결과 처리 실패: " + e.getMessage(), e);
                }
                yield result.sourceTruncated();
            }
            case BIGQUERY -> {
                subjectSession.refuseIfEnabled(dbConnection);
                bigQueryService.streamAll(dbConnection, stripTrailingSemicolon(rawSqlQuery), fetch, handler);
                yield false;
            }
            case SALESFORCE -> {
                subjectSession.refuseIfEnabled(dbConnection);
                salesforceService.streamAll(dbConnection, stripTrailingSemicolon(rawSqlQuery), fetch, handler);
                yield false;
            }
            case JDBC -> {
                // Layer A 는 행 수 한도가 없다(durable store 로 전량 streaming). 결과 행 상한이 있으면 그 다음 행까지만 받으면
                // 판정이 선다 — 드라이버 캡은 최적화고, 거절은 handler 의 행 카운트가 한다.
                withStreamingCursor(rawSqlQuery, dbConnection, userId, List.of(), fetch, cursorCapOf(rowCap), rs -> {
                    List<ColumnHeader> columns = headerColumns(rs);
                    handler.onHeader(columns);
                    List<Object[]> batch = new ArrayList<>(fetch);
                    while (rs.next()) {
                        Object[] row = readRow(rs, columns, false);
                        batch.add(row);
                        if (batch.size() >= fetch) {
                            handler.onBatch(batch);
                            batch = new ArrayList<>(fetch);
                        }
                    }
                    if (!batch.isEmpty()) {
                        handler.onBatch(batch);
                    }
                    return null;
                });
                yield false;
            }
        };
    }

    /**
     * 받은 행을 결과 전체로 세는 자리(보고서 dataset·Data Endpoint·Gold·Code Mapping 수집)가 소스가 자른 결과를 받았을 때
     * 던진다. 받은 행을 전체로 읽으면 행 수와 그것으로 계산한 값이 오류 없이 틀린다.
     */
    public static BusinessException sourceCutRefusal() {
        return new BusinessException(ExceptionMessage.INVALID_INPUT,
                "DB Source 가 결과의 앞 행만 돌려주었습니다 — 뒤에 행이 더 있어 전체 결과로 쓸 수 없습니다. "
                        + "조건이나 집계를 SQL 에 넣어 결과를 줄이세요.");
    }

    /** 소스가 자르지 않은 결과면 그대로, 자른 결과면 {@link #sourceCutRefusal()}. {@code null} 은 그대로 돌려준다. */
    public static SqlResult requireWhole(SqlResult result) {
        if (result != null && result.sourceTruncated()) {
            throw sourceCutRefusal();
        }
        return result;
    }

    /**
     * 행 상한이 걸린 한 페이지 읽기의 요청 형태.
     *
     * @param params    {@code ?} 자리에 순서대로 바인딩할 값. 값을 SQL 에 리터럴로 끼우는 대신 이쪽을
     *                  쓴다 — 방언별 escape 규칙을 재구현하지 않기 위해서다. BigQuery 경로는 전부
     *                  STRING 파라미터가 되므로 호출자가 비교 대상을 문자열로 CAST 해 둬야 한다.
     *                  <b>PROXY 에는 비어 있어야 한다</b> — gateway payload 는 SQL string 하나라 bind 를
     *                  실을 자리가 없다({@link DbSource#requiresInlineLiterals()}). 호출자가 literal 로
     *                  inline 한다.
     * @param maxRows   sink 로 넘길 최대 행 수. <b>양수만 유효</b> — 이 경로의 존재 이유가 상한이다
     *                  (무제한 streaming 은 {@link #executeStreaming}).
     * @param batchSize handler 에 넘길 batch 행 수(= fetch 힌트). 0 이하면 500.
     */
    public record BoundedRead(List<Object> params, int maxRows, int offset, int batchSize) {

        public BoundedRead {
            params = params == null ? List.of() : List.copyOf(params);
            if (maxRows <= 0) {
                throw new IllegalArgumentException("BoundedRead.maxRows 는 양수여야 합니다: " + maxRows);
            }
            if (offset < 0) {
                offset = 0;
            }
            if (batchSize <= 0) {
                batchSize = 500;
            }
        }

        public BoundedRead(int maxRows) {
            this(List.of(), maxRows, 0, 0);
        }

        List<String> stringParams() {
            return params.stream().map(String::valueOf).toList();
        }
    }

    /**
     * 행 상한 + offset 이 걸린 streaming 읽기 — <b>JDBC · BigQuery 공용 단일 경로</b>.
     * {@link #execute} 는 결과 전체를 힙에 모으고 {@link #executeStreaming} 은 상한이 없어(둘 다
     * NL2SQL 실행 경로의 형상), "한 페이지만 / 파일 한 개만" 읽는 호출자는 둘 다 쓸 수 없다.
     *
     * <p><b>이 메서드가 SqlExecutor 에 있는 이유</b>: 행을 흘려 받는 것만으론 bounded-heap 이 되지
     * 않는다 — 드라이버가 결과를 통째로 버퍼링하면 그만이다. 그걸 막는 dialect 셋업(PostgreSQL
     * {@code autoCommit=false}, MySQL {@code fetchSize=MIN_VALUE} 등)은 {@link #withStreamingCursor}
     * 에 있고, 호출자가 밖에서 {@code PreparedStatement} 를 직접 열면 그 지식이 통째로 빠진다.
     * ⛔ 그러니 여기 대신 자체 JDBC 루프를 만들지 말 것.
     *
     * <p><b>세 transport 모두 지원한다</b> — 상한을 거는 지점만 다르다. JDBC 는 {@code setMaxRows} +
     * server-side cursor, BigQuery 는 결과 iterate 중단, PROXY 은 gateway 가 결과를 통째로
     * materialize 하므로 <b>SQL 에 이미 상한이 들어 있어야 한다</b>
     * ({@link DbSource#requiresRowCapInSql()} — 호출자 책임). 여기서 SQL 을 고쳐 상한을 넣지
     * 않는 이유는 그 메서드 javadoc 에 있다(정렬 한 겹 내려감 · MSSQL {@code TOP} 자리).
     *
     * @return 한도에서 끊겼는지. true 면 실제 행 수는 넘긴 행 수보다 많다(한도 다음 행의 실재로 판정, PROXY 는 gateway 가
     *         잘랐다고 밝힌 때도).
     */
    public boolean streamBounded(ExecutableSql executable, DbSource dbConnection,
                                 BoundedRead spec, String workflowId, String userId,
                                 RowBatchHandler sink, ExecutionClearance clearance) {
        cleared(clearance, executable, dbConnection);
        final String rawSqlQuery = executable.sql();
        final long rowCap = ResultRowCap.of(executable, dbConnection);
        final RowBatchHandler handler = ResultRowCap.counting(rowCap, sink);
        return switch (dbConnection.transport()) {
            // default 를 두지 않는다 — transport 가 늘면 여기서 컴파일이 멈춘다(조용히 JDBC 로 떨어지지 않게).
            case PROXY -> {
                // bind 값이 실릴 field 가 wire 에 없다 — 여기서 거부하지 않으면 `?` 가 남은 문장이 값 없이 나가고
                // gateway 의 문법 오류로만 드러난다.
                if (!spec.params().isEmpty()) {
                    throw new IllegalArgumentException("PROXY 로 위임하는 SQL 에는 bind parameter 를 실을 수 없습니다 — "
                            + "literal 로 inline 해야 합니다 (" + spec.params().size() + "개)");
                }
                // gateway 가 이 신원으로 권한을 고른다 — JDBC 경로의 대응물은 asSubject 의 session 전환이다.
                SqlResult result = proxyService.executeQuery(dbConnection,
                        stripTrailingSemicolon(rawSqlQuery), workflowId, userId, executable.proxyParams());
                // 받은 행만 판정한다 — 결과 전체를 보려면 SQL 에 넣는 상한이 결과 행 상한 다음 행까지 닿아야 한다. 그것은 상한을
                // SQL 에 넣는 쪽(DbBrowseService)의 일이다.
                ResultRowCap.checkCut(rowCap, result.rowCount(), result.sourceTruncated());
                try {
                    // gateway 가 잘랐다고 밝혔으면 받은 행 뒤에 더 있다 — 상한에 닿지 않았어도 끊긴 것이다.
                    yield drainBuffered(result, spec.maxRows(), spec.offset(), spec.batchSize(), handler)
                            || result.sourceTruncated();
                } catch (RuntimeException e) {
                    throw e;
                } catch (Exception e) {
                    throw new BusinessException(ExceptionMessage.INTERNAL_ERROR,
                            "결과 처리 실패: " + e.getMessage(), e);
                }
            }
            case BIGQUERY -> {
                subjectSession.refuseIfEnabled(dbConnection);
                yield bigQueryService.streamBounded(dbConnection, stripTrailingSemicolon(rawSqlQuery),
                        spec.stringParams(), spec.maxRows(), spec.offset(), spec.batchSize(), handler);
            }
            case SALESFORCE -> {
                // REST 질의에는 bind 를 실을 자리가 없다 — `?` 가 남은 문장을 값 없이 보내지 않는다.
                if (!spec.params().isEmpty()) {
                    throw new IllegalArgumentException("Salesforce 로 보내는 SOQL 에는 bind parameter 를 실을 수 없습니다 — "
                            + "literal 로 inline 해야 합니다 (" + spec.params().size() + "개)");
                }
                subjectSession.refuseIfEnabled(dbConnection);
                yield salesforceService.streamBounded(dbConnection, stripTrailingSemicolon(rawSqlQuery),
                        spec.maxRows(), spec.offset(), spec.batchSize(), handler);
            }
            case JDBC -> {
                // 드라이버 캡은 offset 까지 포함해야 한다 — 앞 offset 행을 읽고 버리는 방식이라
                // 캡에서 offset 을 빼면 마지막 페이지가 잘린다.
                // 결과 행 상한이 있으면 창 뒤의 행도 상한 다음 행까지 세어야 판정이 선다 — 커서 캡이 그만큼 넓어진다.
                Boolean truncated = withStreamingCursor(rawSqlQuery, dbConnection, userId, spec.params(),
                        spec.batchSize(), Math.max(cursorCap(spec.offset(), spec.maxRows()), cursorCapOf(rowCap)),
                        rs -> drainBounded(rs, spec.maxRows(), spec.offset(), spec.batchSize(), handler, rowCap));
                yield Boolean.TRUE.equals(truncated);
            }
        };
    }

    /**
     * 커서에 걸 행 상한 = offset + maxRows. "전부" 를 뜻하는 {@code Integer.MAX_VALUE} 가 들어오면 int 덧셈이
     * 음수로 넘쳐 상한이 사라지거나(0 이하 = 무제한) 드라이버가 거부하므로 {@code Integer.MAX_VALUE} 에서 멈춘다.
     */
    static int cursorCap(int offset, int maxRows) {
        return (int) Math.min((long) offset + maxRows, Integer.MAX_VALUE);
    }

    /** 결과 행 상한을 판정할 커서 캡 — 상한이 없으면 0(무제한). 드라이버 캡은 이 값 + 1 이다({@link #driverRowCap}). */
    static int cursorCapOf(long rowCap) {
        return rowCap > ResultRowCap.NONE ? (int) Math.min(rowCap, Integer.MAX_VALUE) : 0;
    }

    /**
     * {@code setMaxRows} 에 넘길 값 = 한도 + 1 — 한 행을 더 읽어 "더 있음" 을 판정한다. 한도가
     * {@code Integer.MAX_VALUE} 면 +1 이 {@code Integer.MIN_VALUE} 가 되어 JDBC 규격상 {@code SQLException}
     * ("max row count must be >= 0")이므로 그대로 둔다 — 그 한 행은 어차피 없다.
     */
    static int driverRowCap(int maxRows) {
        return maxRows == Integer.MAX_VALUE ? Integer.MAX_VALUE : maxRows + 1;
    }

    /**
     * 이미 materialize 된 결과({@link SqlResult}) → {@link RowBatchHandler}. PROXY 전용.
     *
     * <p>여기서 자르는 것은 <b>화면·파일에 나가는 행 수</b>일 뿐 힙 사용량이 아니다 — gateway 응답이
     * 이미 전부 메모리에 있다. 힙을 지키는 것은 SQL 에 들어간 상한이고
     * ({@link DbSource#requiresRowCapInSql()}) 이 절단은 그 상한이 한도+1 로 잡혀 있을 때
     * "더 있음" 을 판정하기 위한 것이다.
     */
    static boolean drainBuffered(SqlResult result, int maxRows, int offset, int batchSize,
                                 RowBatchHandler handler) throws Exception {
        handler.onHeader(result.columns());

        List<Object[]> rows = result.rows();
        List<Object[]> batch = new ArrayList<>(Math.min(maxRows, batchSize));
        int written = 0;
        for (int i = offset; i < rows.size(); i++) {
            if (written >= maxRows) {
                if (!batch.isEmpty()) {
                    handler.onBatch(batch);
                }
                return true;
            }
            batch.add(rows.get(i));
            written++;
            if (batch.size() >= batchSize) {
                handler.onBatch(batch);
                batch = new ArrayList<>(batchSize);
            }
        }
        if (!batch.isEmpty()) {
            handler.onBatch(batch);
        }
        return false;
    }

    /**
     * ResultSet → {@link RowBatchHandler} 상한 적재 코어 (테스트 가능 — mocked ResultSet + fake
     * handler 로 offset skip·truncation 판정·0행 헤더 보존 검증).
     *
     * <p>offset 은 {@code LIMIT ... OFFSET} 절이 아니라 앞 행 skip 으로 처리한다 — offset 문법이
     * 방언마다 다르고(MSSQL 은 {@code OFFSET} 에 {@code ORDER BY} 를 요구한다) 임의 테이블에 걸
     * 정렬 키가 없다. 대신 offset 이 커질수록 페이지 비용이 선형으로 늘어, 호출자는 상한을 두거나 건너뛰기를
     * 자기 SQL 에 싣고 여기엔 0 을 넘긴다.
     *
     * <p>offset 이 결과 끝을 넘으면 {@code false}(빈 페이지)다 — 잘린 게 아니다.
     */
    static boolean drainBounded(ResultSet rs, int maxRows, int offset, int batchSize,
                                RowBatchHandler handler) throws Exception {
        return drainBounded(rs, maxRows, offset, batchSize, handler, ResultRowCap.NONE);
    }

    /**
     * {@link #drainBounded(ResultSet, int, int, int, RowBatchHandler)} + 결과 행 상한 — 창을 다 채운 뒤에도 상한 다음 행이
     * 있는지까지 세고, 있으면 거절한다. 창의 행은 이미 넘겼으므로, 넘긴 행을 거둘 수 없는 호출자는 이 앞에서 따로 센다.
     */
    static boolean drainBounded(ResultSet rs, int maxRows, int offset, int batchSize,
                                RowBatchHandler handler, long rowCap) throws Exception {
        List<ColumnHeader> columns = headerColumns(rs);
        // 0행이어도 헤더는 산다 — RLS 가 컬럼을 걷어낸 결과의 스키마를 화면이 알아야 한다.
        handler.onHeader(columns);

        for (int skipped = 0; skipped < offset; skipped++) {
            if (!rs.next()) {
                return false;
            }
        }

        List<Object[]> batch = new ArrayList<>(Math.min(maxRows, batchSize));
        int written = 0;
        while (rs.next()) {
            ResultRowCap.check(rowCap, (long) offset + written + 1);
            if (written >= maxRows) {
                // 한도 다음 행이 실제로 있다 = 끊겼다. 이 행은 넘기지 않는다.
                if (!batch.isEmpty()) {
                    handler.onBatch(batch);
                }
                if (rowCap > ResultRowCap.NONE) {
                    long seen = (long) offset + written + 1;
                    while (seen <= rowCap && rs.next()) {
                        seen++;
                    }
                    ResultRowCap.check(rowCap, seen);
                }
                return true;
            }
            Object[] row = readRow(rs, columns, false);
            batch.add(row);
            written++;
            if (batch.size() >= batchSize) {
                handler.onBatch(batch);
                batch = new ArrayList<>(batchSize);
            }
        }
        if (!batch.isEmpty()) {
            handler.onBatch(batch);
        }
        return false;
    }

    /** {@link #withStreamingCursor} 안에서 ResultSet 을 소비하는 처리기. checked 예외 허용. */
    @FunctionalInterface
    private interface CursorProcessor<R> {
        R process(ResultSet rs) throws Exception;
    }

    /**
     * dialect-aware <b>server-side cursor 셋업</b>을 공유하는 streaming 커서 코어 (Layer A
     * {@link #executeStreaming} 와 federation {@link #executeForFederationStreaming} 공용 — 커서 셋업을
     * 중복 구현하지 않는다). autoCommit 토글(PG)·{@link #applyStreamingFetchSize}·
     * {@code TYPE_FORWARD_ONLY}·optional {@code setMaxRows} 까지가 코어의 책임이고, ResultSet 의
     * 컬럼/행 소비(타입 산출·batch·한도 카운트)는 {@code processor} 가 한다.
     *
     * <p><b>bounded-heap 의 dialect 의존성:</b> 이 셋업이 실제 server-side cursor 를
     * 띄워 드라이버 측 전체 버퍼링까지 막는 dialect 는 <b>PostgreSQL</b>(autoCommit=false + fetchSize),
     * <b>MySQL/MariaDB</b>(fetchSize=Integer.MIN_VALUE), <b>Oracle</b>·<b>CUBRID</b>(fetchSize round-trip)다.
     * <b>MSSQL</b> 은 {@code setFetchSize} 만으론 server-side cursor 가 안 떠 연결 속성({@code selectMethod=cursor})이
     * 필요하고, <b>DuckDB</b> 도 같은 이유로 연결 속성({@code jdbc_stream_results})에서 커서가 뜬다.
     * <b>SQLite</b> 는 드라이버가 원래 한 행씩 꺼낸다.
     * 그 외 default 분기 dialect(DB2/Redshift/Snowflake/Databricks 등)는 client-side 버퍼링으로
     * 떨어질 수 있다 — ⚠️ 그 dialect 에서는 bounded-heap 이 <b>발현하지 않는다</b>. {@code maxRows}
     * 한도(아래)만 dialect 무관하게 유효하므로, 힙 보호를 fetchSize 에만 의존하지 말 것.
     *
     * <p>⚠️ {@code setMaxRows} 도 <b>모든 드라이버가 지키지는 않는다</b> — DuckDB 는 조용히 무시한다
     * (설정 직후 {@code getMaxRows()} 가 0 을 보고한다). 그래서 이 캡은 최적화이고, 실제 상한은
     * 아래 소비 루프의 행 카운트가 지킨다. 캡을 상한의 <b>근거</b>로 삼지 말 것.
     *
     * @param userId  실행 주체 — 연결이 Execute as subject 을 켰으면 이 신원으로 session 이 바뀐다
     * @param params  {@code ?} 자리에 순서대로 바인딩할 값. 비어 있으면 바인딩하지 않는다.
     * @param maxRows 0 이하면 무제한(Layer A). 양수면 드라이버 캡 {@code setMaxRows} 를 걸고,
     *                초과 판정은 {@code processor} 의 행 카운트가 한다.
     */
    private <R> R withStreamingCursor(String rawSqlQuery, DbSource dbConnection, String userId,
                                      List<Object> params, int fetch, int maxRows,
                                      CursorProcessor<R> processor) {
        final String sqlQuery = stripTrailingSemicolon(rawSqlQuery);
        JdbcTemplate jdbcTemplate = jdbcTemplateResolver.getJdbcTemplateByConnection(dbConnection);
        return jdbcTemplate.execute((ConnectionCallback<R>) connection ->
                asSubject(connection, dbConnection, userId, () -> {
            // 주체 전환(PostgreSQL)이 먼저 autoCommit 을 껐으면 여기서는 안 건드린다 — 되돌림도 그쪽 몫.
            boolean prevAutoCommit = connection.getAutoCommit();
            boolean toggledAutoCommit = false;
            // PostgreSQL server-side cursor 는 autoCommit=false + 양수 fetchSize 일 때만 동작한다 —
            // 기본 autoCommit=true 면 pgjdbc 가 전체 결과를 JVM 힙에 버퍼링해 bounded-heap 이 무력화된다.
            if (dbConnection.getDbType() == DbType.POSTGRESQL && prevAutoCommit) {
                connection.setAutoCommit(false);
                toggledAutoCommit = true;
            }
            try (PreparedStatement stmt = connection.prepareStatement(
                    sqlQuery, ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY)) {
                for (int i = 0; i < params.size(); i++) {
                    stmt.setObject(i + 1, params.get(i));
                }
                applyStreamingFetchSize(stmt, dbConnection.getDbType(), fetch);
                if (maxRows > 0) {
                    // dialect SQL(LIMIT/ROWNUM/TOP)이 아니라 JDBC 표준 API 로 캡을 건다 — vendor-neutral.
                    stmt.setMaxRows(driverRowCap(maxRows));
                }
                // 소비 루프까지 덮도록 executeQuery 앞에서 arm 한다 — 첫 행 뒤에 서버가 멈추는
                // streaming 특유의 정지는 드라이버 캡이 못 잡는다.
                ScheduledFuture<?> watch = armStatementTimeout(stmt, dbConnection);
                try (CancelScope.Registration onCancel = StatementCancelBinding.register(stmt::cancel);
                     ResultSet rs = stmt.executeQuery()) {
                    return processor.process(rs);
                } finally {
                    disarm(watch);
                }
            } catch (SQLException e) {
                // 문장을 거부한 것은 DB 다 — 그 사유가 호출자(에이전트·SQL 편집기)가 문장을 고칠
                // 유일한 단서라 여기서 일반화하지 않는다.
                throw new StatementRefusedException("Query Execution Failed: " + e.getMessage(), e);
            } catch (RuntimeException e) {
                // SliceOverflowException(bounded-refuse 신호) 포함 — 래핑하지 않고 그대로 전파.
                throw e;
            } catch (Exception e) {
                throw new BusinessException(ExceptionMessage.INTERNAL_ERROR,
                        "Streaming result handling failed: " + e.getMessage(), e);
            } finally {
                if (toggledAutoCommit) {
                    // read-only 질의 — rollback 으로 cursor/txn 즉시 해제 후 autoCommit 복구
                    // (Hikari 가 연결을 풀로 돌려보내므로 복구 누락 시 다음 사용자에게 새어나간다).
                    try { connection.rollback(); } catch (SQLException ignore) { /* best-effort */ }
                    try { connection.setAutoCommit(prevAutoCommit); } catch (SQLException ignore) { /* best-effort */ }
                }
            }
        }));
    }

    /** dialect 별 streaming fetch 설정 (vendor-neutral 분기). 미지원 dialect 는 fetchSize 힌트만(best-effort). */
    private static void applyStreamingFetchSize(PreparedStatement stmt, DbType dbType, int fetch)
            throws SQLException {
        switch (dbType) {
            case MYSQL:
            case MARIA:
                // MySQL Connector/J 는 fetchSize=Integer.MIN_VALUE 일 때만 row-by-row streaming.
                stmt.setFetchSize(Integer.MIN_VALUE);
                break;
            case POSTGRESQL:
            case ORACLE:
            case MSSQL:
            case CUBRID:
                stmt.setFetchSize(fetch);
                break;
            case DUCKDB:
                // 커서를 여는 건 fetchSize 가 아니라 연결 속성({@code jdbc_stream_results}) 이라
                // 여기서 할 일이 없다 — 힌트를 걸어도 무시되므로 걸지 않는다.
                break;
            default:
                try { stmt.setFetchSize(fetch); } catch (SQLException ignore) { /* 힌트 무시 가능 */ }
        }
    }

    /**
     * BigQuery federation 추출의 2단계 streaming 읽기를 연다 — 상세 계약은
     * {@link BigQueryService#openFederationRead}.
     *
     * <p>여기 있는 이유는 <b>세미콜론 strip 하나</b>다. federation 의 모든 실행 진입이 이 클래스를
     * 거치면서 그 처리를 하는데, 라우터가 {@code BigQueryService} 를 직접 부르면 그 한 줄만 빠지고
     * 그 사실이 어디에도 안 적힌다.
     *
     * <p>JDBC 짝({@link #executeForFederationStreaming})과 모양이 다른 것은 의도다 — BigQuery 는
     * 읽기 전에 결과 행 수를 알고 JDBC 커서는 모른다. 그 비대칭이 API 에 보여야 호출자가 그 정보를 쓴다.
     */
    public FederationRead openBigQueryFederationRead(ExecutableSql executable,
                                                                    DbSource dbConnection,
                                                                    ExecutionClearance clearance) {
        cleared(clearance, executable, dbConnection);
        if (!dbConnection.isBigQuery()) {
            throw new IllegalStateException(
                    "openBigQueryFederationRead 는 BigQuery source 전용입니다.");
        }
        subjectSession.refuseIfEnabled(dbConnection);
        FederationRead read = bigQueryService.openFederationRead(dbConnection,
                stripTrailingSemicolon(executable.sql()));
        requireUnderRowCap(executable, dbConnection, read);
        return read;
    }

    /**
     * Salesforce federation 추출의 2단계 읽기를 연다 — 첫 page 가 결과 전체 행 수를 알린다. 이 클래스를 지나는 까닭은
     * BigQuery 짝({@link #openBigQueryFederationRead})과 같다.
     */
    public FederationRead openSalesforceFederationRead(ExecutableSql executable, DbSource dbConnection,
                                                       ExecutionClearance clearance) {
        cleared(clearance, executable, dbConnection);
        if (dbConnection.transport() != DbTransport.SALESFORCE) {
            throw new IllegalStateException("openSalesforceFederationRead 는 Salesforce source 전용입니다.");
        }
        subjectSession.refuseIfEnabled(dbConnection);
        FederationRead read = salesforceService.openFederationRead(dbConnection,
                stripTrailingSemicolon(executable.sql()));
        requireUnderRowCap(executable, dbConnection, read);
        return read;
    }

    // 2단계 읽기는 첫 행 전에 결과 전체 행 수를 안다 — 상한을 넘으면 열자마자 거절한다.
    private static void requireUnderRowCap(ExecutableSql executable, DbSource dbConnection, FederationRead read) {
        long rowCap = ResultRowCap.of(executable, dbConnection);
        if (rowCap > ResultRowCap.NONE) {
            ResultRowCap.check(rowCap, read.totalRows());
        }
    }

    /**
     * federation 적재용 <b>streaming</b> typed fetch. 단일-source
     * {@link #execute} 와 달리 slice 행을 힙에 통째로 모으지
     * 않고, server-side cursor 에서 batch 로 읽어 {@code sink} 로 즉시 흘려보내고 버린다 — JDBC
     * main-source 적재의 bounded-heap 보장(dialect 의존성은 {@link #withStreamingCursor} javadoc).
     *
     * <p><b>JDBC source 전용 단일 경로</b> — source-type 분기를 두지 않는다. 다른 source 는
     * {@code FederationQueryExecutor} 라우팅이 여기로 안 보내며, 각자 가는 곳이 다르다: BigQuery 는 {@link #openBigQueryFederationRead}(2단계 streaming
     * 읽기)로, PROXY 는 <b>어디로도 가지 않는다</b>({@link DbTransport.Operation#TYPED_FETCH} 불가로 거부).
     * 진입 시 계약 가드만 둔다.
     *
     * <p><b>행 상한이 없다</b> — 조회에는 한도가 걸리지 않으므로 커서는 끝까지 간다. 적재 한도는
     * {@code sink} 가 지키고(초과분을 안 받는다), 힙 상한은 batch 하나와 sink 쪽 spill 이 지킨다.
     *
     * @param batchSize sink 로 흘릴 batch 행 수(= fetch 힌트). 0 이하면 1000.
     * @return 소스가 낸 총 행 수(적재된 행 수가 아니다 — sink 가 한도에서 그만 받았을 수 있다).
     */
    public long executeForFederationStreaming(ExecutableSql executable, DbSource dbConnection,
                                              String workflowId, String userId,
                                              int batchSize, FederationSliceSink sink,
                                              ExecutionClearance clearance) {
        cleared(clearance, executable, dbConnection);
        final String rawSqlQuery = executable.sql();
        if (dbConnection.transport() != DbTransport.JDBC) {
            // 계약 가드(보강 2): 이 경로는 JDBC main-source 전용. 라우팅이 BigQuery/PROXY 을 안 보낸다.
            // ⚠️ 둘의 갈 곳이 다르다 — PROXY 는 어디로 "보내는" 것이 아니라 TYPED_FETCH 불가로 라우팅 전에
            // 거부된다. 한 문장으로 뭉치면 다음 사람이 PROXY 를 그리로 보내고 죽는다.
            throw new IllegalStateException(
                    "executeForFederationStreaming 은 JDBC source 전용입니다 — "
                    + "BigQuery 는 openBigQueryFederationRead, Salesforce 는 openSalesforceFederationRead 로 라우팅하고, "
                    + "PROXY 는 federation source 로 쓸 수 없습니다.");
        }
        final int fetch = batchSize > 0 ? batchSize : 1000;
        final long rowCap = ResultRowCap.of(executable, dbConnection);
        Long count = withStreamingCursor(rawSqlQuery, dbConnection, userId, List.of(), fetch, cursorCapOf(rowCap),
                rs -> streamFederationSlice(rs, fetch, sink, rowCap));
        return count != null ? count : 0L;
    }

    /**
     * ResultSet → {@link FederationSliceSink} streaming 적재 코어 (테스트 가능 — H2 없이 mocked
     * ResultSet + fake sink 로 batching/타입충실도 검증). 힙엔 batch 하나만 둔다.
     *
     * <p>행 상한을 모른다 — 커서를 끝까지 돌린다. 한도는 sink 의 것이다.
     */
    static long streamFederationSlice(ResultSet rs, int batchSize, FederationSliceSink sink)
            throws SQLException {
        return streamFederationSlice(rs, batchSize, sink, ResultRowCap.NONE);
    }

    /** 결과 행 상한이 있으면 그 다음 행에서 거절한다 — 적재 한도(sink)와 달리 조회 자체의 거절이다. */
    static long streamFederationSlice(ResultSet rs, int batchSize, FederationSliceSink sink, long rowCap)
            throws SQLException {
        final int fetch = batchSize > 0 ? batchSize : 1000;
        List<ColumnHeader> columns = headerColumns(rs, true);
        sink.open(columns);
        List<Object[]> batch = new ArrayList<>(fetch);
        long count = 0;
        while (rs.next()) {
            count++;
            ResultRowCap.check(rowCap, count);
            Object[] row = readRow(rs, columns, true);
            batch.add(row);
            if (batch.size() >= fetch) {
                sink.accept(batch);
                batch = new ArrayList<>(fetch);
            }
        }
        if (!batch.isEmpty()) {
            sink.accept(batch);
        }
        return count;
    }

    /**
     * ResultSet metadata → 캐리어 컬럼 헤더. 이 클래스의 모든 결과 경로가 여기 하나를 쓴다.
     *
     * <p>precision/scale 은 metadata 값을 <b>정규화 없이</b> 그대로 싣는다 — 정밀도 미지정 판정은 적재 파생이
     * 원래 값으로 한다. Oracle sentinel scale -127 을 0 으로 고치면 {@code FLOAT}(126,-127)이 정수로 적재돼
     * 소수부가 반올림된다.
     */
    private static List<ColumnHeader> headerColumns(ResultSet rs) throws SQLException {
        return headerColumns(rs, false);
    }

    /**
     * {@code byVendorName} 면 드라이버가 vendor 타입 이름으로만 알리는 타입(시간대·vendor 부동소수·interval·uuid·json)을
     * 이름으로 올린다 — federation 적재 전용. 이때 값은 {@link #readCell} 로 읽어야 헤더와 값이 같은 타입을 지닌다.
     * 단일-source 결과는 아직 드라이버가 보고한 코드 그대로다(표시 문자열이 달라지므로 따로 정할 일).
     */
    private static List<ColumnHeader> headerColumns(ResultSet rs, boolean byVendorName) throws SQLException {
        ResultSetMetaData md = rs.getMetaData();
        String product = databaseProductName(rs);
        boolean sqlite = "SQLite".equals(product);
        // 함정: duckdb_jdbc 의 isSigned 는 늘 false 다 — 믿으면 부호 있는 TINYINT 의 음수가 적재에서 넘친다.
        // 부호와 폭은 DuckDB 가 보고한 타입 이름이 말한다.
        boolean duckDb = "DuckDB".equals(product);
        int columnCount = md.getColumnCount();
        List<ColumnHeader> columns = new ArrayList<>(columnCount);
        for (int i = 1; i <= columnCount; i++) {
            int sqlType = md.getColumnType(i);
            // 부호를 isSigned 로 묻는 것은 tinyint 뿐이다 — MSSQL·Sybase tinyint(0–255)는 이름에도 부호가 없지만,
            // MySQL·MariaDB 의 다른 부호 없는 정수는 이름(INT UNSIGNED 등)이 말한다. 모든 정수에 물으면 isSigned 를
            // 엉터리로 답하는 드라이버 하나가 그 소스의 음수 정수 적재를 전부 깨뜨린다.
            ColumnType type;
            if (!byVendorName) {
                type = ColumnType.fromJdbc(sqlType);
            } else if (duckDb) {
                type = ColumnType.fromDuckDbJdbc(sqlType, md.getColumnTypeName(i));
            } else {
                type = ColumnType.fromJdbc(sqlType, md.getColumnTypeName(i),
                        sqlType == Types.TINYINT && !md.isSigned(i));
            }
            columns.add(sqlite
                    ? sqliteHeader(md.getColumnLabel(i), type)
                    : new ColumnHeader(md.getColumnLabel(i), type, md.getPrecision(i), md.getScale(i)));
        }
        return columns;
    }

    /**
     * 현재 행을 읽는다. {@code byColumnType} 이면 federation 적재용 규칙({@link #readCell})을 쓴다 — 헤더를 {@code headerColumns(rs, true)} 로
     * 올린 경로가 그렇다. 아니면 드라이버가 주는 값 그대로({@code getObject}). 행을 읽는 규칙이 더해지면 여기 한 곳에서 더한다.
     */
    private static Object[] readRow(ResultSet rs, List<ColumnHeader> columns, boolean byColumnType) throws SQLException {
        Object[] row = new Object[columns.size()];
        for (int i = 1; i <= row.length; i++) {
            row[i - 1] = byColumnType ? readCell(rs, i, columns.get(i - 1).type()) : rs.getObject(i);
        }
        return row;
    }

    private static Object readCell(ResultSet rs, int index, ColumnType type) throws SQLException {
        switch (type) {
            // 드라이버는 시간대를 드는 값을 Timestamp 로 주면 오프셋이 이미 없다 — 순간(instant)을 그대로 받는다.
            case TIMESTAMP_TZ:
                return rs.getObject(index, OffsetDateTime.class);
            // 드라이버 객체(OffsetTime·PGInterval·PGobject)는 substrate 바인더가 받지 못한다 — 소스 표기 문자열로
            // 받으면 적재의 CAST 가 타입을 되살린다. timetz 는 Time 으로 받는 순간 오프셋이 사라진다.
            case TIME_TZ:
            case INTERVAL:
            case UUID:
            case JSON:
                return rs.getString(index);
            default:
                return detached(rs.getObject(index));
        }
    }

    // 큰 글·이진·배열은 드라이버가 핸들로 준다 — 바인더가 받지 못하고 커서가 열린 동안만 읽히므로 여기서 값으로 바꾼다.
    private static Object detached(Object value) throws SQLException {
        try {
            if (value instanceof Clob clob) {
                try (Reader reader = clob.getCharacterStream()) {
                    StringWriter text = new StringWriter();
                    reader.transferTo(text);
                    return text.toString();
                }
            }
            if (value instanceof Blob blob) {
                try (InputStream in = blob.getBinaryStream()) {
                    return in.readAllBytes();
                }
            }
            if (value instanceof Array array) {
                return JSON.writeValueAsString(jsonElement(array, false));
            }
            return value;
        } catch (IOException e) {
            throw new SQLException("큰 값이나 배열을 읽지 못했습니다: " + e.getMessage(), e);
        }
    }

    // 함정: timestamptz 배열의 원소도 Timestamp 로 온다 — 벽시계로 적으면 시간대가 사라지므로 순간(UTC)으로 적는다.
    private static Object jsonElement(Object value, boolean instant) throws SQLException {
        if (value instanceof Array array) {
            boolean zoned = ColumnType.fromJdbc(array.getBaseType(), array.getBaseTypeName()) == ColumnType.TIMESTAMP_TZ;
            return jsonElement(array.getArray(), zoned);
        }
        // 원소가 핸들·구조체여도 값으로 푼다 — String.valueOf 는 객체 이름을 적어 틀린 값이 에러 없이 실린다.
        if (value instanceof Clob) {
            return detached(value);
        }
        if (value instanceof Struct struct) {
            return jsonElement(struct.getAttributes(), false);
        }
        if (value instanceof byte[] || value instanceof Blob) {
            // 이진은 글로 인코딩해 결과에 남기지 않는다. 크기 표시로 바꾸면 다른 값이 에러 없이 실리므로 이유를 말하고 거절한다.
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "이진 값의 배열은 적재할 수 없습니다 — 그 컬럼을 SQL 에서 빼거나 원소를 글로 바꿔 고르세요.");
        }
        if (value instanceof Object[] items) {
            List<Object> elements = new ArrayList<>(items.length);
            for (Object item : items) {
                elements.add(jsonElement(item, instant));
            }
            return elements;
        }
        // 원시 타입 배열(int[] 등)은 JSON writer 가 그대로 배열로 쓴다.
        if (value == null || value instanceof Number || value instanceof Boolean || value.getClass().isArray()) {
            return value;
        }
        if (instant && value instanceof Timestamp ts) {
            return ts.toInstant().toString();
        }
        return String.valueOf(TemporalDisplay.wallClock(value));
    }

    private static String databaseProductName(ResultSet rs) throws SQLException {
        Statement stmt = rs.getStatement();
        return stmt != null ? stmt.getConnection().getMetaData().getDatabaseProductName() : null;
    }

    /**
     * SQLite 의 컬럼 타입은 선언일 뿐이고 값은 저장 클래스(정수·실수·문자열·BLOB)로 온다 — 드라이버는 선언을
     * 보고하지만 {@code getObject} 는 저장 클래스대로 준다. 헤더를 값 쪽에 맞춘다. 선언을 그대로 믿으면
     * {@code NUMERIC} 선언 아래 오는 실수가 precision 0 의 DECIMAL 로 보고돼 소수 10자리부터 반올림되고,
     * {@code REAL}(64-bit 값)이 32-bit 로 적재되고, {@code DATE} 헤더 아래 문자열이 실린다.
     */
    private static ColumnHeader sqliteHeader(String label, ColumnType declared) {
        ColumnType type;
        if (declared.isInteger() || declared == ColumnType.BOOLEAN) {
            type = ColumnType.BIGINT;
        } else if (declared == ColumnType.REAL || declared == ColumnType.DOUBLE || declared == ColumnType.DECIMAL) {
            type = ColumnType.DOUBLE;
        } else if (declared == ColumnType.BINARY || declared == ColumnType.BLOB) {
            type = declared;
        } else {
            type = ColumnType.VARCHAR;
        }
        return new ColumnHeader(label, type, null, null);
    }

    /**
     * federation slice bounded-refuse 신호 — streaming 적재 중 maxRows 초과 검출. 관측 행 수
     * (= maxRows+1 하한)를 실어 {@code FederationQueryExecutor} 가 동일한 거부 메시지를 만든다.
     * RuntimeException 이라 {@code JdbcTemplate} 콜백 밖으로 래핑 없이 전파된다.
     */
    public static class SliceOverflowException extends RuntimeException {
        private final long observedRows;

        public SliceOverflowException(long observedRows) {
            super("federation slice 한도 초과 (관측 " + observedRows + "행)");
            this.observedRows = observedRows;
        }

        public long observedRows() {
            return observedRows;
        }
    }

    /**
     * Oracle JDBC는 statement terminator `;`를 받지 않아 ORA-00933으로 실패한다.
     * 모델(특히 Qwen)이 trailing `;`를 붙여 생성하는 경우가 있어 JDBC 진입 직전에 제거.
     */
    private static String stripTrailingSemicolon(String sql) {
        if (sql == null) return null;
        return sql.strip().replaceAll(";\\s*$", "");
    }

    /**
     * ResultSet → {@link SqlResult} 캐리어 — 단일-source {@link #execute} 용(상한 없음).
     * 값은 {@code rs.getObject} JVM scalar 그대로이고 <b>null 도 자리를 지킨다</b>(positional 배열이라
     * 자리가 밀리면 컬럼이 어긋난다). 0행이어도 헤더는 산다.
     */
    private static SqlResult toSqlResult(ResultSet rs, long rowCap) throws SQLException {
        if (rs == null) {
            return SqlResult.empty(List.of());
        }
        List<ColumnHeader> columns = headerColumns(rs);
        List<Object[]> rows = new ArrayList<>();
        while (rs.next()) {
            // 상한 다음 행에서 멈춘다 — 다 모은 뒤 세면 거절할 결과가 먼저 힙을 채운다.
            ResultRowCap.check(rowCap, rows.size() + 1L);
            Object[] row = readRow(rs, columns, false);
            rows.add(row);
        }
        return new SqlResult(columns, rows);
    }
}
