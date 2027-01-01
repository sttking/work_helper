package com.daquv.quvi.service.eval;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunResult;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.repository.EvalRunResultRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.extern.slf4j.Slf4j;

/**
 * run 상태 기계 — 시작, 마감, 취소, 오류와 마감 시 미판정(pending) 확정이 한곳에 있다.
 *
 * <p>마감하는 모든 경로는 pending 을 FAIL 로 확정하고 pass/fail 을 결과 행에서 다시 센다. 다만 {@link #finishRun}
 * 은 제 run 을 마감하는 길이라 어떤 status 든 덮고, {@link #markCancelledIfRunning}·{@link #markError}·
 * {@link #markErrorIfIdle} 은 RUNNING 인 run 만 뒤집는다 — 마감 뒤 구간의 늦은 호출이 끝난 run 을 되돌리지 못하게 한다.
 *
 * <p>트랜잭션 경계는 여기 없다 — {@link EvalRunService} 의 같은 이름 메서드가 연다.
 */
@Slf4j
final class EvalRunLifecycle {

    /**
     * 마감 시 FAIL 로 확정된 미응답 되물음 행의 사유. 기존 사유가 있으면 덮지 않는다. 확정된 행을 다른 FAIL 과 가르는 유일한 표지라
     * 되물음 재개가 이 값으로 덮어도 되는 행을 고른다 — 문구를 바꾸면 지난 run 의 확정 행에는 더 이상 답할 수 없다.
     */
    static final String UNANSWERED_RE_QUESTION_REASON = "되물음 미응답 - 답변 없이 run 이 마감되어 FAIL 로 확정";

    private static final ObjectMapper OBJECT_MAPPER = JsonMappers.DEFAULT;

    private final EvalRunRepository evalRunRepository;
    private final EvalRunResultRepository evalRunResultRepository;
    private final TextStoreService textStoreService;
    private final InstanceIdProvider instanceIdProvider;
    // run 시작·마감 시각을 같은 시계로 잰다.
    private final Clock clock;

    EvalRunLifecycle(EvalRunRepository evalRunRepository, EvalRunResultRepository evalRunResultRepository,
                     TextStoreService textStoreService, InstanceIdProvider instanceIdProvider, Clock clock) {
        this.evalRunRepository = evalRunRepository;
        this.evalRunResultRepository = evalRunResultRepository;
        this.textStoreService = textStoreService;
        this.instanceIdProvider = instanceIdProvider;
        this.clock = clock;
    }

    // effortPreset 은 그 run 이 돈 단계 — 단계 없이 돌면 null. 스냅샷 JSON 이 아니라 행의 칸에 둔다.
    EvalRun startRun(String triggeredBy, Long universeId, Long runVersionId, String label,
                     Integer totalCount, Object evalSettingsSnapshot, String effortPreset) {
        EvalRun run = EvalRun.builder()
                .startedAt(LocalDateTime.now(clock))
                .triggeredBy(triggeredBy)
                .universeId(universeId)
                .versionId(runVersionId)
                .label(label)
                .totalCount(totalCount != null ? totalCount : 0)
                .passCount(0)
                .failCount(0)
                .status(EvalRunStatus.RUNNING)
                .effortPreset(effortPreset)
                .ownerInstance(instanceIdProvider.get())
                .ownerBootId(instanceIdProvider.bootId())
                .build();
        run = evalRunRepository.save(run);

        if (evalSettingsSnapshot != null) {
            try {
                String json = OBJECT_MAPPER.writeValueAsString(evalSettingsSnapshot);
                textStoreService.write(TextStoreEntityType.EVAL_RUN, String.valueOf(run.getId()),
                        EvalRunService.FIELD_EVAL_SETTINGS, json);
            } catch (JsonProcessingException e) {
                log.warn("eval-settings snapshot 직렬화 실패 (runId={}): {}", run.getId(), e.getMessage());
            }
        }
        log.info("eval run 시작 (runId={}, universeId={}, versionId={}, 대상={}건, triggeredBy={})",
                run.getId(), universeId, runVersionId, run.getTotalCount(), triggeredBy);
        return run;
    }

    /** run 이 종료 상태인가 — RUNNING 이 아니면(또는 행이 없으면) 더 이상 pending 을 기다리지 않는다. */
    boolean isFinished(Long runId) {
        if (runId == null) {
            return false;
        }
        return evalRunRepository.findById(runId)
                .map(run -> run.getStatus() != EvalRunStatus.RUNNING)
                .orElse(false);
    }

    /** run 의 pass/fail 을 결과 행에서 다시 센다 — batch 마감 시점의 계산 규칙과 같아야 한다. */
    RunCounts recomputeRunCounts(Long runId) {
        if (runId == null) {
            return new RunCounts(0, 0);
        }
        long passed = evalRunResultRepository.countByRunIdAndOverallPassed(runId, Boolean.TRUE);
        long pending = evalRunResultRepository.countByRunIdAndOverallPassedIsNull(runId);
        long total = evalRunResultRepository.countByRunId(runId);
        long failed = total - passed - pending;
        RunCounts counts = new RunCounts((int) passed, (int) Math.max(0, failed));
        evalRunRepository.updateCounts(runId, counts.passed(), counts.failed());
        return counts;
    }

    record RunCounts(int passed, int failed) {}

    private void logRunClosed(EvalRun run, RunCounts counts) {
        Long elapsedSec = run.getStartedAt() != null && run.getFinishedAt() != null
                ? Duration.between(run.getStartedAt(), run.getFinishedAt()).toSeconds() : null;
        log.info("eval run 마감 (runId={}, status={}, pass={}, fail={}, 대상={}건, 소요={}s)",
                run.getId(), run.getStatus(), counts.passed(), counts.failed(), run.getTotalCount(), elapsedSec);
    }

    /**
     * 끝난 run 에는 미판정(pending) 결과 행을 남기지 않는다 — 잔여 되물음을 FAIL 로 확정한다.
     * 확정한 행 수를 돌려준다.
     *
     * <p>계약: 호출자의 트랜잭션에서 돈다(자체 경계 없음). 3축(result/time/trajectory)은 null 로 둔다 —
     * 축이 실패한 게 아니라 답을 못 받아 측정을 못 한 것이다. 사유는 이미 값이 있으면 덮지 않는다:
     * 먼저 기록된 진단(타임아웃·SQL 오류 등)이 항상 더 구체적이다.
     */
    int confirmPendingAsFailed(Long runId) {
        if (runId == null) {
            return 0;
        }
        List<EvalRunResult> pendingRows = evalRunResultRepository.findByRunIdAndOverallPassedIsNull(runId);
        for (EvalRunResult row : pendingRows) {
            row.setOverallPassed(false);
            if (row.getErrorMessage() == null || row.getErrorMessage().isBlank()) {
                row.setErrorMessage(UNANSWERED_RE_QUESTION_REASON);
            }
        }
        if (!pendingRows.isEmpty()) {
            evalRunResultRepository.saveAll(pendingRows);
        }
        return pendingRows.size();
    }

    /**
     * Run 완료 — 잔여 pending 을 FAIL 로 확정한 뒤 pass/fail 을 결과 행에서 다시 세고 status 를 갱신한다.
     *
     * <p><b>함정</b>: 호출자가 들고 있던 메모리 카운트로 덮지 말 것. 마감 전에 이미 반영된 정정이 마감에서 사라진다.
     *
     * <p>totalCount 는 startRun 이 기록한 시작 시점 대상 수를 어떤 status 로 마감하든 그대로 둔다 —
     * 취소·부분 영속 실패로 판정 못 한 건은 분모에서 빠지지 않고 판정 없음으로 드러나야 한다.
     */
    void finishRun(Long runId, EvalRunStatus status) {
        if (evalRunRepository.close(runId, status != null ? status : EvalRunStatus.COMPLETED,
                LocalDateTime.now(clock)) == 0) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND, "EvalRun not found: " + runId);
        }
        int confirmed = confirmPendingAsFailed(runId);
        if (confirmed > 0) {
            log.info("run 마감 — 미응답 되물음 {}건을 FAIL 로 확정 (runId={})", confirmed, runId);
        }
        RunCounts counts = recomputeRunCounts(runId);
        evalRunRepository.findById(runId).ifPresent(run -> logRunClosed(run, counts));
    }

    /**
     * RUNNING 인 run 을 CANCELLED 로 마감한다. 이미 끝난 run 은 건드리지 않는다.
     *
     * @return 실제로 CANCELLED 로 바꿨으면 true
     */
    boolean markCancelledIfRunning(Long runId) {
        if (runId == null) {
            return false;
        }
        return settleClosed(runId, evalRunRepository.closeIfStatus(
                runId, EvalRunStatus.RUNNING, EvalRunStatus.CANCELLED, LocalDateTime.now(clock)));
    }

    /** Run 의 status 를 ERROR 로 표시한다. */
    void markError(Long runId) {
        // 아직 도는 run 만 ERROR 로 뒤집는다. 이미 마감된 run 까지 받으면 마감 뒤 구간
        // (retention cleanup 등)의 오류 하나가 결과 전건이 저장된 COMPLETED run 을
        // ERROR 로 되돌리고 finishedAt 까지 덮는다. 읽고 저장하면 그 사이 커밋된 마감도 덮으므로 조건부 UPDATE 다.
        settleClosed(runId, evalRunRepository.closeIfStatus(
                runId, EvalRunStatus.RUNNING, EvalRunStatus.ERROR, LocalDateTime.now(clock)));
    }

    /**
     * 마지막 활동이 {@code idleBefore} 보다 이른 RUNNING run 을 ERROR 로 마감한다 — 마감할지는 한 조건부 UPDATE 가 정한다.
     *
     * @return 이 호출이 마감했으면 true
     */
    boolean markErrorIfIdle(Long runId, LocalDateTime idleBefore) {
        return settleClosed(runId, evalRunRepository.closeIfIdle(
                runId, EvalRunStatus.RUNNING, EvalRunStatus.ERROR, LocalDateTime.now(clock), idleBefore));
    }

    private boolean settleClosed(Long runId, int closed) {
        if (closed != 1) {
            return false;
        }
        // 여기도 끝난 run 이다 — pending 을 남기면 미판정 행이 이 마감 경로로 새어나간다.
        confirmPendingAsFailed(runId);
        RunCounts counts = recomputeRunCounts(runId);
        evalRunRepository.findById(runId).ifPresent(run -> logRunClosed(run, counts));
        return true;
    }
}
