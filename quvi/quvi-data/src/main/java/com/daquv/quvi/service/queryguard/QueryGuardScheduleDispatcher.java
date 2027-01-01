package com.daquv.quvi.service.queryguard;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import com.daquv.quvi.service.audit.AuditLogService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.daquv.quvi.entity.QueryGuardRunStatus;
import com.daquv.quvi.util.ProductZone;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Optional;
import java.util.concurrent.RejectedExecutionException;

/**
 * Query Guard Schedule watcher.
 *
 * <p>매분 깨어나서 KST 기준 시간 박스([startTime, endTime)) 안에 있는지 확인하고:</p>
 * <ul>
 *   <li>PAUSED cycle이 있으면 같은 run_id로 재개 (cutoff=endTime)</li>
 *   <li>아니면 그 KST 날짜에 시작한 cycle 이 없을 때 창 안 어느 tick 에서든 새 cycle 시작 (cutoff=endTime)</li>
 *   <li>그 외에는 do nothing — 이미 RUNNING이면 executor가 처리 중이므로 또 큐에 넣지 않는다</li>
 * </ul>
 *
 * <p>설정: {@code quvi.query-guard.enabled}, 그리고 창은 {@link QueryGuardSettingsResolver#nightlyWindow()} 가 소유한다.</p>
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "quvi.query-guard.enabled", havingValue = "true")
public class QueryGuardScheduleDispatcher {

    private static final ZoneId KST = ProductZone.ZONE;

    private final QueryGuardRunService runService;
    private final QueryGuardScheduleService scheduleService;
    private final QueryGuardSafePoolResyncService poolResync;
    private final AuditLogService auditLogService;
    private final QueryGuardSettingsResolver settingsResolver;

    /**
     * stale RUNNING 좀비로 판정할 startedAt 경과 임계(ms). 설정과 야간 창이 모두 기동 시 고정이라
     * 생성 시 한 번 정한다 — {@link #staleRunningThresholdMs(Optional, long, long)} 참고.
     */
    private final long staleRunningThresholdMs;

    private final Clock clock;

    @Autowired
    public QueryGuardScheduleDispatcher(QueryGuardRunService runService,
                                        QueryGuardScheduleService scheduleService,
                                        QueryGuardSafePoolResyncService poolResync,
                                        AuditLogService auditLogService,
                                        QueryGuardSettingsResolver settingsResolver,
                                        @Value("${quvi.query-guard.stale-running-timeout-ms:0}") long staleRunningTimeoutMsProp,
                                        @Value("${quvi.query-guard.stale-running-grace-ms:7200000}") long staleRunningGraceMs) {
        this(runService, scheduleService, poolResync, auditLogService, settingsResolver, staleRunningTimeoutMsProp,
                staleRunningGraceMs, Clock.systemUTC());
    }

    QueryGuardScheduleDispatcher(QueryGuardRunService runService,
                                 QueryGuardScheduleService scheduleService,
                                 QueryGuardSafePoolResyncService poolResync,
                                 AuditLogService auditLogService,
                                 QueryGuardSettingsResolver settingsResolver,
                                 long staleRunningTimeoutMsProp,
                                 long staleRunningGraceMs,
                                 Clock clock) {
        this.runService = runService;
        this.scheduleService = scheduleService;
        this.poolResync = poolResync;
        this.auditLogService = auditLogService;
        this.settingsResolver = settingsResolver;
        this.staleRunningThresholdMs = staleRunningThresholdMs(settingsResolver.nightlyWindow(),
                staleRunningTimeoutMsProp, staleRunningGraceMs);
        this.clock = clock;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void cleanupOrphanedRuns() {
        // ApplicationReadyEvent listener 가 던지면 기동이 실패한다 — 놓친 좀비는 sweepStaleRuns 가 같은 임계로 회수한다.
        try {
            runService.failOrphanedRunningRows(staleRunningThresholdMs);
        } catch (Exception e) {
            log.warn("Query Guard orphaned-run cleanup failed: {}", e.toString());
        }
    }

    /**
     * 런타임 stale RUNNING 정리 sweep. {@link #tick()} 의 시간 윈도우와 무관하게 Query Guard 모듈이 활성인 동안
     * 항상 돈다 — 수동 trigger(run-step) 로 생긴 좀비 RUNNING 도 재시작 없이 풀어야 후속 execute 가
     * 영구 409({@code QUERY_GUARD_CYCLE_IN_PROGRESS}) 로 막히지 않는다.
     */
    @Scheduled(fixedDelayString = "${quvi.query-guard.stale-sweep-interval-ms:300000}")
    public void sweepStaleRuns() {
        try {
            runService.failStaleRunningRows(staleRunningThresholdMs);
        } catch (Exception e) {
            log.warn("Query Guard stale-running sweep failed: {}", e.toString());
        }
    }

    /**
     * 커밋 후 재동기가 실패한 DbSource 의 재시도. 야간 창과 무관하게 돈다 — 실패한 DbSource 는 그 순간부터
     * 판정측 pool 이 stale 이고(등록·승격·강등이 판정에 반영되지 않는다), 다음 야간 resync_pool 까지
     * 기다리면 하루를 stale 로 보낸다.
     */
    @Scheduled(fixedDelayString = "${quvi.query-guard.pool.resync-retry-interval-ms:60000}")
    public void retrySafePoolResync() {
        try {
            poolResync.retryFailedSafePoolResyncs();
        } catch (Exception e) {
            log.warn("Query Guard safe pool resync retry failed: {}", e.toString());
        }
    }

    /**
     * 다른 인스턴스가 바꾼 safe pool 을 따라잡는다. 변경이 없으면 작은 테이블 한 번 읽는 것이 전부다.
     */
    @Scheduled(fixedDelayString = "${quvi.query-guard.pool.generation-poll-interval-ms:5000}")
    public void refreshSafePools() {
        try {
            poolResync.refreshStaleSafePools();
        } catch (Exception e) {
            log.warn("Query Guard safe pool refresh failed: {}", e.toString());
        }
    }

    /**
     * 좀비 판정 임계 — <b>야간 창 길이 + 여유</b>. 창이 [02:00, 06:00) 이면 진행 중인 cycle row 는
     * 4시간 동안 정상적으로 RUNNING 이므로, 그보다 짧은 임계는 <b>정상 사이클을 매일 밤 죽인다</b>
     * (그리고 그 FAILED step 을 보고 다음 밤이 같은 단계를 통째로 재실행한다). 임계가 창에 종속돼야
     * 하는 이유가 이것이라, 값을 손으로 맞추게 두지 않고 창에서 파생시킨다.
     *
     * <p>{@code staleRunningTimeoutMsProp} 이 0 이하(기본)면 파생값을 쓰고, 명시값이 창보다 짧으면 경고 후 파생값으로
     * 올린다. {@code staleRunningGraceMs} 는 창이 끝난 뒤 graceful pause 가 진행 중인 SQL 1건을 기다리는 구간용 여유다.</p>
     *
     * <p>창이 비어 있으면(설정 오류) 0 을 돌려 sweep 을 끈다 — 창을 모르는 채로 마감하는 것보다 좀비가
     * 남는 편이 낫다({@link #tick()} 도 같은 이유로 이미 멈춰 있다).</p>
     */
    private static long staleRunningThresholdMs(Optional<QueryGuardSettingsResolver.NightlyWindow> window,
                                                long staleRunningTimeoutMsProp, long staleRunningGraceMs) {
        long derived = window.map(w -> w.lengthMs() + Math.max(staleRunningGraceMs, 0L)).orElse(0L);
        if (staleRunningTimeoutMsProp <= 0) return derived;
        if (derived > 0 && staleRunningTimeoutMsProp < derived) {
            log.warn("Query Guard stale-running-timeout-ms={} 는 야간 창({}~{})보다 짧아 진행 중인 cycle 을 좀비로 "
                            + "마감한다 — {}ms 로 올려 적용한다",
                    staleRunningTimeoutMsProp, window.get().start(), window.get().end(), derived);
            return derived;
        }
        return staleRunningTimeoutMsProp;
    }

    @Scheduled(cron = "0 * * * * *", zone = ProductZone.ID)
    public void tick() {
        // 창이 비어 있는 이유(설정 오류)는 resolver 가 기동 시 error 로 남겼다 — 매분 되풀이하지 않는다.
        Optional<QueryGuardSettingsResolver.NightlyWindow> window = settingsResolver.nightlyWindow();
        if (window.isEmpty()) return;
        LocalTime startTime = window.get().start();
        LocalTime endTime = window.get().end();

        Optional<LocalDate> cycleDay = cycleDayInWindow(window.get(), clock.instant());
        if (cycleDay.isEmpty()) return;

        // 시작/재개 결정은 단일-행 비관락으로 직렬화한다 — tick 은 매 인스턴스가 매분 발화하므로,
        // 다중 인스턴스에서 그대로 두면 cycle 이 이중 시작된다 — 야간 cycle 은 동시에 하나만 실행된다.
        QueryGuardRunService.ScheduledCycleDecision decision =
                runService.decideScheduledCycle(cycleDay.get());
        switch (decision.action()) {
            case RESUME -> {
                log.info("Query Guard schedule resuming PAUSED cycle runId={}", decision.runId());
                dispatch("resume", decision.runId(), startTime, endTime);
            }
            case START -> {
                log.info("Query Guard schedule starting new cycle runId={} cutoff={}", decision.runId(), endTime);
                dispatch("start", decision.runId(), startTime, endTime);
            }
            case NONE -> { /* 진행 중이거나 윈도우 밖 — 이번 tick 은 아무 것도 하지 않는다 */ }
        }
    }

    /**
     * {@code now} 가 창 [start, end) 안이면 하루 한 번 guard 의 키가 되는 KST 날짜, 밖이면 empty.
     * JVM 기본 zone 이 아니라 KST 로 읽는다 — 창 시각과 cron 이 KST 다.
     */
    static Optional<LocalDate> cycleDayInWindow(QueryGuardSettingsResolver.NightlyWindow window, Instant now) {
        LocalDateTime nowKst = LocalDateTime.ofInstant(now, KST);
        LocalTime time = nowKst.toLocalTime();
        if (time.isBefore(window.start()) || !time.isBefore(window.end())) return Optional.empty();
        return Optional.of(nowKst.toLocalDate());
    }

    /**
     * 야간 cycle 이 도는 것은 사람이 누른 조작이 아니다 — 행위자 자리에 스케줄러가 앉는다. 시작/재개를
     * dispatch 한 번에 한 줄만 남긴다(tick 은 매분 발화하고 그 대부분은 아무것도 안 한다).
     *
     * <p>이 경로는 공통 입구를 지나지 않아 여기서 직접 남긴다.
     */
    private void recordCycle(String phase, String runId, boolean allowed, String reason) {
        auditLogService.recordAs("scheduler", AuditLogService.ACTION_QUERY_GUARD_CYCLE + phase, runId, allowed, reason,
                null);
    }

    /**
     * async dispatch. <b>거부되면 cycle row 를 PAUSED 로 되돌린다</b> — 결정 트랜잭션이 이미 commit 해
     * RUNNING row 를 남겼으므로, 그냥 던지면 진행하는 스레드는 없는데 행만 RUNNING 으로 남아 이후 모든
     * tick 이 {@code countByStatus(RUNNING)>0} 으로 NONE 이 된다(그 밤은 stale sweep 이 풀어줄 때까지
     * 통째로 정지). PAUSED 로 돌려놓으면 다음 tick(1분 뒤)이 같은 run_id 로 재개한다.
     *
     * <p>거부는 실재한다 — executor 는 {@code queueCapacity=0} + AbortPolicy 라 앞 사이클이 아직 끝나지
     * 않았으면 즉시 {@code RejectedExecutionException} 이다.</p>
     */
    void dispatch(String phase, String runId, LocalTime startTime, LocalTime endTime) {
        try {
            scheduleService.continueCycleAsync(runId, startTime, endTime);
        } catch (Exception e) {
            // 거부는 앞 cycle 이 executor 를 붙들고 있다는 뜻이라 다음 tick 이 풀어준다 — 그 밖의 실패만 사건이다.
            // Audit Log 에는 차단 줄로 남긴다 — 허용 줄이면 아무것도 재개되지 않았는데 매분 cycle 이 다시 선 것으로 읽힌다.
            // 거부 사유는 고정 문구다: 예외 메시지는 executor 상태·task 를 담아 매번 달라 화면의 같은 줄 접기가 깨진다.
            String failure;
            if (e instanceof RejectedExecutionException) {
                failure = "dispatch 실패: 앞 cycle 이 아직 진행 중이라 dispatch 거부";
                log.warn("Query Guard cycle dispatch 거부 runId={} — 앞 cycle 진행 중, PAUSED 로 되돌려 다음 tick 에 재개한다",
                        runId);
                recordCycle(phase, runId, false, "앞 cycle 이 아직 진행 중이라 dispatch 거부");
            } else {
                String errorId = QueryGuardFailureWording.errorId();
                failure = "dispatch 실패: " + QueryGuardFailureWording.shown(e, QueryGuardFailureWording.DISPATCH_FAILED, errorId);
                log.error("Query Guard cycle dispatch 실패 [오류 ID: {}] runId={} — PAUSED 로 되돌려 다음 tick 에 재개한다",
                        errorId, runId, e);
                recordCycle(phase, runId, false, failure);
            }
            try {
                runService.endCycle(runId, QueryGuardRunStatus.PAUSED, failure);
            } catch (Exception rollbackFailure) {
                // 여기까지 실패하면 RUNNING 이 남지만, 그건 stale sweep 이 회수한다.
                log.error("Query Guard cycle dispatch 실패 후 PAUSED 마감도 실패 runId={}", runId, rollbackFailure);
            }
            return;
        }
        recordCycle(phase, runId, true, null);
    }
}
