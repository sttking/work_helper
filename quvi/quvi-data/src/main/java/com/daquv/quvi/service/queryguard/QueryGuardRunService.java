package com.daquv.quvi.service.queryguard;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.QueryGuardRun;
import com.daquv.quvi.entity.QueryGuardRunStatus;
import com.daquv.quvi.repository.QueryGuardRunRepository;
import com.daquv.quvi.repository.QueryGuardSchedulerLockRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.instance.InstanceRegistry;
import com.daquv.quvi.service.scheduler.LeaseService;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.ProductZone;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * 야간 Schedule 실행 이력 관리 (Schedule 탭).
 * 사이클 시작·종료, 단계별 시작·종료를 기록.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "quvi.query-guard.enabled", havingValue = "true")
public class QueryGuardRunService {

    // 모두 배포처에 이미 저장된 값이다(step_name 컬럼·text_store 키) — 바꾸면 쌓인 cycle row·오류 문구·metrics 를 못 찾는다.
    private static final String CYCLE_STEP = "cycle";
    private static final String ERROR_MESSAGE_KEY = "error_message";
    private static final String METRICS_JSON_KEY = "metrics_json";
    // quvi_lease 의 울타리 키. 롤링 배포 동안 옛 인스턴스는 quvi_yaja_scheduler_lock 의 행만 잠그므로 그 행을 먼저, 이것을 다음에 잠근다.
    static final String LEASE_KEY = "query-guard";

    private final QueryGuardRunRepository repository;
    private final TextStoreService textStoreService;
    private final QueryGuardSchedulerLockRepository schedulerLockRepository;
    private final InstanceIdProvider instanceIdProvider;
    private final QueryGuardLiveCycleRegistry liveCycleRegistry;
    private final LeaseService leaseService;
    private final InstanceRegistry instanceRegistry;

    /** 스케줄러 tick 결정 결과 — {@link #decideScheduledCycle}. */
    public enum ScheduledAction { NONE, START, RESUME }

    /** {@link #decideScheduledCycle} 반환: 호출자가 락 밖에서 dispatch 할 동작 + runId. */
    public record ScheduledCycleDecision(ScheduledAction action, String runId) {}

    /**
     * 스케줄러 tick 의 cycle 시작/재개 결정을 단일-행 비관락으로 직렬화한다 (다중 인스턴스 cycle
     * 이중 시작 방지: 야간 cycle 은 동시에 하나만 실행된다).
     *
     * <p>락 트랜잭션 안에서 결정과 cycle row 작성/재개까지 마친다 — RUNNING row 가 락과 함께
     * commit 돼야, 다음 tick 에 진입(블록 해제)한 인스턴스가 그 행을 보고 중복 시작을 피한다.
     * 실제 단계 진행(async)은 호출자가 락 밖에서 {@code continueCycleAsync} 로 dispatch 한다.</p>
     *
     * <p>호출자는 tick 이 야간 창 안일 때만 부른다. 신규 시작은 창 안 어느 tick 이든 가능하다 — 시작
     * 분 한 번에 묶으면 그 tick 을 놓친 밤이 통째로 사라진다. 중복 시작은 하루 1 cycle 가드가 막는다.</p>
     *
     * @param todayKst KST 기준 오늘 날짜 (하루 1 cycle 가드)
     */
    @Transactional
    public ScheduledCycleDecision decideScheduledCycle(LocalDate todayKst) {
        schedulerLockRepository.acquire()
                .orElseThrow(() -> new IllegalStateException(
                        "Query Guard scheduler lock row(lock_id=1) missing — changeset v2.1.6 seed 누락"));
        leaseService.fence(LEASE_KEY);

        // ⛔ RUNNING 검사를 PAUSED 재개 뒤로 내리지 말 것 — PAUSED 와 RUNNING 은 함께 있을 수 있다(수동 단일 단계
        // 실행이 PAUSED 를 보지 않고 새 cycle 을 만들고, 다른 인스턴스의 stale sweep 은 소유 process 의 생존을 모르면
        // — 소유 미기록·instance registry 꺼짐 — 나이로 판정해 살아 있는 cycle 을 PAUSED 로 닫는다). 재개를 먼저 하면 두
        // cycle 이 같은 고객 DB 를 동시에 친다.
        if (repository.countByStatus(QueryGuardRunStatus.RUNNING) > 0) {
            return new ScheduledCycleDecision(ScheduledAction.NONE, null);
        }

        Optional<QueryGuardRun> paused =
                repository.findFirstByStepNameAndStatusOrderByStartedAtDesc(CYCLE_STEP, QueryGuardRunStatus.PAUSED);
        if (paused.isPresent()) {
            String runId = paused.get().getRunId();
            resumeCycleLocked(runId);
            return new ScheduledCycleDecision(ScheduledAction.RESUME, runId);
        }

        if (cycleStartedOn(todayKst)) {
            return new ScheduledCycleDecision(ScheduledAction.NONE, null);
        }

        String runId = UUID.randomUUID().toString();
        repository.save(QueryGuardRun.builder()
                .runId(runId)
                .stepName(CYCLE_STEP)
                .startedAt(LocalDateTime.now())
                .status(QueryGuardRunStatus.RUNNING)
                .ownerInstance(instanceIdProvider.get())
                .ownerBootId(instanceIdProvider.bootId())
                .build());
        return new ScheduledCycleDecision(ScheduledAction.START, runId);
    }

    /** 락 트랜잭션 안에서 직접 재개 — 별도 REQUIRES_NEW 로 분리하지 않는다(락과 함께 commit 돼야 함). */
    private void resumeCycleLocked(String runId) {
        QueryGuardRun cycleRow = findCycleRow(repository.findByRunIdOrderByStartedAtAsc(runId));
        if (cycleRow == null) return;
        cycleRow.setStatus(QueryGuardRunStatus.RUNNING);
        cycleRow.setEndedAt(null);
        cycleRow.setOwnerInstance(instanceIdProvider.get());
        cycleRow.setOwnerBootId(instanceIdProvider.bootId());
    }

    /** 같은 KST 날짜에 이미 cycle row 가 만들어졌는지 (창 안 매분 깨어나도 1번만 시작 보장). */
    private boolean cycleStartedOn(LocalDate dayKst) {
        ZoneId serverZone = ZoneId.systemDefault();
        return repository.existsByStepNameAndStartedAtGreaterThanEqualAndStartedAtLessThan(
                CYCLE_STEP, startOfDayOnServerClock(dayKst, serverZone),
                startOfDayOnServerClock(dayKst.plusDays(1), serverZone));
    }

    // started_at 은 JVM 기본 존 벽시계로 적힌다 — KST 날짜 경계를 그 시계로 옮겨야 비-KST JVM 에서 이미 시작한 밤을 놓치지 않는다.
    static LocalDateTime startOfDayOnServerClock(LocalDate dayKst, ZoneId serverZone) {
        return ProductZone.toServerClock(dayKst.atStartOfDay(), serverZone);
    }

    /** 한 사이클의 row 전량 — 화면이 row 마다 {@code metricsJson} 을 읽으므로 text_store 에서 붙여 낸다. */
    public List<Map<String, Object>> getStepsForRun(String runId) {
        List<QueryGuardRun> rows = repository.findByRunIdOrderByStartedAtAsc(runId);
        Map<String, String> metricsById = readMetrics(rows);
        List<Map<String, Object>> result = new ArrayList<>(rows.size());
        for (QueryGuardRun r : rows) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.getId());
            m.put("runId", r.getRunId());
            m.put("stepName", r.getStepName());
            m.put("dbConnectionId", r.getDbConnectionId());
            m.put("startedAt", r.getStartedAt());
            m.put("endedAt", r.getEndedAt());
            m.put("status", r.getStatus());
            m.put("metricsJson", metricsById.get(String.valueOf(r.getId())));
            m.put("ownerInstance", r.getOwnerInstance());
            result.add(m);
        }
        return result;
    }

    private Map<String, String> readMetrics(List<QueryGuardRun> rows) {
        List<String> ids = rows.stream().map(r -> String.valueOf(r.getId())).collect(Collectors.toList());
        return textStoreService.readBatch(TextStoreEntityType.QUERY_GUARD_RUN, ids, METRICS_JSON_KEY);
    }

    public boolean isRunning() {
        return repository.countByStatus(QueryGuardRunStatus.RUNNING) > 0;
    }

    /**
     * 종료 시각에 도달해 중단된(이어서 처리할) cycle row가 있으면 반환.
     * 동일 시점에 PAUSED cycle은 최대 1개만 존재한다고 가정 (executor corePoolSize=1).
     */
    public Optional<QueryGuardRun> findPausedCycle() {
        return repository.findFirstByStepNameAndStatusOrderByStartedAtDesc(CYCLE_STEP, QueryGuardRunStatus.PAUSED);
    }

    /**
     * 해당 cycle 에서 <b>마지막 시도가 SUCCESS 인</b> step 이름 집합 — 재개 시 skip 대상.
     *
     * <p>⛔ "FAILED/PAUSED row 가 하나도 없을 것"으로 판정하지 말 것 — 한 cycle 은 여러 밤에 걸쳐
     * 재개되므로 한 단계에 시도 row 가 여러 개 쌓인다. 창에 걸려 PAUSED 로 닫힌 뒤 다음 밤에 SUCCESS 로
     * 끝낸 단계가 그 규칙에서는 영영 "미완"으로 남아, 그 cycle 이 재개될 때마다 <b>고객 DB 재실측이 통째로
     * 반복된다</b>(재검증·candidate 승격은 DbSource 당 최대 100건 실행이다). 이전 시도의 FAILED/PAUSED 는 뒤이은
     * SUCCESS 가 대체한 사실이고, 이력으로는 row 에 그대로 남는다.</p>
     *
     */
    public Set<String> findFullySucceededSteps(String runId) {
        Map<String, List<QueryGuardRunStatus>> byStep = new HashMap<>();
        for (QueryGuardRun r : repository.findByRunIdOrderByStartedAtAsc(runId)) {
            if (CYCLE_STEP.equals(r.getStepName())) continue;
            byStep.computeIfAbsent(r.getStepName(), k -> new ArrayList<>()).add(r.getStatus());
        }
        Set<String> result = new HashSet<>();
        for (Map.Entry<String, List<QueryGuardRunStatus>> e : byStep.entrySet()) {
            List<QueryGuardRunStatus> statuses = e.getValue();
            // row 는 startedAt 오름차순이라 마지막이 최근 시도다(cycle 은 동시에 하나뿐이라 겹치지 않는다).
            if (statuses.get(statuses.size() - 1) == QueryGuardRunStatus.SUCCESS) result.add(e.getKey());
        }
        return result;
    }

    /**
     * 새 사이클 시작. 사이클 row 1개 + run_id(uuid) 반환.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public String startCycle() {
        String runId = UUID.randomUUID().toString();
        QueryGuardRun cycleRow = QueryGuardRun.builder()
                .runId(runId)
                .stepName(CYCLE_STEP)
                .startedAt(LocalDateTime.now())
                .status(QueryGuardRunStatus.RUNNING)
                .ownerInstance(instanceIdProvider.get())
                .ownerBootId(instanceIdProvider.bootId())
                .build();
        repository.save(cycleRow);
        return runId;
    }

    /**
     * PAUSED 상태인 cycle row를 RUNNING으로 되돌린다(재개). ended_at은 그대로 두지 않고 비움.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void resumeCycle(String runId) {
        QueryGuardRun cycleRow = findCycleRow(repository.findByRunIdOrderByStartedAtAsc(runId));
        if (cycleRow == null) return;
        cycleRow.setStatus(QueryGuardRunStatus.RUNNING);
        cycleRow.setEndedAt(null);
        cycleRow.setOwnerInstance(instanceIdProvider.get());
        cycleRow.setOwnerBootId(instanceIdProvider.bootId());
        repository.save(cycleRow);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Long startStep(String runId, String stepName, Long dbConnectionId) {
        QueryGuardRun row = QueryGuardRun.builder()
                .runId(runId)
                .stepName(stepName)
                .dbConnectionId(dbConnectionId)
                .startedAt(LocalDateTime.now())
                .status(QueryGuardRunStatus.RUNNING)
                .ownerInstance(instanceIdProvider.get())
                .ownerBootId(instanceIdProvider.bootId())
                .build();
        return repository.save(row).getId();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void endStep(Long stepRowId, QueryGuardRunStatus status, String errorMessage, String metricsJson) {
        repository.findById(stepRowId).ifPresent(row -> {
            row.setEndedAt(LocalDateTime.now());
            row.setStatus(status);
            repository.save(row);
            if (errorMessage != null) {
                textStoreService.write(TextStoreEntityType.QUERY_GUARD_RUN, String.valueOf(row.getId()), ERROR_MESSAGE_KEY, errorMessage);
            }
            if (metricsJson != null) {
                textStoreService.write(TextStoreEntityType.QUERY_GUARD_RUN, String.valueOf(row.getId()), METRICS_JSON_KEY, metricsJson);
            }
        });
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void endCycle(String runId, QueryGuardRunStatus status, String errorMessage) {
        QueryGuardRun cycleRow = findCycleRow(repository.findByRunIdOrderByStartedAtAsc(runId));
        if (cycleRow == null) return;
        cycleRow.setEndedAt(LocalDateTime.now());
        cycleRow.setStatus(status);
        repository.save(cycleRow);
        if (errorMessage != null) {
            textStoreService.write(TextStoreEntityType.QUERY_GUARD_RUN, String.valueOf(cycleRow.getId()), ERROR_MESSAGE_KEY, errorMessage);
        }
    }

    /**
     * 기동 시 좀비 RUNNING row 정리 — 단, <b>내 인스턴스(또는 legacy NULL owner)의 RUNNING 이면서 임계보다 오래된 것만</b>
     * 마감한다. 다중 인스턴스에서 무차별 전역 마감은 인스턴스 B 기동이
     * 인스턴스 A 의 live RUNNING cycle 을 stomp 하므로, 소유자 쌍(instance id 가 나이고 boot id 가 이 process 가 아님)으로 가린다. 진짜 죽은
     * 타 인스턴스의 좀비는 시간 기반 {@link #failStaleRunningRows} 가 백스톱으로 회수한다.
     *
     * <p>instance id 가 재기동마다 같지 않으면(failover 겹침에서 standby 가 active 의 id 를 복사, hostname 폴백을 두 프로세스가
     * 공유) 소유만으로는 남의 살아 있는 cycle 을 내 것으로 본다 — 그래서 그 boot 가 살아 있으면({@link InstanceRegistry#isLive})
     * 나이와 무관하게 건너뛴다. 막 기동해 생존 기록이 아직 늦지 않은 내 옛 boot 의 row 는 런타임 sweep 이 나중에 거둔다.</p>
     *
     * @param thresholdMs 런타임 sweep 과 같은 임계 — 생존을 모르는 row(소유 boot 미기록·registry 꺼짐)의 백스톱이다.
     *                    0 이하(임계를 모름)면 아무것도 마감하지 않는다
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void failOrphanedRunningRows(long thresholdMs) {
        // 임계 0 을 "모든 RUNNING 이 stale" 로 읽으면 나이 백스톱이 사라져 hostname 폴백을 공유한 다른 프로세스의
        // 살아 있는 cycle 까지 마감한다 — 런타임 sweep 과 같이 꺼 둔다.
        if (thresholdMs <= 0) return;
        String me = instanceIdProvider.get();
        String myBoot = instanceIdProvider.bootId();
        LocalDateTime cutoff = LocalDateTime.now().minusNanos(thresholdMs * 1_000_000L);
        // ⛔ 생존 검사를 빼고 나이만 보지 말 것 — 재개된 cycle 의 startedAt 함정은 failStaleRunningRows 와 같다.
        Map<List<String>, Boolean> ownerLive = new HashMap<>();
        Predicate<QueryGuardRun> mineOrLegacy = r -> r.getOwnerInstance() == null
                || (me.equals(r.getOwnerInstance())
                        && (r.getOwnerBootId() == null || !r.getOwnerBootId().equals(myBoot)));
        Predicate<QueryGuardRun> reachable = r -> mineOrLegacy.test(r)
                && !ownedByAnotherLiveProcess(r, me, myBoot, ownerLive);
        List<QueryGuardRun> mine = repository.findByStatus(QueryGuardRunStatus.RUNNING).stream()
                .filter(mineOrLegacy)
                .filter(r -> r.getStartedAt() != null && r.getStartedAt().isBefore(cutoff))
                .filter(r -> !liveCycleRegistry.isLive(r.getRunId()))
                .filter(r -> !ownedByAnotherLiveProcess(r, me, myBoot, ownerLive))
                .collect(Collectors.toList());
        // cycle row 는 failStaleRunningRows 와 같은 이유로 PAUSED — FAILED 면 다음 tick 이 재개하지 못하고 새 cycle 이
        // 처음부터 서서, 이미 끝낸 단계의 고객 DB 실측을 반복한다.
        int[] closed = closeUnchanged(mine, cutoff, LocalDateTime.now(), reachable);
        if (closed[0] + closed[1] == 0) return;
        log.warn("cleaned up {} orphaned RUNNING Query Guard run rows owned by this instance({}) on startup — cycle {}건 PAUSED(재개 대상), step {}건 FAILED",
                closed[0] + closed[1], me, closed[0], closed[1]);
    }

    /**
     * 런타임 stale RUNNING 정리 — {@code startedAt} 이 임계({@code thresholdMs}) 보다 오래된 RUNNING row 를
     * 마감. {@link #failOrphanedRunningRows} 가 앱 재시작 시에만 도는 것과 달리, 이 메서드는
     * 스케줄러가 주기적으로 호출해 재시작 없이도 좀비 RUNNING(예: execute hang 잔재)을 풀어
     * 후속 run 이 영구 거절되는 것을 막는다.
     *
     * <p><b>cycle row 는 FAILED 가 아니라 PAUSED 로 마감한다</b> — 좀비 cycle 을 FAILED 로 닫으면
     * 그 밤은 통째로 끝난다(같은 KST 날짜에 이미 cycle 이 시작됐으므로 새 cycle 이 서지 않는다).
     * PAUSED 는 다음 tick 이 같은 run_id 로 재개하므로 남은 창을 쓴다. step row 는 그대로 FAILED —
     * 그 작업 단위는 실제로 죽었고, 재개 시 {@link #findFullySucceededSteps} 가 다시 집는다.</p>
     *
     * <p><b>이 프로세스가 지금 붙들고 있는 run 은 임계와 무관하게 건너뛴다</b>({@link QueryGuardLiveCycleRegistry}).
     * 임계만으로는 cutoff 없는 수동 {@code run-full} 이 창보다 오래 도는 정상 상태와 좀비가 구분되지
     * 않는다. ⛔ 임계를 야간 창(end-start)보다 짧게 잡지 말 것 — 그러면 매일 밤 진행 중인 cycle 이
     * 좀비로 마감되고, 그 FAILED step 을 보고 다음 밤이 같은 단계를 통째로 다시 실행한다(고객 DB
     * 재실측 중복). 임계 파생은 {@code QueryGuardScheduleDispatcher} 가 소유한다.</p>
     *
     * <p><b>살아 있는 다른 process 가 소유한 row 도 나이와 무관하게 건너뛴다</b>({@link InstanceRegistry#isLive}) —
     * 그 row 의 좀비 판정은 소유 process 자신의 sweep 몫이다.</p>
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void failStaleRunningRows(long thresholdMs) {
        if (thresholdMs <= 0) return;
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime cutoff = now.minusNanos(thresholdMs * 1_000_000L);
        // ⛔ 다른 process 의 row 를 startedAt 나이로만 판정하지 말 것 — 재개된 cycle row 는 처음 시작한 밤의 startedAt
        // 을 그대로 지녀 재개하는 순간부터 임계를 넘긴다. 나이로 닫으면 진행 중인 cycle 이 PAUSED 가 되고, 단계 사이
        // RUNNING row 가 없는 틈에 다른 process 가 같은 run 을 재개해 두 cycle 이 같은 고객 DB 를 동시에 친다.
        String me = instanceIdProvider.get();
        String myBoot = instanceIdProvider.bootId();
        Map<List<String>, Boolean> ownerLive = new HashMap<>();
        List<QueryGuardRun> stale = repository.findByStatus(QueryGuardRunStatus.RUNNING).stream()
                .filter(r -> r.getStartedAt() != null && r.getStartedAt().isBefore(cutoff))
                .filter(r -> !liveCycleRegistry.isLive(r.getRunId()))
                .filter(r -> !ownedByAnotherLiveProcess(r, me, myBoot, ownerLive))
                .collect(Collectors.toList());
        int[] closed = closeUnchanged(stale, cutoff, now, r -> !ownedByAnotherLiveProcess(r, me, myBoot, ownerLive));
        if (closed[0] + closed[1] == 0) return;
        log.warn("cleaned up {} stale RUNNING Query Guard run rows (older than {}ms) — cycle {}건 PAUSED(재개 대상), step {}건 FAILED",
                closed[0] + closed[1], thresholdMs, closed[0], closed[1]);
    }

    /** 닫은 수 — {@code [PAUSED 로 닫은 cycle row, FAILED 로 닫은 step row]}. */
    // 읽은 목록은 후보일 뿐이고 닫을지는 row 마다 한 문장이 정한다 — 아직 RUNNING 이고, 읽은 소유 쌍 그대로이고, 임계보다
    // 오래됐을 때만 닫는다. ⛔ 엔티티를 고쳐 saveAll 로 되돌려 쓰지 말 것 — 읽은 뒤 다른 process 가 그 cycle 을 재개해
    // 커밋했으면 조건 없는 쓰기가 그 재개를 죽은 소유 쌍의 PAUSED 로 덮고, 다음 tick 이 같은 run 을 한 번 더 재개해 두
    // cycle 이 같은 고객 DB 를 동시에 친다.
    //
    // 재개된 cycle row 는 첫 밤의 startedAt 을 지녀 단계 row 보다 먼저 임계를 넘긴다. cycle 을 PAUSED 로 닫을 때 그 run 의
    // 아직 어린 RUNNING 단계 row 도 함께 FAILED 로 닫는다 — 남기면 스케줄러가 그 RUNNING row 를 진행 중으로 읽어 다음 tick 이
    // run 을 재개하지 못한다. 단계 row 는 나이를 보지 않고 {@code stageReachable}(소유 판정)과 닫을 때의 소유 쌍·RUNNING 조건으로만 가린다.
    private int[] closeUnchanged(List<QueryGuardRun> candidates, LocalDateTime cutoff, LocalDateTime now,
                                 Predicate<QueryGuardRun> stageReachable) {
        int[] closed = new int[2];
        for (QueryGuardRun row : candidates) {
            boolean isCycleRow = CYCLE_STEP.equals(row.getStepName());
            QueryGuardRunStatus to = isCycleRow ? QueryGuardRunStatus.PAUSED : QueryGuardRunStatus.FAILED;
            if (repository.closeIfUnchanged(row, QueryGuardRunStatus.RUNNING, to, now, cutoff) == 0) continue;
            closed[isCycleRow ? 0 : 1]++;
            if (isCycleRow) closed[1] += failRunningStagesOf(row.getRunId(), now, stageReachable);
        }
        return closed;
    }

    private int failRunningStagesOf(String runId, LocalDateTime now, Predicate<QueryGuardRun> stageReachable) {
        int failed = 0;
        for (QueryGuardRun stage : repository.findByRunIdOrderByStartedAtAsc(runId)) {
            if (CYCLE_STEP.equals(stage.getStepName())
                    || stage.getStatus() != QueryGuardRunStatus.RUNNING
                    || !stageReachable.test(stage)) continue;
            if (repository.closeIfUnchanged(stage, QueryGuardRunStatus.RUNNING,
                    QueryGuardRunStatus.FAILED, now, now) == 1) failed++;
        }
        return failed;
    }

    // 소유 미기록(legacy) row 와 이 process 의 row 는 false — 나이와 live cycle registry 로 판정한다.
    private boolean ownedByAnotherLiveProcess(QueryGuardRun r, String me, String myBoot,
                                              Map<List<String>, Boolean> ownerLive) {
        String owner = r.getOwnerInstance();
        String boot = r.getOwnerBootId();
        if (owner == null || boot == null) return false;
        if (owner.equals(me) && boot.equals(myBoot)) return false;
        return ownerLive.computeIfAbsent(List.of(owner, boot), k -> instanceRegistry.isLive(owner, boot));
    }

    public Map<String, Object> getRunDetail(Long id) {
        QueryGuardRun r = repository.findById(id).orElse(null);
        Map<String, Object> response = new HashMap<>();
        response.put("run", r);
        if (r != null) {
            response.put("errorMessage", textStoreService.read(TextStoreEntityType.QUERY_GUARD_RUN, String.valueOf(id), ERROR_MESSAGE_KEY));
            response.put("metricsJson", textStoreService.read(TextStoreEntityType.QUERY_GUARD_RUN, String.valueOf(id), METRICS_JSON_KEY));
        }
        return response;
    }

    // PENDING은 step 진행 상태 표시용 sentinel — 실제 row status가 아닌 UI projection 값.
    private static final String UI_STATUS_PENDING = "PENDING";

    /**
     * 기록된 단계는 모두 끝났지만 <b>6단계를 다 돌지는 않은</b> run. cycle row 가 없어 status 를
     * 단계 기록에서 판정할 때만 나온다 — 이 자리에 SUCCESS 를 쓰면 metadata 만 남은 run 이
     * "성공한 사이클"로 둔갑한다.
     */
    private static final String UI_STATUS_PARTIAL = "PARTIAL";

    /**
     * 우선순위: RUNNING cycle > PAUSED cycle > 가장 최근 cycle. 셋 다 없으면 null.
     *
     */
    public Map<String, Object> buildCurrentCycleSummary() {
        return repository.findFirstByStepNameAndStatusOrderByStartedAtDesc(CYCLE_STEP, QueryGuardRunStatus.RUNNING)
                .or(() -> repository.findFirstByStepNameAndStatusOrderByStartedAtDesc(CYCLE_STEP, QueryGuardRunStatus.PAUSED))
                .or(() -> repository.findFirstByStepNameOrderByStartedAtDesc(CYCLE_STEP))
                .map(cycleRow -> buildSummaryForRun(cycleRow.getRunId()))
                .orElse(null);
    }

    /** 지난 사이클을 같은 카드에 띄우기 위한 요약 — 현재 사이클과 동일한 shape. row 가 없는 runId 면 null. */
    public Map<String, Object> buildSummaryForRun(String runId) {
        List<QueryGuardRun> rows = repository.findByRunIdOrderByStartedAtAsc(runId);
        return rows.isEmpty() ? null : buildCycleSummary(runId, rows);
    }

    /**
     * 사이클 목록 — 한 행이 하루(=한 run_id)다. 페이지의 row 를 {@code findByRunIdIn} 으로 한 번에
     * 당겨 행마다 조회하지 않는다.
     */
    public Page<Map<String, Object>> listCycles(Pageable pageable) {
        Page<String> runIds = repository.findRunIdsOrderByStartedAtDesc(pageable);
        List<String> ids = runIds.getContent();
        List<QueryGuardRun> pageRows = ids.isEmpty() ? List.of() : repository.findByRunIdIn(ids);
        Map<String, List<QueryGuardRun>> rowsByRun = pageRows.stream()
                .collect(Collectors.groupingBy(QueryGuardRun::getRunId));
        Map<String, String> metricsById = pageRows.isEmpty() ? Map.of() : readMetrics(pageRows);
        return runIds.map(runId -> toCycleListRow(runId, rowsByRun.getOrDefault(runId, List.of()), metricsById));
    }

    private Map<String, Object> toCycleListRow(String runId, List<QueryGuardRun> rows,
                                               Map<String, String> metricsById) {
        QueryGuardRun cycleRow = findCycleRow(rows);
        Map<String, List<QueryGuardRun>> byStep = groupByStep(rows);

        int completed = 0;
        List<String> failedSteps = new ArrayList<>();
        List<String> partlyMeasuredSteps = new ArrayList<>();
        for (String name : QueryGuardScheduleService.STEP_NAMES) {
            List<QueryGuardRun> rs = byStep.getOrDefault(name, List.of());
            boolean complete = isStepComplete(rs);
            if (complete) completed++;
            if (rs.stream().anyMatch(r -> r.getStatus() == QueryGuardRunStatus.FAILED)) failedSteps.add(name);
            if (complete && measuredOnlyPartly(name, stepMetrics(rs, metricsById))) partlyMeasuredSteps.add(name);
        }

        Map<String, Object> row = new HashMap<>();
        row.put("runId", runId);
        row.put("status", resolveCycleStatus(cycleRow, byStep));
        row.put("statusDerived", cycleRow == null);
        row.put("startedAt", cycleRow != null ? cycleRow.getStartedAt() : minStartedAt(rows));
        row.put("endedAt", cycleRow != null ? cycleRow.getEndedAt() : maxEndedAt(rows));
        row.put("stepsCompleted", completed);
        row.put("stepsTotal", QueryGuardScheduleService.STEP_NAMES.size());
        row.put("failedSteps", failedSteps);
        row.put("partlyMeasuredSteps", partlyMeasuredSteps);
        return row;
    }

    /** 카드의 단계가 보이는 metrics 와 같은 것 — 한 단계에 row 가 여럿이면 처음 남은 것. 없으면 null. */
    private static String stepMetrics(List<QueryGuardRun> stepRows, Map<String, String> metricsById) {
        return stepRows.stream()
                .map(r -> metricsById.get(String.valueOf(r.getId())))
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
    }

    /**
     * 단계는 SUCCESS 로 끝났지만 DB Source 하나라도 멈췄거나 재지 못했나. 단계 row 는 DB Source 하나의 멈춤·실패를
     * 그 DB Source 의 metrics 행에만 남기고 SUCCESS 로 닫힌다 — 이것이 없으면 이력 줄이 그 밤을 초록 SUCCESS 로 부른다.
     *
     * <p>⚠️ Schedule 탭(tab-schedule.js {@code stepPartlyMeasured})이 카드에서 쓰는 기준과 같아야 한다 — 어긋나면 이력 줄과
     * 카드 머리가 같은 밤을 다르게 부른다. Pool 재동기 실패는 실측 문제가 아니라 빠진다.</p>
     */
    private static boolean measuredOnlyPartly(String stepName, String metricsJson) {
        if (metricsJson == null) return false;
        JsonNode root;
        try {
            root = JsonMappers.DEFAULT.readTree(metricsJson);
        } catch (JsonProcessingException e) {
            return false;   // 원문은 단계 상세가 보인다
        }
        List<JsonNode> metricRows = new ArrayList<>();
        if (root != null && root.isArray()) root.forEach(metricRows::add);
        else if (root != null) metricRows.add(root);
        for (JsonNode m : metricRows) {
            if (!m.isObject() || !m.hasNonNull("dbConnectionId")) continue;
            if (hasText(m, "haltReason") || hasText(m, "unsupportedReason") || m.path("skipped").asInt(0) > 0
                    || (hasText(m, "error") && !"resync_pool".equals(stepName))) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasText(JsonNode m, String field) {
        return m.hasNonNull(field) && !m.get(field).asText().isEmpty();
    }

    private QueryGuardRun findCycleRow(List<QueryGuardRun> rows) {
        return rows.stream()
                .filter(r -> CYCLE_STEP.equals(r.getStepName()))
                .findFirst()
                .orElse(null);
    }

    private LocalDateTime minStartedAt(List<QueryGuardRun> rows) {
        return rows.stream()
                .map(QueryGuardRun::getStartedAt)
                .filter(Objects::nonNull)
                .min(LocalDateTime::compareTo)
                .orElse(null);
    }

    /** 한 행이라도 안 끝났으면 종료 시각을 만들지 않는다 — 없는 사실을 지어내는 쪽이 더 나쁘다. */
    private LocalDateTime maxEndedAt(List<QueryGuardRun> rows) {
        if (rows.stream().anyMatch(r -> r.getEndedAt() == null)) return null;
        return rows.stream()
                .map(QueryGuardRun::getEndedAt)
                .max(LocalDateTime::compareTo)
                .orElse(null);
    }

    private Map<String, List<QueryGuardRun>> groupByStep(List<QueryGuardRun> rows) {
        Map<String, List<QueryGuardRun>> byStep = new HashMap<>();
        for (QueryGuardRun r : rows) {
            if (CYCLE_STEP.equals(r.getStepName())) continue;
            byStep.computeIfAbsent(r.getStepName(), k -> new ArrayList<>()).add(r);
        }
        return byStep;
    }

    /**
     * 사이클 status. cycle row 가 있으면 그 값이 권위다 — 없을 때만 단계 기록으로 판정한다.
     * {@code statusDerived} 로 어느 쪽인지 화면에 같이 내려보낸다.
     */
    private String resolveCycleStatus(QueryGuardRun cycleRow,
                                      Map<String, List<QueryGuardRun>> byStep) {
        if (cycleRow != null && cycleRow.getStatus() != null) return cycleRow.getStatus().name();

        List<QueryGuardRun> all = byStep.values().stream()
                .flatMap(List::stream)
                .collect(Collectors.toList());
        if (all.stream().anyMatch(r -> r.getStatus() == QueryGuardRunStatus.RUNNING)) {
            return QueryGuardRunStatus.RUNNING.name();
        }
        if (all.stream().anyMatch(r -> r.getStatus() == QueryGuardRunStatus.FAILED)) {
            return QueryGuardRunStatus.FAILED.name();
        }
        boolean allComplete = QueryGuardScheduleService.STEP_NAMES.stream()
                .allMatch(n -> isStepComplete(byStep.getOrDefault(n, List.of())));
        return allComplete ? QueryGuardRunStatus.SUCCESS.name() : UI_STATUS_PARTIAL;
    }

    /**
     * Schedule 탭 카드 하나를 채우는 요약 — 현재 사이클이든 지난 사이클이든 같은 모양이다.
     *
     * <p>step 상태 모델: 각 step의 "완료 여부"를 row로 판정한 뒤(SUCCESS row 존재),
     * cycle status를 active step(=첫 미완료 step)에 투영. 완료 step은 SUCCESS,
     * 마지막 row 가 FAILED 인 step 은 FAILED, 그 밖은 PENDING.</p>
     */
    private Map<String, Object> buildCycleSummary(String runId, List<QueryGuardRun> rows) {
        QueryGuardRun cycleRow = findCycleRow(rows);
        Map<String, List<QueryGuardRun>> byStep = groupByStep(rows);
        String cycleStatus = resolveCycleStatus(cycleRow, byStep);
        Map<String, String> metricsById = readMetrics(rows);

        String activeStep = resolveActiveStep(cycleStatus, byStep);

        List<Map<String, Object>> steps = new ArrayList<>();
        for (String name : QueryGuardScheduleService.STEP_NAMES) {
            steps.add(stepView(name, byStep.getOrDefault(name, List.of()), activeStep, cycleStatus, metricsById));
        }

        Map<String, Object> response = new HashMap<>();
        response.put("runId", runId);
        response.put("cycleStatus", cycleStatus);
        response.put("statusDerived", cycleRow == null);
        response.put("startedAt", cycleRow != null ? cycleRow.getStartedAt() : minStartedAt(rows));
        response.put("endedAt", cycleRow != null ? cycleRow.getEndedAt() : maxEndedAt(rows));
        response.put("currentStep", activeStep);
        response.put("steps", steps);
        return response;
    }

    private String resolveActiveStep(String cycleStatus, Map<String, List<QueryGuardRun>> byStep) {
        // active step 결정:
        //  1) 이번 cycle 에 RUNNING 인 step row 가 있으면 그 step. 운영자 수동 single-step trigger 가
        //     새 cycle 을 만들어 STEP_NAMES 순서와 실제 진행 순서가 다른 상황을 정확히 반영
        //     (예: cycle 에 resync_pool row 만 있고 앞선 revalidate row 가 없는 경우).
        //  2) RUNNING row 가 없고 cycle 이 진행/일시정지 중이면 STEP_NAMES 순서로 first incomplete
        //     (cycle 시작 직후 step row 가 아직 없을 때 fallback).
        //  3) 그 외(SUCCESS/FAILED/PARTIAL) 는 active 없음.
        String activeStep = null;
        if (isLiveCycleStatus(cycleStatus)) {
            for (int i = QueryGuardScheduleService.STEP_NAMES.size() - 1; i >= 0; i--) {
                String name = QueryGuardScheduleService.STEP_NAMES.get(i);
                boolean hasRunning = byStep.getOrDefault(name, List.of()).stream()
                        .anyMatch(r -> r.getStatus() == QueryGuardRunStatus.RUNNING);
                if (hasRunning) {
                    activeStep = name;
                    break;
                }
            }
            if (activeStep == null) {
                for (String name : QueryGuardScheduleService.STEP_NAMES) {
                    if (!isStepComplete(byStep.getOrDefault(name, List.of()))) {
                        activeStep = name;
                        break;
                    }
                }
            }
        }
        return activeStep;
    }

    private Map<String, Object> stepView(String name, List<QueryGuardRun> stepRows, String activeStep,
                                         String cycleStatus, Map<String, String> metricsById) {
        boolean isActive = name.equals(activeStep);
        boolean complete = isStepComplete(stepRows);

        // active 가 아닌 step 도 row 의 마지막 status 가 FAILED 면 그대로 노출 — cycle 이 FAILED 로
        // 끝났을 때 어느 step 이 실패했는지 카드에서 확인 가능해야 한다 (active=null 분기 회귀 방지).
        QueryGuardRunStatus latestRowStatus = stepRows.stream()
                .map(QueryGuardRun::getStatus)
                .filter(Objects::nonNull)
                .reduce((a, b) -> b)
                .orElse(null);

        String status;
        if (complete) {
            status = QueryGuardRunStatus.SUCCESS.name();
        } else if (isActive) {
            // cycle status 를 그대로 투영 — activeStep 은 RUNNING/PAUSED 에서만 세워진다.
            status = cycleStatus;
        } else if (latestRowStatus == QueryGuardRunStatus.FAILED) {
            status = QueryGuardRunStatus.FAILED.name();
        } else {
            status = UI_STATUS_PENDING;
        }

        Map<String, Object> step = new HashMap<>();
        step.put("name", name);
        step.put("status", status);
        step.put("startedAt", stepRows.stream()
                .map(QueryGuardRun::getStartedAt)
                .filter(Objects::nonNull)
                .min(LocalDateTime::compareTo)
                .orElse(null));
        step.put("endedAt", QueryGuardRunStatus.SUCCESS.name().equals(status)
                        || QueryGuardRunStatus.FAILED.name().equals(status)
                ? stepRows.stream()
                    .map(QueryGuardRun::getEndedAt)
                    .filter(Objects::nonNull)
                    .max(LocalDateTime::compareTo)
                    .orElse(null)
                : null);

        // 단계마다 단일 step row — metricsJson 을 그대로 노출 (UI 가 파싱)
        String metricsJson = stepMetrics(stepRows, metricsById);
        if (metricsJson != null) step.put("metricsJson", metricsJson);
        return step;
    }

    /** 아직 남은 일이 있는 사이클인가 — 나머지(SUCCESS/FAILED/PARTIAL)는 더 진행하지 않는다. */
    private boolean isLiveCycleStatus(String cycleStatus) {
        return QueryGuardRunStatus.RUNNING.name().equals(cycleStatus)
                || QueryGuardRunStatus.PAUSED.name().equals(cycleStatus);
    }

    private boolean isStepComplete(List<QueryGuardRun> stepRows) {
        return stepRows.stream().anyMatch(r -> r.getStatus() == QueryGuardRunStatus.SUCCESS);
    }
}
