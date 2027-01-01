package com.daquv.quvi.service.queryguard.execute;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbTransport;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.sql.BigQueryService;
import com.daquv.quvi.service.sql.ExecutableSql;
import com.daquv.quvi.service.sql.JdbcSubjectSession;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.queryguard.QueryGuardSettingsResolver;
import com.daquv.quvi.util.SqlText;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Connection;
import java.net.SocketTimeoutException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLTimeoutException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Query Guard 의 SQL <b>실행 계측</b> — 관문을 지난 문장을 watchdog + fetch 드레인으로 돌려
 * (timedOut, executionTimeMs) 를 재는 데까지만 관여한다. 결과 적재·pool
 * 전이는 호출자 몫이다.
 *
 * <p>입력이 {@code String} 이 아니라 {@link ExecutableSql} 인 것이 계약이다 — 이 패키지는 그 타입을
 * <b>만들 수 없으므로</b>(생성자 package-private) 호출자가 {@code PhysicalSqlGateway} 를 지나는 것
 * 외에 방법이 없다. ⛔ {@code String} 오버로드를 다시 달지 말 것: 계측이 statement 핸들을 쥐어야
 * 한다는 것과 읽기 전용 판정을 건너뛴다는 것은 별개다.</p>
 *
 * <p>label semantics: 0=정상, 1=timeout. 그 외 SQLException(구문/권한/객체없음)은 실측을 남기지
 * 않는다 — 에러로 끝난 실행은 시간 관측이 아니라서, 정상으로 적히면 safe 근거에 "에러 SQL 은 빠르다"가
 * 섞인다.</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "quvi.query-guard.enabled", havingValue = "true")
public class QueryGuardExecuteService {

    private static final short LABEL_NORMAL = 0;
    private static final short LABEL_TIMEOUT = 1;

    private final QueryGuardExecuteDataSourceFactory executeDataSourceFactory;
    private final DbSourceRepository dbConnectionRepository;
    private final QueryGuardSettingsResolver settingsResolver;
    private final JdbcSubjectSession jdbcSubjectSession;
    private final BigQueryService bigQueryService;

    /**
     * watchdog 강제 중단 cutoff = {@code executeTimeoutMs + 이 버퍼(ms)}. setQueryTimeout(초 해상도) 와
     * 풀의 socket read timeout 이 모두 서버측 CPU 루프(hash join/group-by sort)를 못 끊는 케이스를
     * 위한 최후 안전장치 — 이 시각을 넘기면 별도 스레드에서 {@code stmt.cancel()} + {@code Connection.abort()}
     * 로 물리 강제 종료한다. 정상 timeout 경로보다 약간 뒤에 발화하도록 여유를 둔다.
     */
    @Value("${quvi.query-guard.execute.hard-cap-buffer-ms:5000}")
    private long hardCapBufferMs;

    /** SQL 1건을 워커 스레드에서 실행 — main 스레드는 hardCap 으로 future.get 하다 강제 중단한다. */
    private final ExecutorService queryExecutor =
            Executors.newCachedThreadPool(daemonThreadFactory("query-guard-exec-query"));
    /** {@code Connection.abort(Executor)} 가 teardown 을 흘려보낼 executor (watchdog/cancel 공용). */
    private final ExecutorService abortExecutor =
            Executors.newCachedThreadPool(daemonThreadFactory("query-guard-exec-abort"));
    /**
     * 열려 있는 실측 구간의 cancel 핸들 — dbConnectionId 별 1개. {@link #openScope} 가 넣고 구간이
     * 닫힐 때 지운다. 운영자 취소 요청이 여기서 abort 한다.
     */
    private final ConcurrentMap<Long, CancelState> inFlight = new ConcurrentHashMap<>();

    private static ThreadFactory daemonThreadFactory(String prefix) {
        return new ThreadFactory() {
            private int seq = 0;
            @Override
            public synchronized Thread newThread(Runnable r) {
                Thread t = new Thread(r, prefix + "-" + (seq++));
                t.setDaemon(true);
                return t;
            }
        };
    }

    @PreDestroy
    public void shutdown() {
        queryExecutor.shutdownNow();
        abortExecutor.shutdownNow();
    }

    /**
     * 임의 SQL 1건을 격리 실행기로 <b>측정 실행</b> — 야간 재검증(Step 4)·candidate 재실측(Step 5)·튜닝 검증
     * (Step 6) 공용 primitive. 기존 execute 스테이지와 동일한 setQueryTimeout + hard-cap
     * watchdog + fetch 드레인을 쓰되, {@code sql_pool} 결합 없이 관문을 지난 문장을 받는다(일반화). 결과를
     * persist 하지 않고 측정치만 반환 — pool 전이·관측({@code recordExecution}) 기록은 호출자
     * (pool cycle) 몫. row 단위 fail-open: SQL error(구문/
     * 권한/객체없음)는 {@code error} 로 반환.
     *
     * @param operatorUserId 실측 주체 — 그 DB Source 의 담당자. Execute as subject 를 켠 연결은 이 신원으로
     *                       session 을 바꾼 뒤에만 문장이 나가고, 바꾸지 못하면 {@link MeasuredRun#refused()} 다
     */
    public MeasuredRun executeMeasured(DbSource conn, ExecutableSql executable, String operatorUserId) {
        if (conn == null) {
            return MeasuredRun.error("empty input");
        }
        // 야간 호출자가 넘기는 conn 은 단계 시작에 읽은 것이고, 한 DB Source 의 표본은 한 시간 가까이 돈다 — 그 사이
        // 운영자가 내린 비활성화도, 커밋된 주소·schema·자격 증명 수정도 snapshot 은 모른다. 그래서 항목마다 저장된 행을
        // 다시 읽어 판정하고 실행 경로도 그 행으로 연다(JDBC·BigQuery 공통) — snapshot 으로 열면 수정 뒤 무효화된 경로를
        // 옛 접속 정보로 다시 만든다.
        // ⚠️ 이 호출을 트랜잭션 안으로 끌어들이면 findById 가 1차 캐시의 같은 snapshot 을 돌려준다.
        DbSource stored = dbConnectionRepository.findById(conn.getId()).orElse(null);
        String storedRefusal = storedRefusal(conn.getId(), stored);
        if (storedRefusal != null) {
            return MeasuredRun.refused(storedRefusal);
        }
        // 열려 있는 취소 구간이 있으면 그 핸들에 이번 statement 를 매단다 — 운영자 취소가 도착하면
        // 지금 도는 SQL 이 abort 되고, 구간 소유자(pool cycle)는 다음 항목 진입 전에 멈춘다.
        return run(stored, executable, operatorUserId, inFlight.get(conn.getId()), null);
    }

    // 다음 항목도 같은 이유로 거부되므로 측정 실패가 아니라 refused 로 돌려 호출자가 그 DB Source 를 접게 한다.
    private String storedRefusal(Long dbConnectionId, DbSource stored) {
        if (stored == null) {
            return "DB Source not found: " + dbConnectionId;
        }
        if (!stored.isActive()) {
            // 다른 instance 가 비활성화한 것을 여기서 처음 알 수 있다 — 붙든 실행 경로도 함께 놓는다.
            executeDataSourceFactory.evict(dbConnectionId);
            bigQueryService.evictCache(dbConnectionId);
            return ExceptionMessage.DB_CONNECTION_INACTIVE.getMessage();
        }
        return null;
    }

    /**
     * 운영자 <b>1회 실측</b>(화면의 trial-run)용 측정 실행 — 야간과 <b>같은 캡·같은 watchdog·같은 격리
     * 풀</b>을 쓰되 두 가지가 다르다.
     *
     * <p>(1) DbSource 단위 취소 구간({@link #openScope})에 <b>합류하지 않는다</b>. 합류시키면 같은
     * DbSource 에서 야간 cycle 이 도는 동안 운영자가 실측을 걸었을 때 서로의 취소가 엇갈린다 —
     * 야간 취소가 운영자 실측을 끊고, 반대로 이 실측이 야간이 잡아 둔 current handle 자리를 뺏어 야간
     * 취소가 정작 야간 SQL 을 못 끊는다. (2) 대신 {@code hook} 으로 statement 를 호출자에게 넘겨,
     * 화면의 "중단"이 <b>그 실행만</b> 끊는다.</p>
     *
     * <p>⚠️ 이 경로에서 {@code stmt.cancel()}(운영자 중단)은 드라이버가 SQLSTATE 57014 로 돌려주고
     * 그것은 여기서 <b>timeout 으로 분류된다</b>(느린 SQL 의 cancel 과 구분할 수단이 드라이버에 없다).
     * 호출자는 자기가 남긴 취소 사실을 <b>먼저</b> 보고 판정해야 한다 — 안 그러면 우리가 끊은 실행이
     * "이 SQL 은 느리다"로 기록된다.</p>
     */
    public MeasuredRun executeMeasuredOnce(DbSource conn, ExecutableSql executable, String operatorUserId,
                                           SqlExecutor.StatementHook hook) {
        return run(conn, executable, operatorUserId, null, hook);
    }

    private MeasuredRun run(DbSource conn, ExecutableSql executable, String operatorUserId,
                            CancelState cancelState, SqlExecutor.StatementHook hook) {
        if (conn == null || executable == null) {
            return MeasuredRun.error("empty input");
        }
        String sql = executable.sql();
        if (!conn.supports(DbTransport.Operation.MEASURED_EXECUTION)) {
            return MeasuredRun.error(conn.transport().support(DbTransport.Operation.MEASURED_EXECUTION).reason());
        }
        if (cancelState != null && cancelState.isCancelled()) {
            return MeasuredRun.error("cancelled");
        }
        if (conn.isBigQuery()) {
            return runBigQuery(conn, executable, cancelState, hook);
        }
        var executeDataSource = executeDataSourceFactory.getOrCreate(conn);
        if (executeDataSource == null) {
            return MeasuredRun.error("execute datasource unavailable (dbType=" + conn.getDbType() + ")");
        }
        if (cancelState != null && cancelState.isCancelled()) {
            return MeasuredRun.error("cancelled");
        }
        JdbcTemplate jdbcTemplate = new JdbcTemplate(executeDataSource);
        long timeoutMs = settingsResolver.executeTimeoutMsFor(conn);
        RunResult result;
        try {
            result = runOne(jdbcTemplate, conn, operatorUserId, sql, timeoutMs, cancelState, hook);
        } catch (BusinessException refused) {
            // runOne 안에서 BusinessException 을 던지는 것은 주체 전환(JdbcSubjectSession)뿐이다 — 측정 본문은
            // SQLException 을 RunResult 로 접는다. 문장이 나가지 않았으므로 측정 실패(error)와 섞지 않는다.
            return MeasuredRun.refused(refused.getMessage());
        } catch (Exception e) {
            return MeasuredRun.error(e.getMessage());
        }
        // 운영자 취소가 끊은 실행은 드라이버가 캡과 같은 query-cancel 코드로 돌려줘 timeout 과 구분되지 않는다.
        // 취소 사실이 서 있으면 결과가 무엇이든 우리가 끊은 것이라 관측으로 남기지 않는다(error 로 접어 호출자가 건너뛴다).
        if (cancelState != null && cancelState.isCancelled()) {
            return MeasuredRun.error("cancelled");
        }
        if (result.outcome == null) {
            return result.rejectedByDb ? MeasuredRun.rejected(result.errorMessage) : MeasuredRun.error(result.errorMessage);
        }
        // 라벨은 끊겼는지가 아니라 실행시간과 임계로 정한다 — setQueryTimeout 은 fetch 를 덮지 않고 초 단위로 올림돼,
        // 임계를 넘기고도 hard-cap 전에 끝난 실행은 끊기지 않는다. 비교는 isTimeoutByCurrentThreshold 와 같다.
        // LABEL_TIMEOUT 은 끊긴 실행이라 소요가 캡 값이다(capped). 임계를 넘겨 완주한 실행은 소요가 실제 시간이다.
        boolean capped = result.outcome.label == LABEL_TIMEOUT;
        boolean timedOut = capped || result.outcome.executionTimeMs >= timeoutMs;
        return MeasuredRun.measured(timedOut, capped, result.outcome.executionTimeMs);
    }

    /**
     * BigQuery 의 측정 실행 — 격리 풀 대신 job 이 단위다. job 은 다른 질의와 연결을 나누지 않으므로 JDBC 판이 격리
     * 풀로 막는 "고객 질의와 같은 연결을 물고 있는 일" 이 애초에 없다. 실행 주체 전환은 BigQuery 에 없어
     * 켜진 연결은 문장을 보내지 않고 refused 다.
     */
    private MeasuredRun runBigQuery(DbSource conn, ExecutableSql executable, CancelState cancelState,
                                    SqlExecutor.StatementHook hook) {
        try {
            jdbcSubjectSession.refuseIfEnabled(conn);
        } catch (BusinessException refused) {
            return MeasuredRun.refused(refused.getMessage());
        }
        long timeoutMs = settingsResolver.executeTimeoutMsFor(conn);
        Interruptible[] bound = new Interruptible[1];
        SqlExecutor.StatementHook bind = running -> {
            bound[0] = abortExecutor -> cancelQuietly(running);
            if (cancelState != null) cancelState.setCurrent(bound[0]);
            if (hook != null) hook.bound(running);
        };
        BigQueryService.Measured run;
        try {
            run = bigQueryService.measure(conn, executable, timeoutMs, hardCapBufferMs, bind);
        } catch (Exception e) {
            return MeasuredRun.error(e.getMessage());
        } finally {
            if (cancelState != null) cancelState.clearCurrent(bound[0]);
        }
        if (cancelState != null && cancelState.isCancelled()) {
            return MeasuredRun.error("cancelled");
        }
        if (run.error() != null) {
            return run.rejectedByDb() ? MeasuredRun.rejected(run.error()) : MeasuredRun.error(run.error());
        }
        // BigQuery 는 캡을 넘겨 완주한 job 도 소요를 캡 값으로 적는다 — 끊긴 것과 같이 하한이다.
        return MeasuredRun.measured(run.timedOut(), run.timedOut(), run.elapsedMs());
    }

    private static void cancelQuietly(SqlExecutor.RunningQuery running) {
        try {
            running.cancel();
        } catch (Exception ignore) {
            // 이미 끝난 job 이다 — 취소 플래그는 서 있어 루프는 다음 항목 전에 멈춘다
        }
    }

    /**
     * {@link #executeMeasured} 결과 — 임의 SQL 측정 실행의 timeout 여부 + 소요(ms).
     *
     * <p>{@code refused} 는 실행 주체로 session 을 바꾸지 못했거나 DB Source 가 비활성이 되어(또는 사라져) <b>문장이
     * 나가지 않은</b> 경우다(사유는 {@code error}). 측정 실패와 달리 문장의 성적이 아니라 그 연결의 상태라 다음 항목도 같은 이유로
     * 거부된다 — 호출자는 건너뛰지 말고 멈춘다. {@link #isError()} 도 참이라 사유만 보는 호출자는 종전대로다.
     *
     * <p>{@code capped} 는 {@code executionTimeMs} 가 끝난 시간이 아니라 캡에 막힌 하한이라는 사실이다 —
     * {@code timedOut} 이어도 완주했으면 거짓이다.</p>
     *
     * <p>{@code rejectedByDb} 는 문장이 나갔고 DB 가 그것을 거부했다는 사실이다({@code error} 는 그 원문). 그 밖의 {@code error}
     * (연결을 얻지 못함·실행기 장애)는 원문에 내부 주소·드라이버 문구가 실려 화면에 그대로 내면 안 된다.</p>
     */
    public record MeasuredRun(boolean timedOut, boolean capped, long executionTimeMs, String error, boolean refused,
                              boolean rejectedByDb) {
        public static MeasuredRun measured(boolean timedOut, boolean capped, long executionTimeMs) {
            return new MeasuredRun(timedOut, capped, executionTimeMs, null, false, false);
        }
        public static MeasuredRun error(String msg) { return new MeasuredRun(false, false, 0L, msg, false, false); }
        public static MeasuredRun refused(String msg) { return new MeasuredRun(false, false, 0L, msg, true, false); }
        public static MeasuredRun rejected(String msg) { return new MeasuredRun(false, false, 0L, msg, false, true); }
        public boolean isError() { return error != null; }
    }

    /**
     * 한 DbSource 의 <b>실측 구간</b>을 연다 — 그 구간 동안 {@link #cancelForConnection} 이 잡을 취소 핸들이
     * {@code inFlight} 에 선다. 반드시 try-with-resources 로 닫는다.
     *
     * <p>구간이 SQL 1건이 아니라 루프 전체인 이유: 취소는 "지금 도는 SQL 하나를 끊어라"가 아니라
     * "이 DbSource 에 대한 야간 실측을 그만둬라"다. 핸들을 SQL 수명에 묶으면 취소가 다음 SQL 로 이어지지
     * 않아 100건 표본이 그대로 이어 돈다.</p>
     *
     * <p>같은 DbSource 의 구간이 겹치면(수동 trigger 와 야간 cycle) 나중 것이 핸들 자리를 차지하고, 닫을
     * 때는 자기 것일 때만 지운다 — 취소는 그 시점의 구간에 걸린다.</p>
     */
    public ExecuteScope openScope(long dbConnectionId) {
        CancelState state = new CancelState();
        inFlight.put(dbConnectionId, state);
        return new ExecuteScope(dbConnectionId, state);
    }

    /** 한 DbSource 의 실측 구간. {@link #isCancelled()} 를 항목 진입 전에 보고 루프를 멈춘다. */
    public final class ExecuteScope implements AutoCloseable {
        private final long dbConnectionId;
        private final CancelState state;

        private ExecuteScope(long dbConnectionId, CancelState state) {
            this.dbConnectionId = dbConnectionId;
            this.state = state;
        }

        public boolean isCancelled() {
            return state.isCancelled();
        }

        @Override
        public void close() {
            inFlight.remove(dbConnectionId, state);
        }
    }

    /**
     * 운영자 수동 취소 — 진행 중인 connection 의 실측을 중단한다. 현재 실행 중인 SQL 이 있으면
     * {@code stmt.cancel()} + {@code Connection.abort()} 로 즉시 끊고, 루프는 다음 SQL 진입 전에 멈춘다.
     *
     * <p>⚠️ 인스턴스 로컬 — 이중화에서 요청이 실행 중인 인스턴스가 아닌 쪽에 붙으면 false 다
     * ({@code QueryGuardTrialRunRegistry} 와 같은 한계).</p>
     *
     * @return 그 DbSource 의 실측 구간이 열려 있어 취소 신호를 보냈으면 true, 없으면 false.
     */
    public boolean cancelForConnection(Long dbConnectionId) {
        if (dbConnectionId == null) return false;
        CancelState st = inFlight.get(dbConnectionId);
        if (st == null) return false;
        st.requestCancel(abortExecutor);
        log.info("execute cancel requested dbConnectionId={}", dbConnectionId);
        return true;
    }

    /**
     * 이 인스턴스에 열려 있는 실측 구간을 DbSource 를 가리지 않고 모두 취소한다 — Schedule 탭의 실측 중지.
     *
     * @return 취소 신호를 보낸 DbSource id. 열린 구간이 없으면 빈 목록(인스턴스 로컬이라는 한계는
     *         {@link #cancelForConnection} 과 같다).
     */
    public List<Long> cancelAll() {
        List<Long> cancelled = new ArrayList<>();
        inFlight.forEach((dbConnectionId, st) -> {
            st.requestCancel(abortExecutor);
            cancelled.add(dbConnectionId);
        });
        if (!cancelled.isEmpty()) log.info("execute cancel requested dbConnectionIds={}", cancelled);
        return cancelled;
    }

    private RunResult runOne(JdbcTemplate jdbcTemplate, DbSource dbConn, String operatorUserId, String sql,
                              long timeoutMs, CancelState cancelState, SqlExecutor.StatementHook hook) {
        return jdbcTemplate.execute((ConnectionCallback<RunResult>) jdbcConn -> {
            // 격리 풀이라도 주체 전환은 건너뛰지 않는다 — 풀이 다른 것과 session 신원이 다른 것은 별개다.
            // 전환 거부(BusinessException)는 그대로 올라가 run() 이 refused 로 접는다.
            try {
                return jdbcSubjectSession.run(jdbcConn, dbConn, operatorUserId,
                        () -> measure(jdbcConn, dbConn.getId(), dbConn.getDbType(), sql, timeoutMs, cancelState, hook));
            } catch (SQLException | RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new IllegalStateException("measure 는 SQLException 외의 checked 예외를 던지지 않는다", e);
            }
        });
    }

    /**
     * 단일 SQL을 1회 실행. setQueryTimeout으로 막은 wallclock 측정.
     * JDBC 표준이 초 단위만 받아 실제 cutoff 은 {@code ceil(timeoutMs/1000)} 초 해상도지만,
     * 보존되는 {@code executionTimeMs} 는 ms 정밀이라 dynamic label 비교는 ms 정확.
     *
     * @return {@link RunResult} — 정상/timeout이면 outcome 채움(persist 대상),
     *         그 외 SQLException은 outcome=null + errorMessage 채움 (에러는 시간 관측이 아니라 실측에서 뺀다 + 진단 보전).
     */
    private RunResult measure(Connection jdbcConn, Long connId, DbType dbType, String sql, long timeoutMs,
                              CancelState cancelState, SqlExecutor.StatementHook hook) throws SQLException {
        int timeoutSeconds = QueryGuardSettingsResolver.toSqlSeconds(timeoutMs);
        // 끝의 ; 는 단일 statement JDBC 실행에서 ORA-00911 등을 유발 → 제거 (defense-in-depth).
        String cleanSql = SqlText.stripStatementTerminator(sql);
        Statement stmt = jdbcConn.createStatement();
        // 진행 중인 SQL 핸들을 공개 — watchdog(timeout) 과 운영자 cancel 이 모두 이걸 abort 한다.
        InterruptHandle handle = new InterruptHandle(stmt, jdbcConn);
        if (cancelState != null) cancelState.setCurrent(handle);
        // 호출자 소유 취소 손잡이(운영자 1회 실측). 구간 취소와 배타적이라 둘 중 하나만 걸린다.
        if (hook != null) hook.bound(stmt::cancel);

        // 실제 SQL 실행 + fetch 는 워커 스레드에서 — main 스레드는 hardCap 까지 기다리다 강제 중단한다.
        long hardCapMs = timeoutMs + hardCapBufferMs;
        long startNs = System.nanoTime();
        Future<RunResult> future = queryExecutor.submit(() -> {
            stmt.setQueryTimeout(timeoutSeconds);
            try {
                stmt.execute(cleanSql);
                // fetch 는 측정의 일부 — 실전(SqlExecutor)이 결과를 끝까지 fetch 하므로, Query Guard 도 결과셋을
                // 끝까지 드레인하는 시간을 execution_time_ms 에 포함한다 (Oracle 의 정렬/조인은 첫 fetch 에
                // 몰려 execute() 만으로는 비용이 안 드러남).
                // fetch 가 socket read timeout 에 걸리는 무거운 SQL 은 SQLException 이 전파돼 아래
                // catch 에서 LABEL_TIMEOUT 으로 분류된다 (fetch 가 느린 SQL 의 label 정직성).
                drain(stmt);
                long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
                return RunResult.ok(new ExecutionOutcome(LABEL_NORMAL, elapsedMs));
            } catch (SQLTimeoutException timeoutEx) {
                // timeout path 는 elapsed 가 setQueryTimeout 한계와 같다 — wall-clock 대신 그
                // 한계값을 박아 둠. dynamic label 계산이 "execution_time_ms >= currentTimeoutMs"
                // 인지 비교하는 기준값으로 정직하게 동작한다. (ceil 로 둘림된 초의 ms 환산값)
                return RunResult.ok(new ExecutionOutcome(LABEL_TIMEOUT, (long) timeoutSeconds * 1000L));
            } catch (SQLException e) {
                // setQueryTimeout cancel + fetch 단계 socket read timeout 모두 "이 SQL 은 너무 느리다" 신호 →
                // LABEL_TIMEOUT 으로 기록 (silent drop 시 fetch 가 느린 SQL 이 slow 근거에서 누락됨).
                if (isQueryCancel(e, dbType) || isSocketReadTimeout(e)) {
                    return RunResult.ok(new ExecutionOutcome(LABEL_TIMEOUT,
                            (long) timeoutSeconds * 1000L));
                }
                // DB 거부 원문은 문장 조각·조건 값을 되풀이한다 — 로그에는 SQLState·길이만, 원문은 RunResult 에 실어 호출자에게 돌려준다.
                log.warn("execute skipped (sql error) connId={}: DB 거부 원문 생략 (chars={}, sqlState={}, vendorCode={})",
                        connId, e.getMessage() == null ? 0 : e.getMessage().length(), e.getSQLState(), e.getErrorCode());
                return RunResult.rejected(e.getMessage());
            }
        });

        boolean aborted = false;
        try {
            return future.get(hardCapMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException te) {
            // hardCap 초과 — setQueryTimeout/socket read timeout 이 서버측 CPU 루프를 못 끊은 케이스.
            // 별도 스레드에서 cancel + 물리 abort 로 강제 종료하고 LABEL_TIMEOUT 으로 기록.
            aborted = true;
            log.warn("execute hard-cap exceeded ({}ms) — forcing abort connId={}", hardCapMs, connId);
            handle.abort(abortExecutor);
            future.cancel(true);
            return RunResult.ok(new ExecutionOutcome(LABEL_TIMEOUT,
                    (long) timeoutSeconds * 1000L));
        } catch (InterruptedException ie) {
            aborted = true;
            Thread.currentThread().interrupt();
            handle.abort(abortExecutor);
            future.cancel(true);
            return RunResult.error("execute interrupted");
        } catch (ExecutionException ee) {
            Throwable cause = ee.getCause() != null ? ee.getCause() : ee;
            log.warn("execute worker failed connId={}: {}", connId, cause.getMessage());
            return RunResult.error(cause.getMessage());
        } finally {
            if (cancelState != null) cancelState.clearCurrent(handle);
            // abort 경로는 connection 이 물리 close 되어 stmt 도 teardown — 워커와의 동시 접근을
            // 피하려 명시 close 를 건너뛴다. 정상/에러 경로(워커 종료 후)에서만 close.
            if (!aborted) closeQuietly(stmt);
        }
    }

    private static void closeQuietly(Statement stmt) {
        try {
            stmt.close();
        } catch (Exception ignore) {
            // close 실패는 무시 — connection 반납 시 정리된다
        }
    }

    /**
     * 진행 중인 한 SQL 의 강제 중단 핸들. {@code stmt.cancel()}(graceful) 후 {@code Connection.abort()}
     * (JDBC4 물리 강제 close)로 서버 상태와 무관하게 끊는다. execute 전용 격리 풀이라 connection close
     * 부작용이 고객 워크로드에 무영향(Hikari 가 재생성).
     */
    /** 진행 중인 한 SQL 을 끊는 손잡이 — JDBC 는 {@link InterruptHandle}, BigQuery 는 job 취소다. */
    @FunctionalInterface
    private interface Interruptible {
        void abort(ExecutorService abortExecutor);
    }

    private static final class InterruptHandle implements Interruptible {
        private final Statement stmt;
        private final Connection conn;

        InterruptHandle(Statement stmt, Connection conn) {
            this.stmt = stmt;
            this.conn = conn;
        }

        @Override
        public void abort(ExecutorService abortExecutor) {
            try {
                stmt.cancel();
            } catch (Throwable ignore) {
                // cancel 미지원/실패는 무시 — abort 로 확실히 끊는다
            }
            try {
                conn.abort(abortExecutor);
            } catch (Throwable ignore) {
                // abort 미지원 드라이버는 무시 — 최소한 cancel 은 시도됨
            }
        }
    }

    /**
     * 한 connection 의 execute 취소 상태. {@code cancelled} 플래그는 루프가 다음 SQL 진입 전에 보고,
     * {@code current} 는 지금 실행 중인 SQL 핸들이라 운영자 취소가 즉시 abort 할 수 있게 한다.
     */
    private static final class CancelState {
        private volatile boolean cancelled = false;
        private volatile Interruptible current;

        boolean isCancelled() {
            return cancelled;
        }

        void setCurrent(Interruptible handle) {
            this.current = handle;
        }

        void clearCurrent(Interruptible handle) {
            if (this.current == handle) {
                this.current = null;
            }
        }

        void requestCancel(ExecutorService abortExecutor) {
            this.cancelled = true;
            Interruptible handle = this.current;
            if (handle != null) {
                handle.abort(abortExecutor);
            }
        }
    }

    /**
     * 결과셋을 끝까지 드레인한다(측정용). <b>fetch 가 측정의 일부</b>다 — 실전 실행기가 결과를 끝까지
     * 받으므로 야간 실측도 그 시간을 {@code execution_time_ms} 에 포함해야 같은 것을 잰 것이 된다
     * (Oracle 의 정렬·조인 비용은 첫 fetch 에 몰려 execute() 만으로는 안 드러난다).
     *
     * <p>SQLException 은 삼키지 않고 전파한다 — socket read timeout 이면 호출자가 LABEL_TIMEOUT 으로
     * 분류한다. 여기서 삼키면 "fetch 가 느린 SQL" 이 정상으로 기록된다.</p>
     */
    private void drain(Statement stmt) throws SQLException {
        if (stmt == null) return;
        try (ResultSet rs = stmt.getResultSet()) {
            if (rs == null) return;
            while (rs.next()) {
                // 값은 쓰지 않는다 — 커서를 끝까지 미는 것 자체가 목적이다.
            }
        }
    }

    /**
     * 예외 cause 체인에 {@link SocketTimeoutException} 이 있으면 true — 벤더중립 socket read timeout 감지
     * (Oracle {@code oracle.jdbc.ReadTimeout}, PG/MySQL/MSSQL {@code socketTimeout} 모두 이 예외를 cause 로 둔다).
     */
    private static boolean isSocketReadTimeout(Throwable t) {
        for (Throwable c = t; c != null; c = c.getCause()) {
            if (c instanceof SocketTimeoutException) return true;
            if (c.getCause() == c) break; // self-referential cause 방어
        }
        return false;
    }

    /**
     * PG/Oracle JDBC 드라이버가 setQueryTimeout cancel 을 SQLTimeoutException 대신
     * 일반 SQLException 으로 던지는 케이스를 잡는 안전망.
     * PG: SQLSTATE 57014 (query_canceled). Oracle: vendorCode 1013 (ORA-01013).
     * vendorCode 1013 이 취소인 것은 Oracle 뿐이다 — SQL Server 는 FROM 의 같은 노출 이름 오류, MySQL 은 파일 상태 오류라
     * dialect 없이 읽으면 시작도 안 한 문장이 캡 값의 timeout 으로 남는다.
     */
    static boolean isQueryCancel(SQLException e, DbType dbType) {
        String state = e.getSQLState();
        if ("57014".equals(state)) return true;
        if (dbType == DbType.ORACLE && e.getErrorCode() == 1013) return true;
        return false;
    }

    /**
     * runOne 내부 결과. label 은 persist 되지 않는다(저장 컬럼이 없다) — 호출자가
     * timeouts/executed 카운터를 갱신할 때만 쓴다.
     */
    private static final class ExecutionOutcome {
        final short label;
        final long executionTimeMs;

        ExecutionOutcome(short label, long executionTimeMs) {
            this.label = label;
            this.executionTimeMs = executionTimeMs;
        }
    }

    /** runOne 결과 래퍼 — outcome=null이면 SQLException 경로(persist 안 함, errorMessage로 진단). */
    private static final class RunResult {
        final ExecutionOutcome outcome;
        final String errorMessage;
        final boolean rejectedByDb;

        private RunResult(ExecutionOutcome outcome, String errorMessage, boolean rejectedByDb) {
            this.outcome = outcome;
            this.errorMessage = errorMessage;
            this.rejectedByDb = rejectedByDb;
        }

        static RunResult ok(ExecutionOutcome outcome) {
            return new RunResult(outcome, null, false);
        }

        static RunResult error(String errorMessage) {
            return new RunResult(null, errorMessage, false);
        }

        static RunResult rejected(String errorMessage) {
            return new RunResult(null, errorMessage, true);
        }
    }
}
