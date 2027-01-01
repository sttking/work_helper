package com.daquv.quvi.service.queryguard;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbTransport;
import com.daquv.quvi.entity.QueryGuardRun;
import com.daquv.quvi.entity.QueryGuardRunStatus;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteService;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.ProductZone;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;

/**
 * 야간 Schedule orchestrator (safe SQL pool 재설계).
 *
 * <p>전체 사이클: {@code revalidate → promote_candidate → tune_blocked → resync_pool → purge}.
 * 단계 간 의존성으로 직렬 진행. 종료 시각(end-time) 도달 시 진행 중인 작업 단위(connection 1개)만
 * 마치고 cycle을 PAUSED로 마감 → 다음 사이클 시작 시 같은 run_id로 재개.</p>
 *
 * <p>각 단계는 단일 step row 이며 cutoff 는 단계 경계에서 걸린다.</p>
 *
 * <p>⚠️ <b>cycle 은 동시에 하나만 실행된다</b> — sentinel lock·executor·graceful pause 가 그 전제를
 * 깔고 있으므로 stage 를 늘리거나 병렬화할 때 이 셋을 먼저 본다. 실측 실행은
 * {@link QueryGuardPoolCycleService}가 격리 실행기로 수행한다.</p>
 */
@Slf4j
@Service
@ConditionalOnProperty(name = "quvi.query-guard.enabled", havingValue = "true")
public class QueryGuardScheduleService {

    /**
     * 단계의 이름과 사이클 순서를 정하는 유일한 곳 — {@link #STEP_NAMES} 와 {@link #execute} 가 여기서 파생된다.
     * 이름은 step row 의 step_name 으로 저장되므로 바꾸지 않는다.
     */
    private enum Step {
        REVALIDATE("revalidate"),
        PROMOTE_CANDIDATE("promote_candidate"),
        TUNE_BLOCKED("tune_blocked"),
        RESYNC_POOL("resync_pool"),
        PURGE("purge");

        final String stepName;

        Step(String stepName) {
            this.stepName = stepName;
        }

        static Optional<Step> of(String stepName) {
            return Arrays.stream(values()).filter(s -> s.stepName.equals(stepName)).findFirst();
        }
    }

    public static final List<String> STEP_NAMES =
            Arrays.stream(Step.values()).map(s -> s.stepName).toList();

    private final QueryGuardRunService runService;
    private final QueryGuardExecuteService executeService;
    private final QueryGuardPoolCycleService poolCycleService;
    private final DbSourceRepository dbConnectionRepository;
    private final QueryGuardSettingsResolver settingsResolver;
    private final QueryGuardSqlLifecycleService lifecycle;
    private final QueryGuardLiveCycleRegistry liveCycleRegistry;
    private final Clock clock;

    private final ObjectMapper objectMapper = JsonMappers.DEFAULT;

    @Autowired
    public QueryGuardScheduleService(QueryGuardRunService runService,
                                     QueryGuardExecuteService executeService,
                                     QueryGuardPoolCycleService poolCycleService,
                                     DbSourceRepository dbConnectionRepository,
                                     QueryGuardSettingsResolver settingsResolver,
                                     QueryGuardSqlLifecycleService lifecycle,
                                     QueryGuardLiveCycleRegistry liveCycleRegistry) {
        this(runService, executeService, poolCycleService, dbConnectionRepository, settingsResolver, lifecycle,
                liveCycleRegistry, Clock.systemUTC());
    }

    QueryGuardScheduleService(QueryGuardRunService runService,
                              QueryGuardExecuteService executeService,
                              QueryGuardPoolCycleService poolCycleService,
                              DbSourceRepository dbConnectionRepository,
                              QueryGuardSettingsResolver settingsResolver,
                              QueryGuardSqlLifecycleService lifecycle,
                              QueryGuardLiveCycleRegistry liveCycleRegistry,
                              Clock clock) {
        this.runService = runService;
        this.executeService = executeService;
        this.poolCycleService = poolCycleService;
        this.dbConnectionRepository = dbConnectionRepository;
        this.settingsResolver = settingsResolver;
        this.lifecycle = lifecycle;
        this.liveCycleRegistry = liveCycleRegistry;
        this.clock = clock;
    }

    /**
     * 새 cycle row를 생성하거나 PAUSED cycle을 RUNNING으로 되돌린다.
     * 호출 측에서 반환된 run_id로 {@link #continueCycleAsync(String, LocalTime, LocalTime)}를 호출해야 실제 작업 시작.
     * (Spring @Async self-invocation 회피 — 한 호출에서 두 번 트랜잭션 분리)
     */
    public String allocateOrResumeCycle() {
        // ⛔ RUNNING 검사를 PAUSED 재개 뒤로 내리지 말 것 — PAUSED 와 RUNNING 은 함께 있을 수 있어(수동 단일 단계
        // 실행, 다른 인스턴스 stale sweep) 재개를 먼저 하면 두 cycle 이 같은 고객 DB 를 동시에 친다.
        if (runService.isRunning()) {
            throw new BusinessException(ExceptionMessage.QUERY_GUARD_CYCLE_IN_PROGRESS);
        }
        Optional<QueryGuardRun> paused = runService.findPausedCycle();
        if (paused.isPresent()) {
            String runId = paused.get().getRunId();
            runService.resumeCycle(runId);
            return runId;
        }
        return runService.startCycle();
    }

    /**
     * cycle을 진행하다가 cutoff(KST)에 도달하면 graceful pause.
     * globalEnd=null이면 cutoff 무시하고 끝까지 진행 (수동 trigger 경로).
     */
    @Async("queryGuardScheduleExecutor")
    public void continueCycleAsync(String runId, LocalTime globalStart, LocalTime globalEnd) {
        log.info("Query Guard schedule cycle progress runId={} globalStart={} globalEnd={}", runId, globalStart, globalEnd);
        // 이 run 을 이 프로세스가 붙들고 있다는 사실을 공개 — 시간 기반 stale sweep 이 진행 중인 run 을
        // 좀비로 마감하지 않게 한다(cutoff 없는 수동 trigger 는 창보다 오래 돌 수 있다).
        liveCycleRegistry.enter(runId);
        try {
            runCycle(runId, globalStart, globalEnd);
        } finally {
            liveCycleRegistry.leave(runId);
        }
    }

    private void runCycle(String runId, LocalTime globalStart, LocalTime globalEnd) {
        boolean paused = false;
        boolean failed = false;
        String cycleError = null;

        // 이 조회도 cycle 을 닫는 보호 안에 둔다 — 여기서 던지면 endCycle 에 닿지 못해 cycle row 가 RUNNING 으로
        // 남고, 단계 실패와 똑같이 수동 실행과 다음 tick 을 stale sweep 까지 막는다.
        Set<String> done;
        try {
            done = runService.findFullySucceededSteps(runId);
        } catch (RuntimeException e) {
            String errorId = QueryGuardFailureWording.errorId();
            log.error("Query Guard schedule cycle runId={} could not read finished steps [오류 ID: {}]", runId, errorId, e);
            runService.endCycle(runId, QueryGuardRunStatus.FAILED, shown(e, errorId));
            return;
        }

        for (Step step : Step.values()) {
            if (done.contains(step.stepName)) {
                log.info("step {} already SUCCESS in this cycle, skip", step.stepName);
                continue;
            }
            if (reachedCutoff(globalEnd)) {
                paused = true;
                break;
            }
            try {
                boolean stepPaused = runStepInCycle(runId, step, globalStart, globalEnd);
                if (stepPaused) {
                    paused = true;
                    break;
                }
            } catch (Exception e) {
                failed = true;
                String errorId = QueryGuardFailureWording.errorId();
                cycleError = step.stepName + ": " + shown(e, errorId);
                log.error("Query Guard schedule step {} failed [오류 ID: {}]", step.stepName, errorId, e);
                break;
            }
        }

        QueryGuardRunStatus cycleStatus = paused ? QueryGuardRunStatus.PAUSED
                : (failed ? QueryGuardRunStatus.FAILED : QueryGuardRunStatus.SUCCESS);
        runService.endCycle(runId, cycleStatus, cycleError);
        log.info("Query Guard schedule cycle end runId={} status={}", runId, cycleStatus);
    }

    /**
     * 사이클 안에서 단일 단계를 진행. cutoff에 걸려 PAUSED로 마감되면 true.
     *
     * <p>단계 <b>안에서</b> 창을 넘겨 멈춘 경우 step row 를 SUCCESS 가 아니라 PAUSED 로 닫는다 —
     * SUCCESS 로 닫으면 {@link QueryGuardRunService#findFullySucceededSteps} 가 "이 단계는 끝났다"로
     * 읽어 다음 밤에 남은 표본을 집지 않는다.</p>
     *
     * <p>⛔ {@code startStep} 과 {@code endStep} 사이를 보호 없이 두지 말 것 — 단계 본문이 예외를 던지면
     * (DbSource 목록 조회·purge 의 DB 오류처럼 DbSource 별 fail-open 바깥의 실패) step row 가 <b>영구히 RUNNING
     * 으로 남는다</b>. 그 한 행이 {@code countByStatus(RUNNING)>0} 을 참으로 만들어 운영자의 수동 실행과
     * <b>그 다음 tick 의 cycle 시작까지 전부 거절</b>되고, 푸는 것은 stale sweep 뿐인데 그 임계는 야간 창
     * 파생이라 몇 시간이다. cycle row 를 FAILED 로 닫는 것은 호출자가 하지만 step row 는 여기 말고
     * 닫아 줄 사람이 없다.</p>
     */
    private boolean runStepInCycle(String runId, Step step, LocalTime globalStart, LocalTime globalEnd) {
        Long stepRowId = runService.startStep(runId, step.stepName, null);
        BooleanSupplier cutoff = () -> reachedCutoff(globalEnd);
        StepOutcome outcome;
        try {
            outcome = execute(step, null, cutoff);
        } catch (RuntimeException e) {
            // 행을 닫고 그대로 다시 던진다 — cycle 을 FAILED 로 마감하고 Schedule을 멈추는 판단은
            // 호출자(runCycle) 몫이라 여기서 삼키면 실패한 사이클이 계속 진행된다.
            String errorId = QueryGuardFailureWording.errorId();
            log.error("Query Guard schedule step {} row closed as FAILED [오류 ID: {}] runId={}: {}",
                    step.stepName, errorId, runId, e.toString());
            runService.endStep(stepRowId, QueryGuardRunStatus.FAILED, shown(e, errorId), null);
            throw e;
        }
        runService.endStep(stepRowId,
                outcome.stopped() ? QueryGuardRunStatus.PAUSED : QueryGuardRunStatus.SUCCESS,
                null, outcome.metricsJson());
        return outcome.stopped();
    }

    // switch 에 default 를 두지 말 것 — 단계를 추가하고 여기를 빠뜨리면 컴파일이 깨져야 한다.
    // default 가 있으면 새 단계가 metrics 없는 SUCCESS 로 닫혀 cycle 이 진행된 것처럼 보인다.
    private StepOutcome execute(Step step, Long dbConnectionId, BooleanSupplier cutoff) {
        return switch (step) {
            case REVALIDATE        -> runRevalidate(dbConnectionId, cutoff);
            case PROMOTE_CANDIDATE -> runPromoteCandidate(dbConnectionId, cutoff);
            case TUNE_BLOCKED      -> runTuneBlocked(dbConnectionId);
            case RESYNC_POOL       -> runResyncPool(dbConnectionId);
            case PURGE             -> runPurge();
        };
    }

    /**
     * 한 단계의 결과 — metrics + <b>남긴 채 멈췄는가</b>(창 도달·운영자 취소). {@code stopped=true} 면
     * 그 단계는 완료가 아니라 중단이며, 남은 표본은 다음 사이클이 집는다.
     */
    private record StepOutcome(String metricsJson, boolean stopped) {
        static StepOutcome done(String metricsJson) { return new StepOutcome(metricsJson, false); }
    }

    private boolean reachedCutoff(LocalTime cutoff) {
        // 창 시각은 KST 다 — clock 의 zone(JVM 기본 TZ 일 수 있다)으로 읽으면 UTC JVM 에서 02:00 KST 가 17:00 이라 첫 단계 전에 멈춘다.
        return cutoff != null && !LocalTime.ofInstant(clock.instant(), ProductZone.ZONE).isBefore(cutoff);
    }

    /**
     * 단일 단계 수동 실행 (운영자 trigger). cutoff 무시 — 멈추는 유일한 손잡이는 취소
     * ({@link #cancelExecute})이고, 취소로 끊기면 step 은 SUCCESS 가 아니라 PAUSED 로 닫는다.
     */
    public Map<String, Object> runStep(String runId, String stepName, Long dbConnectionId) {
        Step step = Step.of(stepName).orElseThrow(() -> new BusinessException(ExceptionMessage.INVALID_INPUT,
                "unknown step: " + stepName));
        Long stepRowId = runService.startStep(runId, stepName, dbConnectionId);
        QueryGuardRunStatus status = QueryGuardRunStatus.SUCCESS;
        String error = null;
        String metricsJson = null;
        try {
            StepOutcome outcome = execute(step, dbConnectionId, null);
            metricsJson = outcome.metricsJson();
            if (outcome.stopped()) status = QueryGuardRunStatus.PAUSED;
        } catch (Exception e) {
            status = QueryGuardRunStatus.FAILED;
            String errorId = QueryGuardFailureWording.errorId();
            error = shown(e, errorId);
            log.error("step {} failed runId={} [오류 ID: {}]", stepName, runId, errorId, e);
        }
        runService.endStep(stepRowId, status, error, metricsJson);
        Map<String, Object> response = new HashMap<>();
        response.put("step", stepName);
        response.put("status", status);
        response.put("stepRowId", stepRowId);
        if (error != null) response.put("error", error);
        if (metricsJson != null) response.put("metrics", metricsJson);
        return response;
    }

    /**
     * 진행 중인 실측(재검증·candidate 승격)을 운영자가 중단. 지금 도는 SQL 을 abort 하고, 그 DbSource 의
     * 남은 표본은 다음 항목에 진입하기 전에 멈춘다 — 그 단계는 PAUSED 로 닫혀 다음 사이클이 이어받는다.
     *
     * <p><b>일회성 중단이지 비활성화가 아니다</b> — 야간 창 안에서 취소하면 PAUSED 가 된 cycle 을 다음
     * tick(1분 뒤)이 재개하므로 그 DbSource 의 실측이 다시 시작된다. "이 DbSource 는 당분간 야간에서 빼라"는
     * 취소가 아니라 DbSource 별 Query Guard 설정 {@code enabled}(false)가 하는 일이다.</p>
     *
     * @param dbConnectionId null 이면 DbSource 를 가리지 않고 이 인스턴스에서 도는 실측을 모두 끊는다
     * @return 취소 신호를 보낸 DbSource id. 도는 것이 없으면 빈 목록.
     */
    public List<Long> cancelExecute(Long dbConnectionId) {
        if (dbConnectionId == null) return executeService.cancelAll();
        return executeService.cancelForConnection(dbConnectionId) ? List.of(dbConnectionId) : List.of();
    }

    // ── pool stage 본문 (QueryGuardPoolCycleService 위임) ─────────────────────────────

    /**
     * 재검증: 대상 DbSource 별 safe pool 재실측 → 강등/재검증.
     *
     * <p>{@code cutoff} 는 <b>DbSource 사이가 아니라 항목 사이</b>에서도 확인된다 — DbSource 당 예산이
     * 100건이고 항목마다 실측 timeout(기본 30s)+hard-cap 이 붙어 한 DbSource 만으로도 창을 넘길 수 있다.
     * 창 밖의 실측은 곧 업무시간의 고객 DB 부하다.</p>
     */
    private StepOutcome runRevalidate(Long dbConnectionId, BooleanSupplier cutoff) {
        return runMeasuredStage(dbConnectionId, cutoff, "revalidate", "demoted",
                poolCycleService::revalidateConnection);
    }

    /** candidate 승격: 대상 DbSource 별 candidate 재실측 → safe 승격/blocked 이동. */
    private StepOutcome runPromoteCandidate(Long dbConnectionId, BooleanSupplier cutoff) {
        return runMeasuredStage(dbConnectionId, cutoff, "promote", "promoted",
                poolCycleService::promoteCandidatesForConnection);
    }

    /** 실측 단계 공통 루프 — DbSource 하나의 실패는 그 행에 남기고 다음 DbSource 로 간다. */
    private StepOutcome runMeasuredStage(Long dbConnectionId, BooleanSupplier cutoff, String label, String countKey,
            BiFunction<DbSource, BooleanSupplier, QueryGuardPoolCycleService.StageOutcome> body) {
        List<Map<String, Object>> entries = new ArrayList<>();
        boolean stopped = false;
        for (DbSource conn : executableTargets(dbConnectionId, entries)) {
            if (cutoff != null && cutoff.getAsBoolean()) {
                stopped = true;
                break;
            }
            try {
                QueryGuardPoolCycleService.StageOutcome outcome = body.apply(conn, cutoff);
                entries.add(stageRow(conn, countKey, outcome));
                if (outcome.stopped()) {
                    stopped = true;
                    break;
                }
            } catch (Exception e) {
                String errorId = QueryGuardFailureWording.errorId();
                log.warn("[QueryGuardScheduleService] {} failed dbConnectionId={} [오류 ID: {}]", label, conn.getId(), errorId, e);
                entries.add(row("dbConnectionId", conn.getId(), "error", shown(e, errorId)));
            }
        }
        return new StepOutcome(toJson(entries), stopped);
    }

    /** 튜닝 하네스 — 아직 no-op(튜닝 에이전트·등가 판정 방식 미정). */
    private StepOutcome runTuneBlocked(Long dbConnectionId) {
        List<Map<String, Object>> entries = new ArrayList<>();
        for (DbSource conn : executableTargets(dbConnectionId, entries)) {
            try {
                int attempts = poolCycleService.tuneBlockedForConnection(conn);
                entries.add(row("dbConnectionId", conn.getId(), "tuningAttempts", attempts));
            } catch (Exception e) {
                String errorId = QueryGuardFailureWording.errorId();
                log.warn("[QueryGuardScheduleService] tune_blocked failed dbConnectionId={} [오류 ID: {}]", conn.getId(), errorId, e);
                entries.add(row("dbConnectionId", conn.getId(), "error", shown(e, errorId)));
            }
        }
        return StepOutcome.done(toJson(entries));
    }

    /**
     * 유사도 safe pool 재동기 — 이번 밤의 승격·강등을 판정측에 반영하고, 판정측이 재기동으로 pool 을
     * 잃었다면 여기서 다시 채운다(warmup).
     *
     * <p>학습이 아니다 — 유사도 백엔드는 비파라미터라 학습 단계가 없고, 분포 모델도
     * 은퇴했다. 그래서 종전 이름 {@code retrain} 이 아니라 하는 일 그대로 부른다.</p>
     */
    private StepOutcome runResyncPool(Long dbConnectionId) {
        List<Map<String, Object>> entries = new ArrayList<>();
        for (DbSource conn : resolveTargets(dbConnectionId)) {
            try {
                poolCycleService.resyncSimilarityPool(conn);
                entries.add(row("dbConnectionId", conn.getId(), "poolResynced", true));
            } catch (Exception e) {
                String errorId = QueryGuardFailureWording.errorId();
                log.warn("[QueryGuardScheduleService] pool resync failed dbConnectionId={} [오류 ID: {}]", conn.getId(), errorId, e);
                entries.add(row("dbConnectionId", conn.getId(), "error", shown(e, errorId)));
            }
        }
        return StepOutcome.done(toJson(entries));
    }

    /**
     * 정리 단계: 보존 기간이 지난 판정·실행 관측 삭제. DbSource 별이 아니라 <b>전역 1회</b>다 —
     * 컷오프가 시간 기준이라 DbSource 마다 나눠 돌 이유가 없고, 대상 행도 DbSource 로 좁히지 않는다.
     * 사이클 맨 뒤에 두는 이유: 앞 단계들이 이번 밤에 남긴 관측을 지우지 않도록.
     */
    private StepOutcome runPurge() {
        return StepOutcome.done(toJson(lifecycle.purgeExpiredEvents()));
    }

    // ── target 해석 ─────────────────────────────────────────────────────────────

    /** dbConnectionId=null → cycle target 전체, 값 있으면 그 1개. */
    private List<DbSource> resolveTargets(Long dbConnectionId) {
        return (dbConnectionId != null)
                ? dbConnectionRepository.findById(dbConnectionId).map(List::of).orElseGet(List::of)
                : dbConnectionRepository.findQueryGuardCycleTargets();
    }

    /**
     * 실측 실행 대상만(Query Guard 가 켜졌고 transport 가 측정 실행을 할 수 있는 것). 켜졌지만 transport 가
     * 못 하는(PROXY) DbSource 는 대상에서 빼되 그 사유를 {@code entries} 에 한 행으로 남긴다.
     */
    private List<DbSource> executableTargets(Long dbConnectionId, List<Map<String, Object>> entries) {
        List<DbSource> out = new ArrayList<>();
        for (DbSource conn : resolveTargets(dbConnectionId)) {
            if (!settingsResolver.enabledFor(conn)) continue;
            if (conn.supports(DbTransport.Operation.MEASURED_EXECUTION)) {
                out.add(conn);
            } else {
                // 행 없이 빼면 그 DbSource 만 겨눈 실행도 "할 일 없음"과 같은 빈 결과가 된다
                entries.add(row("dbConnectionId", conn.getId(), "unsupportedReason",
                        conn.transport().support(DbTransport.Operation.MEASURED_EXECUTION).reason()));
            }
        }
        return out;
    }

    private static Map<String, Object> stageRow(DbSource conn, String countKey,
                                                QueryGuardPoolCycleService.StageOutcome outcome) {
        Map<String, Object> m = row("dbConnectionId", conn.getId(), countKey, outcome.count(),
                "measured", outcome.measured(), "skipped", outcome.skipped(), "refused", outcome.refused(),
                "stopped", outcome.stopped());
        if (outcome.haltReason() != null) m.put("haltReason", outcome.haltReason());
        return m;
    }

    private static Map<String, Object> row(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            log.warn("[QueryGuardScheduleService] metricsJson serialize failed: {}", e.toString());
            return "{}";
        }
    }

    // quvi_text_store(QUERY_GUARD_RUN, error_message)에 저장되고 단계 실행 응답의 error 로 나가는 문구 — 원문은 오류 로그에만 남는다.
    private static String shown(Throwable e, String errorId) {
        return QueryGuardFailureWording.shown(e, QueryGuardFailureWording.STEP_FAILED, errorId);
    }
}
