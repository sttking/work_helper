package com.daquv.quvi.controller;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.entity.QueryGuardRun;
import com.daquv.quvi.entity.QueryGuardRunStatus;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.queryguard.QueryGuardFailureWording;
import com.daquv.quvi.service.queryguard.QueryGuardRunService;
import com.daquv.quvi.service.queryguard.QueryGuardScheduleService;
import com.daquv.quvi.service.queryguard.QueryGuardSettingsResolver;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.util.PageBounds;
import com.daquv.quvi.util.ProductZone;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.RejectedExecutionException;

/**
 * 야간 Schedule 스케줄 + 실행 이력 + 수동 trigger.
 *
 * <p>스케줄은 application property로 관리(start-time/end-time, KST). 시작 시각에 사이클이 출발하고
 * 종료 시각에 도달하면 PAUSED → 다음 날 같은 run_id로 재개. 창은 {@link QueryGuardSettingsResolver#nightlyWindow()}
 * 가 소유한다 — 화면이 보는 일정은 야간 dispatcher 가 도는 일정과 같아야 한다.</p>
 */
@Slf4j
@RestController
@RequestMapping("/query-guard")
@RequiredArgsConstructor
@ConditionalOnProperty(name = "quvi.query-guard.enabled", havingValue = "true")
public class QueryGuardScheduleController {

    private final QueryGuardRunService scheduleRunService;
    private final QueryGuardScheduleService scheduleService;
    private final UniverseScopeGuard scopeGuard;
    private final QueryGuardSettingsResolver settingsResolver;

    @GetMapping("/schedule")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> getSchedule() {
        Map<String, Object> response = new HashMap<>();
        // 컨트롤러는 quvi.query-guard.enabled=true 일 때만 로드된다 — 그래도 창이 잘못됐으면(형식 오류, 자정을 넘는 창)
        // 야간 cycle 이 서지 않으므로 enabled=false 다. 그때 yml 의 시각을 내면 돌지 않는 일정이 도는 것처럼 보인다.
        Optional<QueryGuardSettingsResolver.NightlyWindow> window = settingsResolver.nightlyWindow();
        response.put("enabled", window.isPresent());
        response.put("startTime", window.map(w -> w.start().toString()).orElse(null));
        response.put("endTime", window.map(w -> w.end().toString()).orElse(null));
        response.put("zone", ProductZone.ID);
        response.put("isRunning", scheduleRunService.isRunning());
        Optional<QueryGuardRun> paused = scheduleRunService.findPausedCycle();
        response.put("isPaused", paused.isPresent());
        response.put("pausedRunId", paused.map(QueryGuardRun::getRunId).orElse(null));
        response.put("currentCycle", scheduleRunService.buildCurrentCycleSummary());
        return ResponseEntity.ok(SuccessResponse.success(response));
    }

    @GetMapping("/schedule/runs/{runId}")
    public ResponseEntity<SuccessResponse<List<Map<String, Object>>>> stepsForRun(@PathVariable String runId) {
        return ResponseEntity.ok(SuccessResponse.success(scheduleRunService.getStepsForRun(runId)));
    }

    /**
     * 사이클(=하루) 단위 이력. Run History 가 여기 선다 — step row 를 그대로 나열하면 자동 사이클의
     * 5단계가 전부 {@code db_connection_id = null} 이라 DbSource 필터를 건 목록이 통째로 빈다.
     */
    @GetMapping("/schedule/cycles")
    public ResponseEntity<SuccessResponse<Page<Map<String, Object>>>> listCycles(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        Pageable pageable = PageBounds.of(page, size);
        return ResponseEntity.ok(SuccessResponse.success(
                scheduleRunService.listCycles(pageable)));
    }

    /** 지난 사이클을 현재 사이클 카드와 같은 모양으로. 없는 runId 면 data=null. */
    @GetMapping("/schedule/cycles/{runId}")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> cycleSummary(@PathVariable String runId) {
        return ResponseEntity.ok(SuccessResponse.success(
                scheduleRunService.buildSummaryForRun(runId)));
    }

    @GetMapping("/schedule/runs/{id}/detail")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> runDetail(@PathVariable Long id) {
        Map<String, Object> detail = scheduleRunService.getRunDetail(id);
        // 자동 사이클의 단계는 db_connection_id 가 비어 배포 전체의 것이다 — DB Source 에 매인 단계만 범위로 잰다.
        // 그 단계의 errorMessage 는 그 DB Source 의 Pool SQL 이 고객 DB 에서 낸 오류 문장이다.
        if (detail.get("run") instanceof QueryGuardRun run && run.getDbConnectionId() != null) {
            scopeGuard.requireConnection(run.getDbConnectionId());
        }
        return ResponseEntity.ok(SuccessResponse.success(detail));
    }

    /**
     * 전체 사이클을 비동기로 트리거(또는 PAUSED 재개). 즉시 run_id 반환, 진행은 queryGuardScheduleExecutor에서.
     * cutoff 없이 끝까지 진행 — 운영자 수동 trigger 용도.
     */
    @PostMapping("/schedule/run-full")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> runFull() {
        String runId = scheduleService.allocateOrResumeCycle();
        // 수동 trigger — globalStart/globalEnd 모두 null 로 cutoff 무시 + conn 윈도우 시작 검사 생략.
        try {
            scheduleService.continueCycleAsync(runId, null, null);
        } catch (RuntimeException e) {
            // cycle row 는 이미 RUNNING 으로 커밋됐는데 진행할 스레드가 없다(executor 는 queueCapacity=0
            // + AbortPolicy). 그대로 두면 이후 모든 cycle 이 "다른 사이클이 진행 중" 거절로 막히므로
            // PAUSED 로 되돌려 재시도·야간 tick 이 같은 run_id 를 이어받게 한다.
            // 거절은 executor 가 다른 cycle 을 붙들고 있다는 뜻이라 기다렸다 다시 누르면 풀린다. 그 밖의 실패만 서버 사건이다.
            if (e instanceof RejectedExecutionException) {
                endCycleKeepingFailure(runId, QueryGuardRunStatus.PAUSED,
                        "dispatch 실패: 앞 cycle 이 아직 진행 중이라 dispatch 거부", e);
                throw new BusinessException(ExceptionMessage.QUERY_GUARD_CYCLE_IN_PROGRESS);
            }
            String errorId = QueryGuardFailureWording.errorId();
            log.error("Query Guard cycle dispatch 실패 [오류 ID: {}] runId={}", errorId, runId, e);
            endCycleKeepingFailure(runId, QueryGuardRunStatus.PAUSED, "dispatch 실패: "
                    + QueryGuardFailureWording.shown(e, QueryGuardFailureWording.DISPATCH_FAILED, errorId), e);
            throw new BusinessException(ExceptionMessage.INTERNAL_ERROR,
                    "Query Guard cycle dispatch 실패: " + e.getMessage(), e);
        }
        Map<String, Object> response = new HashMap<>();
        response.put("runId", runId);
        response.put("status", "RUNNING");
        return ResponseEntity.ok(SuccessResponse.success(response));
    }

    /**
     * 진행 중인 야간 실측(재검증·candidate 승격) 강제 중단. 현재 실행 중인 SQL 을 abort 하고 그 DbSource 의
     * 남은 표본 루프를 멈춘다 — 동기 run-step POST 가 무거운 SQL 에서 오래 hang 할 때의 손잡이다.
     * 이미 남긴 관측·전이는 보존되고, 중단된 단계는 PAUSED 로 닫혀 다음 사이클이 이어받는다.
     *
     * <p>{@code dbConnectionId} 를 빼면 DbSource 를 가리지 않고 지금 도는 실측을 모두 끊는다 — 야간 cycle 은
     * 대상 DbSource 를 차례로 돌아 화면은 지금 어느 것을 재는지 모른다.</p>
     *
     * <p>{@code cancelRequested=false} 는 "(그 DbSource 에) 지금 도는 실측이 없다"이다 — 이중화에서 실행
     * 중인 인스턴스가 아닌 쪽에 요청이 붙어도 같은 답이 나온다(취소 핸들은 인스턴스 로컬).</p>
     */
    @PostMapping("/schedule/run-step/execute/cancel")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> cancelExecute(
            @RequestParam(value = "dbConnectionId", required = false) Long dbConnectionId) {
        AuthContext.requireUniverseAdminAccess();
        if (dbConnectionId != null) {
            scopeGuard.requireConnection(dbConnectionId);
        }
        List<Long> cancelled = scheduleService.cancelExecute(dbConnectionId);
        Map<String, Object> response = new HashMap<>();
        response.put("dbConnectionId", dbConnectionId);
        response.put("cancelRequested", !cancelled.isEmpty());
        response.put("cancelledDbConnectionIds", cancelled);
        return ResponseEntity.ok(SuccessResponse.success(response));
    }

    /**
     * 단일 단계를 동기 실행. 운영자가 revalidate 만, 또는 resync_pool 만 다시 돌릴 때.
     *
     * <p>계약: 화면에서 부르지 않는다 — 같은 가족의 {@code run-full}·{@code run-step/execute/cancel}
     * 과 달리 이건 운영자가 직접 치는 escape hatch 다. web 프록시가 없는 게 정상이므로
     * "호출자 없음"을 죽은 표면으로 오인해 지우지 말 것.
     */
    @PostMapping("/schedule/run-step/{name}")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> runStep(
            @PathVariable("name") String stepName,
            @RequestParam(value = "dbConnectionId", required = false) Long dbConnectionId,
            @RequestParam(value = "runId", required = false) String runId) {
        // 단계는 그 DB Source 의 Pool SQL 을 고객 DB 로 보내고 오류 문장을 돌려준다 — cycle 을 잡기 전에 잰다.
        if (dbConnectionId != null) {
            scopeGuard.requireConnection(dbConnectionId);
        }
        // runId 유무와 상관없이 다른 cycle 이 RUNNING 이면 거절한다 — runId 를 지정한 단계도 같은 고객 DB 를
        // 돌고 있는 cycle 과 동시에 재므로 부하가 겹치고 실측이 오염된다. runId 는 RUNNING 이 아닌 run 을
        // 이어 갈 때만 받는다. 동시 execute 의 NOT EXISTS read-then-write race(중복 execution_result) 에
        // 대한 이차 방어이기도 하다. (isRunning 은 count 기반이라 동시 진입을 완전히 막진 못하고, 이 검사
        // 아래에는 수동 실행을 직렬화하는 것이 없다.)
        if (scheduleRunService.isRunning()) {
            throw new BusinessException(ExceptionMessage.QUERY_GUARD_CYCLE_IN_PROGRESS);
        }
        String useRunId = runId != null ? runId : scheduleRunService.startCycle();
        // self-allocated cycle 은 endCycle 로 반드시 닫는다 — runStep 이 잘못된 step 이름 등으로
        // 예외를 던져도 RUNNING cycle row 가 영구 잔존(이후 모든 cycle 차단)하지 않도록.
        boolean ownCycle = runId == null;
        Map<String, Object> result;
        try {
            result = scheduleService.runStep(useRunId, stepName, dbConnectionId);
        } catch (RuntimeException e) {
            if (ownCycle) {
                String errorId = QueryGuardFailureWording.errorId();
                log.warn("Query Guard 단계 실행 실패 [오류 ID: {}] runId={}", errorId, useRunId, e);
                endCycleKeepingFailure(useRunId, QueryGuardRunStatus.FAILED,
                        QueryGuardFailureWording.shown(e, QueryGuardFailureWording.STEP_FAILED, errorId), e);
            }
            throw e;
        }
        if (ownCycle) {
            QueryGuardRunStatus cycleStatus = result.get("status") == QueryGuardRunStatus.FAILED
                    ? QueryGuardRunStatus.FAILED : QueryGuardRunStatus.SUCCESS;
            scheduleRunService.endCycle(useRunId, cycleStatus, null);
        }
        result.put("runId", useRunId);
        return ResponseEntity.ok(SuccessResponse.success(result));
    }

    // endCycle 도 DB 에 쓴다 — 단계를 넘어뜨린 같은 DB 장애로 정리마저 실패하면 그 예외가 원래 실패를 덮어
    // 호출자·log 에 진짜 원인이 사라진다. 정리 실패는 원래 실패에 붙이고 log 로 남긴다(cycle row 는 RUNNING 으로 남는다).
    private void endCycleKeepingFailure(String runId, QueryGuardRunStatus status, String message,
                                        RuntimeException failure) {
        try {
            scheduleRunService.endCycle(runId, status, message);
        } catch (RuntimeException cleanupFailure) {
            failure.addSuppressed(cleanupFailure);
            log.warn("Query Guard cycle {} 를 {} 로 닫지 못함 — RUNNING 으로 남는다: {}",
                    runId, status, cleanupFailure.getMessage(), cleanupFailure);
        }
    }
}
