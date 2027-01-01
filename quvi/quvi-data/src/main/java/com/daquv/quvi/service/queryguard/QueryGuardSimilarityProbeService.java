package com.daquv.quvi.service.queryguard;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbTransport;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.exception.agent.AgentExceptions;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService;
import com.daquv.quvi.service.queryguard.gate.similarity.Neighbor;
import com.daquv.quvi.entity.QueryGuardExecutionSource;
import com.daquv.quvi.entity.QueryGuardSqlState;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityService;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityQuery;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityResult;
import com.daquv.quvi.service.sql.ExecutableSql;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteService;
import com.daquv.quvi.util.SqlText;
import com.daquv.quvi.service.sql.Exemption;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.StringJoiner;

/**
 * 운영 UI "유사도 검색"(프로브) 백엔드 — 운영자·연구소가 임의 SQL 을 게이트와 <b>같은 경로</b>로
 * 판정해 보고, 필요하면 캡 걸린 1회 실측까지 하는 read-only 도구.
 *
 * <p><b>왜 게이트를 직접 안 부르나</b>: {@code QueryGuardGateService.evaluate} 는 감사 로그를
 * INSERT 하고 BLOCK 시 blocked pool 에 기록한다 — 운영자가 화면에서 SQL 을 붙여넣어 본 것이 실사용
 * 판정처럼 적재되면 pool 이 오염된다. 그래서 프로브는 {@link SimilarityService#searchTopK} 와 판정 순서만
 * 동일하게 재현하고 <b>부작용은 일으키지 않는다</b>. 판정 규칙(권고 판정 + 접힌 REVIEW 의 최소 건수 확인)은
 * {@link QueryGuardGateService#finalVerdict} 하나를 게이트와 함께 쓴다.</p>
 *
 * <p><b>임계는 판정에 쓰이지 않는다</b> — 차단은 판정측 권고가 정하고, 임계는 화면이 점수를 견줘 보이는
 * 표시값이자 "임계 실험" 슬라이더의 override 대상일 뿐이다(저장하지 않는다). 그래도 조회는 반드시
 * conn-scoped({@code …(conn)} 오버로드)여야 한다 — 무인자(전역) 오버로드를 쓰면 DbSource 별 설정을 둔
 * 배포에서 화면이 그 연결의 설정과 다른 수를 보인다.</p>
 *
 * <p>{@code trialRun} 이 고객 DB 를 실제로 때리는 것은 <b>의도</b>다 — 실행은 1회로 끝나지만
 * 미검증 등록은 그 SQL 이 이후 영구히 게이트 없이 실행되므로, 검증 없는 등록이 1회 실행보다
 * 위험하다. 그 대신 캡을 걸고 부작용을 남기지 않는다.</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "quvi.query-guard.enabled", havingValue = "true")
public class QueryGuardSimilarityProbeService {

    // 게이트가 fail-closed 로 막은 판정의 화면 이름 — Verdict Log 의 배지와 같은 값이다.
    static final String VERDICT_BLOCK_INFRA = "BLOCK_INFRA";

    private final SimilarityService similarityService;
    private final QueryGuardSqlLifecycleService lifecycle;
    private final QueryGuardSettingsResolver settingsResolver;
    private final DbSourceRepository dbConnectionRepository;
    private final SqlExecutor sqlExecutor;
    private final PhysicalSqlGateway physicalSqlGateway;
    /** JDBC 1회 실측의 실행기 — 야간과 같은 캡·watchdog·격리 풀을 쓰기 위해 공유한다. */
    private final QueryGuardExecuteService executeService;
    private final QueryGuardTrialRunRegistry trialRunRegistry;
    private final QueryGuardMeasurementOperator measurementOperator;
    // null 이면 Guard Rule 을 판정하지 않는다 — 게이트와 같은 자리(규칙 저장소 없이 만든 시험 인스턴스)다.
    private QueryGuardRuleService guardRules;

    @Autowired(required = false)
    void setGuardRules(QueryGuardRuleService guardRules) {
        this.guardRules = guardRules;
    }

    /** 실행 중인 실측을 끊는다 — 화면의 "중단"이 부르는 경로. */
    public QueryGuardTrialRunRegistry.CancelResult cancelTrialRun(long dbConnectionId, String runId) {
        return trialRunRegistry.cancel(dbConnectionId, runId);
    }

    /**
     * 게이트와 동일한 판정을 재현한다.
     *
     * @param thresholdOverride null 이면 저장된 차단 기준 사용. 값이 오면 <b>이 호출에만</b> 적용(미저장).
     * @return neighbors(내림차순) + modelVersion + 그 시점 임계 + verdict(권고 판정·verdict3·evidence)
     *         + 최소 건수 충족 여부
     */
    public Map<String, Object> search(long dbConnectionId, String sql, Integer k, Double thresholdOverride) {
        if (sql == null || sql.isBlank()) {
            throw new IllegalArgumentException("sql 은 필수입니다");
        }
        int limit = SimilarityView.clampK(k);
        DbSource conn = dbConnectionRepository.findById(dbConnectionId)
                .orElseThrow(() -> SimilarityView.dbSourceNotFound(dbConnectionId));
        double threshold = thresholdOverride != null
                ? thresholdOverride
                : settingsResolver.similarityBlockThreshold(conn);

        // 게이트처럼 Guard Rule 을 유사도보다 먼저 본다 — 건너뛰면 규칙이 막는 SQL 이 여기서는 PASS 로 보인다.
        Map<String, Object> ruled = ruleVerdict(conn, sql, threshold, thresholdOverride != null);
        if (ruled != null) {
            return ruled;
        }

        SimilarityResult sim = similarityService.searchTopK(
                // 프로브는 보조 신호를 싣지 않는다 — 게이트 경로가 아니라서 plan 수집기가 없다.
                // 신호가 판정에 실제로 쓰이게 되면 여기도 같이 채워야 프로브가 게이트를 재현한다.
                new SimilarityQuery(dbConnectionId, conn.resolveDialect(), sql), limit);

        Neighbor top = sim.top();
        int minSize = settingsResolver.minSafePoolSize(conn);
        long poolSize = lifecycle.countByState(dbConnectionId, QueryGuardSqlState.SAFE);
        boolean mature = minSize <= 0 || poolSize >= minSize;

        // 임계는 판정에 쓰이지 않고 화면 표시용이다.
        String verdict = QueryGuardGateService.finalVerdict(sim, mature);

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("dbConnectionId", dbConnectionId);
        m.put("verdict", verdict);
        m.put("topScore", top != null ? top.score() : null);
        m.put("threshold", threshold);
        m.put("thresholdOverridden", thresholdOverride != null);
        m.put("modelVersion", sim.modelVersion());
        m.put("advisoryVerdict", sim.verdict());
        m.put("verdict3", sim.verdict3());
        m.put("evidence", sim.evidence());
        m.put("safePoolSize", poolSize);
        m.put("minSafePoolSize", minSize);
        m.put("mature", mature);
        m.put("neighbors", SimilarityView.neighbors(sim.neighbors()));
        return m;
    }

    // 게이트가 규칙으로 막을 SQL 이면 그 판정(RULE_BLOCK, 규칙을 못 읽으면 BLOCK_INFRA)을, 아니면 null. 기록은 남기지 않는다.
    private Map<String, Object> ruleVerdict(DbSource conn, String sql, double threshold, boolean thresholdOverridden) {
        if (guardRules == null) {
            return null;
        }
        QueryGuardRuleService.Check ruled;
        String verdict;
        List<String> violations;
        List<String> rulesFired;
        try {
            ruled = guardRules.check(conn, sql);
            if (ruled == null || !ruled.blocks()) {
                return null;
            }
            verdict = QueryGuardSqlLifecycleService.VERDICT_RULE_BLOCK;
            violations = ruled.readable()
                    ? ruled.violations().stream().map(v -> v.message()).toList()
                    : List.of(ruled.message());
            rulesFired = ruled.violations().stream().map(v -> v.rule().name()).toList();
        } catch (Exception e) {
            log.warn("[QueryGuardProbe] Guard Rule 을 읽지 못함 — 게이트는 막는다 connId={}: {}", conn.getId(), e.toString());
            verdict = VERDICT_BLOCK_INFRA;
            violations = List.of();
            rulesFired = List.of();
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("dbConnectionId", conn.getId());
        m.put("verdict", verdict);
        m.put("topScore", null);
        m.put("threshold", threshold);
        m.put("thresholdOverridden", thresholdOverridden);
        m.put("rulesFired", rulesFired);
        m.put("ruleViolations", violations);
        m.put("neighbors", List.of());
        return m;
    }

    /**
     * 1회 실측 — 등록 전 "정말 느린가"를 눈대중이 아니라 측정으로 확인하는 경로.
     * 게이트 근거는 "안전과 멀다"이지 "느리다"가 아니므로, BLOCK 된 SQL 이 실제로는 빠를 수 있다.
     *
     * <p><b>JDBC 는 야간과 같은 격리 실행기로 돈다</b>({@link QueryGuardExecuteService#executeMeasuredOnce}) —
     * 같은 캡({@code setQueryTimeout}) + hard-cap watchdog + Query Guard 전용 풀의 socket read timeout. ⛔ 이
     * 경로를 공용 {@link SqlExecutor} 로 되돌리지 말 것: 그쪽은 고객 NL2SQL 과 <b>같은 풀</b>이고 거기엔
     * 짧은 socket read 상한이 없어, 운영자가 화면에서 누른 한 번이 고객 트래픽용 커넥션을 statement 상한까지 물고 있게 된다
     * (여기는 "느린가"를 확인하러 일부러 무거운 SQL 을 던지는 자리다).</p>
     *
     * <p>BigQuery 도 같은 실행기로 간다 — 캡을 job 상한으로 걸어 실제로 끊는다. 측정 실행을 못 하는 transport
     * (PROXY, {@code DbTransport.Operation.MEASURED_EXECUTION})만 공용 {@link SqlExecutor} 로 간다. 그 경로에서 캡은
     * <b>중단 장치가 아니라 비교 기준</b>이고 실행을 끊는 상한은 gateway 쪽이 건다. 응답의 {@code capEnforced} 가
     * 그 차이를 실어 화면이 끊긴 척하지 않게 한다.</p>
     *
     * <p>캡은 어느 경로든 야간과 같은 값({@code QueryGuardSettingsResolver#executeTimeoutMsFor}, conn-first)이다
     * — 느림 판정 기준이 화면과 야간에서 갈라지지 않도록.</p>
     *
     * <p><b>{@code sqlId} 가 오면 관측을 {@code TRIAL} 로 남긴다</b> — Bench 가 pool 항목(업로드만 되고
     * 실측이 없던 safe SQL 포함)을 실측할 때. 화면엔 preview 만 있으므로 {@code sql} 이 비면 sqlId 로
     * 서버에서 SQL 을 푼다. {@code TRIAL} 은 승격·안전시효·재검증의 근거가 아니므로(그건 {@code NIGHTLY}
     * 뿐) 상태를 바꾸지 않는다. {@code sqlId} 없이 {@code sql} 만 오면(등록 전 임의 SQL 프로브) 휘발한다
     * — 풀 밖 SQL 이라 남길 자리가 없다.</p>
     *
     * <p><b>timeout 도 관측이다</b> — 캡·transport 가 끊어 예외로 끝난 실행까지 포함한다. 상태는 그대로여도
     * 실측은 붙으므로, 실측이 없어 판정측 pool 에 실리지 못하던 BLOCKED 행이 여기서 느린 증거가 된다
     * (야간 재실측을 기다리지 않고 운영자가 만들 수 있는 유일한 경로).</p>
     */
    public Map<String, Object> trialRun(long dbConnectionId, Long sqlId, String sql) {
        return trialRun(dbConnectionId, sqlId, sql, null);
    }

    /**
     * @param runId 화면이 만들어 보내는 취소 토큰. 주면 실행 중 {@code Statement} 를
     *        {@link QueryGuardTrialRunRegistry} 에 걸어 두고, {@code trial-run/cancel} 이 그것을 끊을 수 있게 한다.
     *        <b>블로킹 POST 라 서버가 id 를 먼저 돌려줄 수 없어</b> 토큰은 호출자 소유다.
     */
    public Map<String, Object> trialRun(long dbConnectionId, Long sqlId, String sql, String runId) {
        // Universe 게이트(컨트롤러)는 dbConnectionId 만 잰다 — 다른 DB Source 의 sqlId 를 받으면 그 본문이 이 접속에서
        // 돌고, 이 접속에서 잰 시간이 그 행의 관측으로 남는다.
        if (sqlId != null && !lifecycle.idsOfOtherConnections(dbConnectionId, List.of(sqlId)).isEmpty()) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "다른 DB Source 의 풀 항목입니다: " + sqlId);
        }
        // sqlId 만 온 경우(Bench 가 pool 항목을 실측) 화면은 preview 만 갖고 있으므로 SQL 은 서버에서 푼다.
        String rawSql = (sql != null && !sql.isBlank()) ? sql
                : (sqlId != null ? lifecycle.readSql(sqlId) : null);
        if (rawSql == null || rawSql.isBlank()) {
            throw new IllegalArgumentException("sql 은 필수입니다");
        }
        DbSource conn = dbConnectionRepository.findById(dbConnectionId)
                .orElseThrow(() -> SimilarityView.dbSourceNotFound(dbConnectionId));

        long capMs = settingsResolver.executeTimeoutMsFor(conn);
        String cleanSql = SqlText.stripStatementTerminator(rawSql);
        // 두 실행 경로가 갈리기 전에 관문을 지난다 — 격리 실행기든 공용 실행기든 고객 DB 로 나가는
        // 것은 같다. 통과 못 하면 실측 결과가 아니라 요청 거부다(화면의 "실행 실패"로 접지 않는다).
        // 프로브는 화면에서 누르지만 누른 사람의 권한으로 나가지 않는다 — 같은 pool 을 재는 실행이
        // 창구에 따라 다른 권한으로 돌면, 실측값이 무엇에 대한 값인지가 창구마다 달라진다.
        String operator = measurementOperator.operatorOf(dbConnectionId);
        String noOperator = measurementOperator.rejectionFor(dbConnectionId);
        if (noOperator != null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, noOperator);
        }
        ExecutableSql executable = physicalSqlGateway.unshaped(cleanSql, conn,
                "안전 풀 유사도 프로브 — 재는 것은 실행 시간이고 행은 어디로도 가지 않는다. "
                        + "전개를 태우면 재는 대상 자체가 바뀐다.", operator);

        // 측정 실행을 못 하는 transport 는 공용 실행기로 간다. 그쪽은 캡으로 실행을 끊지 못한다 —
        // 그 사실을 화면까지 실어 보낸다(끊긴 척 금지).
        boolean capEnforced = conn.supports(DbTransport.Operation.MEASURED_EXECUTION);

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("dbConnectionId", dbConnectionId);
        m.put("capMs", capMs);
        m.put("capEnforced", capEnforced);
        // 화면이 "중단" 을 열지 말지 판단하도록 transport 가 끊을 수 있는지를 실어 보낸다.
        boolean cancelSupported = conn.supports(DbTransport.Operation.CANCEL);
        m.put("cancelSupported", cancelSupported);
        m.put("runId", runId);

        ExecResult exec;
        trialRunRegistry.open(dbConnectionId, runId);
        // 훅을 지역변수로 뽑는다 — 인자 자리에 (lambda : null) 삼항을 직접 두면 읽는 사람이 대상 타입을
        // 눈으로 좇아야 한다. 토큰이 없으면 훅도 없다(= 취소 불가 실행).
        SqlExecutor.StatementHook hook =
                runId != null ? running -> trialRunRegistry.bind(dbConnectionId, runId, running) : null;
        try {
            exec = capEnforced
                    ? runIsolated(conn, executable, runId, operator, hook)
                    : runShared(conn, executable, runId, capMs, operator, hook);
        } finally {
            // ⚠️ release 는 취소 사실을 지운다 — 위 두 경로는 반드시 그 전에 wasCancelled 를 읽는다.
            trialRunRegistry.release(dbConnectionId, runId);
        }
        m.put("cancelled", exec.cancelled());

        boolean timedOut = exec.timedOut();
        m.put("elapsedMs", exec.elapsedMs());
        m.put("timedOut", timedOut);
        m.put("error", exec.error());
        m.put("status", exec.cancelled() ? "CANCELLED"
                : (timedOut ? "TIMEOUT" : (exec.error() != null ? "ERROR" : "OK")));

        // pool 항목(sqlId 有)의 실측은 관측으로 남긴다 — timeout 도 사실이라 기록, 에러(구문·권한·객체없음)는
        // 관측이 아니라 제외. source=TRIAL: "운영자가 화면에서 1회 실행"이라 승격·안전시효·재검증에 무관(그건
        // NIGHTLY 만). 목록의 "최근 실측"과 판정측 pool 의 느린 증거를 채운다 — 업로드만 되고 실측 없던 safe
        // 항목도, 실측이 없어 pool 에 실리지 못하던 BLOCKED 항목도 여기서 값을 얻는다.
        //
        // 취소분은 기록하지 않는다: 중간에 끊긴 시간은 그 SQL 이 얼마나 걸리는지 말해 주지 않는다.
        // 소요는 두 실행 경로가 이미 "timeout 이면 캡 이상"으로 맞춰 준다 — 캡 미만인 timeout 을 적으면
        // 지금 임계로 다시 계산한 라벨(isTimeoutByCurrentThreshold)이 자기 timed_out 기록과 모순된다.
        boolean recorded = false;
        if (sqlId != null && !exec.cancelled() && (exec.error() == null || timedOut)) {
            lifecycle.recordExecution(sqlId, QueryGuardExecutionSource.TRIAL, exec.elapsedMs(), timedOut, exec.capped());
            recorded = true;
        }
        m.put("recorded", recorded);
        return m;
    }

    /**
     * 야간과 <b>같은</b> 실행기 — 캡(setQueryTimeout) + hard-cap watchdog + Query Guard 전용 풀.
     * 캡이 실행을 실제로 끊으므로 이 경로에는 "무한정 도는 1회 실측"이 없다.
     *
     * <p>소요는 실행기가 준 값을 그대로 쓴다: timeout 이면 그것이 <b>캡 값</b>이고(wall-clock 이 아니다),
     * 그래야 지금 임계로 다시 계산한 라벨이 자기 timed_out 기록과 어긋나지 않는다.</p>
     */
    private ExecResult runIsolated(DbSource conn, ExecutableSql executable, String runId,
                                   String operatorUserId, SqlExecutor.StatementHook hook) {
        long startNs = System.nanoTime();
        QueryGuardExecuteService.MeasuredRun run;
        try {
            run = executeService.executeMeasuredOnce(conn, executable, operatorUserId, hook);
        } catch (RuntimeException e) {
            // 실행 전 단계의 실패(비활성 연결·풀 생성 불가 등). 화면의 "실행 실패"로 접는다 —
            // 여기서 던지면 Bench 의 일괄 실측이 한 건 때문에 통째로 500 이 된다.
            return new ExecResult(elapsedMs(startNs), false, false, shownFailure(conn, e), false);
        }
        // 취소로 끝났는지는 드라이버 문구가 아니라 우리가 남긴 사실로 가른다 — 이 실행기는
        // stmt.cancel() 을 timeout 으로 분류하므로(SQLSTATE 57014) 이 판정이 반드시 먼저다.
        boolean cancelled = trialRunRegistry.wasCancelled(conn.getId(), runId);
        if (cancelled) {
            return new ExecResult(elapsedMs(startNs), false, false, null, true);
        }
        if (run.rejectedByDb() || run.refused()) {
            // DB 가 문장을 거부한 원문, 또는 실행 주체로 바꾸지 못해 보내지 않은 거절 문장 — 둘 다 사람이 고칠 단서다.
            if (run.rejectedByDb()) {
                log.warn("[QueryGuardProbe] trial-run 실패 connId={}: DB 거부 원문 생략 (chars={})", conn.getId(),
                        run.error() == null ? 0 : run.error().length());
            } else {
                log.warn("[QueryGuardProbe] trial-run 거절 connId={}: {}", conn.getId(), run.error());
            }
            return new ExecResult(elapsedMs(startNs), false, false, run.error(), false);
        }
        if (run.isError()) {
            return new ExecResult(elapsedMs(startNs), false, false, incident(conn, run.error(), null), false);
        }
        return new ExecResult(run.executionTimeMs(), run.timedOut(), run.capped(), null, false);
    }

    /**
     * 측정 실행을 못 하는 transport(PROXY) 경로 — 공용 실행기. 캡은 <b>비교 기준</b>일 뿐이라 실행을 끊는 것은 gateway·job
     * 쪽 상한이고, 그것이 캡보다 길면 이 호출은 그만큼 매달린다({@code capEnforced=false} 로 알린다).
     */
    private ExecResult runShared(DbSource conn, ExecutableSql executable, String runId, long capMs,
                                 String operatorUserId,
                                 SqlExecutor.StatementHook hook) {
        long startNs = System.nanoTime();
        try {
            sqlExecutor.execute(executable, conn, null, operatorUserId, hook,
                    Exemption.because("Query Guard 자신의 측정 — 운영자가 판정의 근거를 만들려고 거는 1회 실측이다. 판정에"
                            + " 걸면 게이트가 제 근거를 만드는 측정을 막는다"));
            long elapsed = elapsedMs(startNs);
            // 완주했지만 캡을 넘겼다 — 끊긴 것은 아니어도 "캡 안에 못 끝난다"는 같은 사실이다. 소요는 실제 시간이다.
            return new ExecResult(elapsed, elapsed >= capMs, false, null, false);
        } catch (RuntimeException e) {
            boolean cancelled = trialRunRegistry.wasCancelled(conn.getId(), runId);
            // 취소가 아닌데 transport 가 끊었다면 그건 실행 실패가 아니라 가장 느린 실측이다.
            // ⛔ 이 갈래 없이 통째로 에러 처리하지 말 것 — 캡 안에 완주한 SQL 만 timeout 으로 기록되고
            // 정말 느려서 끊긴 SQL 은 영영 미측정으로 남는다(느릴수록 증거가 안 남는 역설).
            boolean killedAsSlow = !cancelled && QueryGuardGateService.looksLikeTimeout(e, conn.getDbType());
            return new ExecResult(
                    killedAsSlow ? Math.max(elapsedMs(startNs), capMs) : elapsedMs(startNs),
                    killedAsSlow, killedAsSlow, (cancelled || killedAsSlow) ? null : shownFailure(conn, e), cancelled);
        }
    }

    // 원문을 그대로 보이는 것은 DB(DB Proxy 가 실어 온 것 포함)가 문장을 거부한 사유뿐이고, 사람에게 쓴 거절(비활성 연결·
    // 실행 주체 전환 실패)은 그 문장이다. 연결·풀·DB Proxy 전송·내부 오류의 원문은 내부 주소·드라이버 문구라 정해진 문구와
    // 오류 ID 로 바꾼다.
    private static String shownFailure(DbSource conn, RuntimeException e) {
        if (rejectedByDb(e)) {
            logDbRefusal(conn, e);
            return rootMessage(e);
        }
        if (AgentExceptions.isWrittenForUser(e)) {
            log.warn("[QueryGuardProbe] trial-run 거절 connId={}: {}", conn.getId(), e.getMessage());
            return AgentExceptions.userMessage(e, null);
        }
        return incident(conn, e.getMessage(), e);
    }

    // DB 거부 원문은 문장 조각과 조건 값을 되풀이한다 — 로그에는 원인 type·SQLState·길이만 남기고, 원문은 화면의 오류 칸에만 싣는다.
    private static void logDbRefusal(DbSource conn, Throwable e) {
        SQLException sqlError = null;
        StringJoiner causes = new StringJoiner("<");
        for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
            causes.add(t.getClass().getSimpleName());
            if (sqlError == null && t instanceof SQLException se) {
                sqlError = se;
            }
        }
        log.warn("[QueryGuardProbe] trial-run 실패 connId={}: DB 거부 원문 생략 (chars={}, sqlState={}, causes={})",
                conn.getId(), e.getMessage() == null ? 0 : e.getMessage().length(),
                sqlError == null ? null : sqlError.getSQLState(), causes);
    }

    static boolean rejectedByDb(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof StatementRefusedException
                    || (t instanceof BusinessException be && be.getExceptionMessage() == ExceptionMessage.PROXY_QUERY_FAILED)) {
                return true;
            }
        }
        return false;
    }

    // cause 가 null 이면 실행기가 예외를 사유 문자열로 접어 돌려준 실패다 — 스택은 이미 없고 원문만 남는다.
    private static String incident(DbSource conn, String raw, Throwable cause) {
        String errorId = errorId();
        log.error("[QueryGuardProbe] trial-run 실패 [오류 ID: {}] connId={}: {}", errorId, conn.getId(), raw, cause);
        return incidentWording(errorId);
    }

    private static String errorId() {
        return Optional.ofNullable(AgentExceptions.currentReferenceId()).orElseGet(AgentExceptions::newReferenceId);
    }

    private static String incidentWording(String errorId) {
        return "실측을 실행하지 못했습니다 (오류 ID: " + errorId + ")";
    }

    private static long elapsedMs(long startNs) {
        return (System.nanoTime() - startNs) / 1_000_000L;
    }

    /** 원인 사슬 끝의 메시지 — JdbcTemplate/BusinessException 래핑을 벗겨 DB 가 거부한 사유의 원문을 보인다. */
    static String rootMessage(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null && t.getCause() != t) {
            t = t.getCause();
        }
        return t.getMessage() != null ? t.getMessage() : t.toString();
    }

    /**
     * 한 번의 실행 결과. {@code timedOut} 은 "캡 안에 못 끝났다"이고 {@code cancelled} 는 "우리가
     * 끊었다"라 <b>배타적</b>이다 — 합치면 느림의 증거가 아닌 것이 느림으로 기록된다.
     * {@code error} 는 관측이 아닌 실패에만 채우고 화면에 그대로 나간다 — DB 가 거부한 사유·사람에게 쓴 거절이 아니면 정해진
     * 문구와 오류 ID 다.
     * {@code capped} 는 소요가 캡에 막힌 하한이라는 뜻이다.
     */
    private record ExecResult(long elapsedMs, boolean timedOut, boolean capped, String error, boolean cancelled) {}
}
