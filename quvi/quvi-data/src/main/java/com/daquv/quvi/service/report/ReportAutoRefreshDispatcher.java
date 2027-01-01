package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.report.ReportRefreshPolicy;
import com.daquv.quvi.dto.report.ReportRefreshResponse;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.DbRefusalText;
import com.daquv.quvi.exception.agent.AgentExceptions;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.scheduler.LeaseService;
import com.daquv.quvi.service.sql.DesignatedOperator;
import com.daquv.quvi.util.ProductZone;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * 보고서 자동 갱신 tick — due 한 보고서를 골라 워터마크를 확인하고, 바뀌었으면 갱신한다.
 *
 * <p>스케줄과 워터마크는 한 경로다: 주기가 <i>언제 확인하나</i>이고 probe 유무가 <i>확인해서 뭘
 * 하나</i>를 가른다. probe 가 없는 정책은 주기마다 무조건 갱신하고, 있으면 값이 달라졌을 때만 갱신한다.
 *
 * <p><b>부하 상한이 이 클래스의 본론이다.</b> 수동 갱신 버튼은 사람이 결과를 기다려 자연 직렬화되지만
 * 자동 갱신에는 그 장치가 없다. 그래서 (a) 같은 보고서가 겹쳐 도는 것을 막고, (b) 실행 좌표(소스)
 * 마다 동시 refresh 수를 묶는다({@link RefreshSourceSlots} — 옮긴 앱의 예약 갱신과 같은 셈). 둘이 있어야 최악이
 * "그 소스에 refresh 하나가 늘 돌고 있음" = 사람 한 명이 버튼을 계속 누르는 것과 같아진다.
 *
 * <p><b>멀티 인스턴스</b>: 겹침 방지는 보고서마다 {@link LeaseService} lease 가 인스턴스 사이로 넓힌다 — 인스턴스가
 * 둘이어도 한 보고서는 한 번만 갱신된다. 소스별 상한은 이 JVM 의 refresh 만 세므로 인스턴스 수만큼 곱해진다.
 */
@Slf4j
@Service
public class ReportAutoRefreshDispatcher {

    private final ReportRepository reportRepository;
    private final RefreshPolicyStore policyStore;
    private final ReportWatermarkProbe watermarkProbe;
    private final ReportService reportService;
    private final ReportRefreshTargetResolver targetResolver;
    private final SettingService settingService;
    private final DesignatedOperator designatedOperator;
    private final LeaseService leases;
    // refresh 는 tick 스레드가 아니라 여기서 돈다 — tick 이 refresh 하나를 기다리면 다른 소스의 due 보고서가 밀린다.
    private final Executor executor;
    // 서버 시계 — 적는 확인·갱신 시각이 보고서의 갱신 시각과 같은 시계여야 한 화면에 서로 다른 두 시각이 뜨지 않는다.
    // 허용 창과 cron 은 이 시계의 존에서 제품 존으로 옮겨 읽는다.
    private final Clock clock;

    /**
     * 한 번에 올리는 보고서 수. 전체를 한 번에 읽으면 (a) 켜진 보고서가 늘수록 tick 하나가 힙을
     * 통째로 차지하고, (b) 그 ID 가 IN 목록이 되어 Oracle 1000 한계에 걸린다. 켜진 것은 전부 훑되
     * <b>한 번에 드는 양</b>만 묶는다.
     */
    private static final int SCAN_PAGE_SIZE = 200;

    /**
     * 좌표를 못 찾았을 때의 사유. 재시도로 풀리는 종류가 아니지만(기본 커넥션이 없거나 Saved SQL 이 가리는
     * 소스가 사라졌다) 즉시 정지시키지는 않는다 — 관리자가 커넥션을 붙이는 사이의 몇 분을 영구
     * 정지로 만들면 사용자가 다시 켜야 한다. 연속 실패로 세어 다섯 번째에 멈춘다.
     */
    private static final String TARGET_UNRESOLVED =
            "could not resolve the database connection to run against — check the report's source "
                    + "or set a default connection";

    /**
     * 소유자가 지금 선 Universe 가 보고서의 Universe 와 다르다. 보고서의 소유 단위는 사람×Universe 라
     * 그 사람은 이 보고서의 소유자로 게이트를 못 지나고, 다시 돌려도 같은 결과다 — 그래서 실패로 세지
     * 않고 바로 멈춘다(돌아오거나 운영자가 확인한 뒤 다시 켠다).
     */
    static final String OWNER_LEFT_UNIVERSE =
            "the report owner no longer belongs to the report's universe — auto refresh stopped; "
                    + "turn it back on after the owner returns or the report is reassigned";

    /**
     * 소유자 계정이 지워졌거나 회수·만료됐다. 자동 갱신은 사람이 누르지 않은 실행이라 소유자가 그 Operator 인데,
     * 들어올 수 없는 사람의 권한으로 고객 DB 에 나가지 않고 다른 신원으로 대신하지도 않는다 — 그래서 바로 멈춘다.
     */
    static final String OWNER_NOT_VALID =
            "the report owner's account is no longer usable (deleted, revoked or expired) — auto refresh stopped; "
                    + "turn it back on after the account is restored or the report is reassigned";

    private static final String LEASE_KEY_PREFIX = "report-refresh:";

    // 갱신이 끝나면 놓는다 — 이 길이는 놓지 못하고 죽은 소유자의 보고서가 다시 돌기까지의 지연이다. 갱신이 이보다 길면 다른
    // 인스턴스가 겹쳐 돌 수 있고, 그 결과는 lease 가 없던 때와 같다(같은 스냅샷을 덮어쓴다).
    private static final long LEASE_SECONDS = 1800;

    /** 지금 갱신이 도는 보고서. tick 이 자기 자신과 겹치지 않아도 refresh 는 tick 보다 길 수 있다. */
    private final Set<Long> inFlightReports = ConcurrentHashMap.newKeySet();

    private final RefreshSourceSlots slots;

    @Autowired
    public ReportAutoRefreshDispatcher(ReportRepository reportRepository, RefreshPolicyStore policyStore,
                                       ReportWatermarkProbe watermarkProbe, ReportService reportService,
                                       ReportRefreshTargetResolver targetResolver, SettingService settingService,
                                       DesignatedOperator designatedOperator, LeaseService leases,
                                       RefreshSourceSlots slots,
                                       @Value("${quvi.report.auto-refresh.pool-size:${quvi.custom-report.auto-refresh.pool-size:2}}") int poolSize) {
        // 스레드는 첫 제출 때 생긴다 — 자동 갱신을 아무도 안 켠 배포에는 스레드가 없다.
        this(reportRepository, policyStore, watermarkProbe, reportService, targetResolver, settingService,
                designatedOperator, leases, slots, Executors.newFixedThreadPool(Math.max(1, poolSize)),
                Clock.systemDefaultZone());
    }

    ReportAutoRefreshDispatcher(ReportRepository reportRepository, RefreshPolicyStore policyStore,
                                ReportWatermarkProbe watermarkProbe, ReportService reportService,
                                ReportRefreshTargetResolver targetResolver, SettingService settingService,
                                DesignatedOperator designatedOperator, LeaseService leases, Executor executor,
                                Clock clock) {
        this(reportRepository, policyStore, watermarkProbe, reportService, targetResolver, settingService,
                designatedOperator, leases, new RefreshSourceSlots(policyStore), executor, clock);
    }

    /** {@code executor} 가 {@link ExecutorService} 면 이 dispatcher 가 소유해 {@link #shutdown()} 에서 닫는다. */
    ReportAutoRefreshDispatcher(ReportRepository reportRepository, RefreshPolicyStore policyStore,
                                ReportWatermarkProbe watermarkProbe, ReportService reportService,
                                ReportRefreshTargetResolver targetResolver, SettingService settingService,
                                DesignatedOperator designatedOperator, LeaseService leases, RefreshSourceSlots slots,
                                Executor executor, Clock clock) {
        this.reportRepository = reportRepository;
        this.policyStore = policyStore;
        this.watermarkProbe = watermarkProbe;
        this.reportService = reportService;
        this.targetResolver = targetResolver;
        this.settingService = settingService;
        this.designatedOperator = designatedOperator;
        this.leases = leases;
        this.slots = slots;
        this.executor = executor;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${quvi.report.auto-refresh.tick-interval-ms:${quvi.custom-report.auto-refresh.tick-interval-ms:60000}}")
    public void tick() {
        try {
            runTick(LocalDateTime.now(clock));
        } catch (Exception e) {
            // tick 은 죽으면 안 된다 — 한 번의 예외로 스케줄이 멈추면 그 정지가 화면에 안 보인다.
            log.error("[auto-refresh] tick 실패", e);
        }
    }

    private void runTick(LocalDateTime now) {
        // 창은 배포 단위라 보고서마다 다시 볼 것이 없다.
        if (!policyStore.withinWindow(ProductZone.fromServerClock(now, clock.getZone()).toLocalTime())) return;

        List<Candidate> candidates = collectEnabled();
        if (candidates.isEmpty()) return;

        // 가장 오래 확인 안 된 것부터 본다. 동시성 상한이 1 인데 목록 순서대로 집으면 앞선
        // 보고서가 매 tick 슬롯을 선점해 뒤쪽이 영영 안 돈다.
        candidates.sort(Comparator.comparing(
                (Candidate c) -> c.policy().getLastCheckedAt(),
                Comparator.nullsFirst(Comparator.naturalOrder())));

        for (Candidate candidate : candidates) {
            Report report = candidate.report();
            Long reportId = report.getReportId();
            if (inFlightReports.contains(reportId)) continue;
            if (!isDue(candidate.policy(), now)) continue;

            // 소속을 묻기 전에 계정부터 본다 — 소속 조회는 지운 계정만 거르고, 회수·만료된 소유자는 그대로 통과한다.
            if (designatedOperator.rejectionFor(report.getUserId()) != null) {
                noteOwnerNotValid(reportId, now);
                continue;
            }

            // 갱신은 소유자 신원으로 쓰기 게이트를 지난다 — 소속이 바뀐 소유자는 매 회차 NOT_FOUND 로
            // 떨어져, 여기서 거르지 않으면 다섯 번의 알아볼 수 없는 실패 뒤에야 멈춘다.
            if (!Objects.equals(settingService.universeIdOf(report.getUserId()), report.getUniverseId())) {
                noteOwnerLeftUniverse(reportId, now);
                continue;
            }

            // 좌표 해석은 due 판정 뒤에 온다 — 앞에 두면 due 하지 않은 보고서까지 매 tick 좌표를
            // 묻고, 실패 카운터도 사용자가 고른 주기가 아니라 tick 주기로 차오른다.
            List<DbSource> targets = targetResolver.resolveAll(report);
            if (targets.isEmpty()) {
                noteTargetUnresolved(reportId, now);
                continue;
            }
            List<Long> sourceIds = targets.stream().map(DbSource::getId).toList();
            if (!tryReserve(reportId, sourceIds)) continue;

            submit(report, candidate.policy(), targets, sourceIds);
        }
    }

    private record Candidate(Report report, ReportRefreshPolicy policy) {
    }

    /**
     * 켜져 있고 안 멈춰 있는 보고서만. 켜진 보고서 ID 만 훑고, 정책은 페이지 단위로 한 번에 읽는다
     * (건당 조회는 tick 하나가 N 왕복).
     */
    private List<Candidate> collectEnabled() {
        List<Candidate> out = new ArrayList<>();
        Long after = null;
        while (true) {
            List<Long> ids = policyStore.enabledReportIdsAfter(after, SCAN_PAGE_SIZE);
            if (ids.isEmpty()) break;
            after = ids.get(ids.size() - 1);

            Map<Long, ReportRefreshPolicy> policies = policyStore.readReportPolicies(ids);
            Map<Long, Report> reports = new HashMap<>();
            // 행만 남고 지워진 보고서는 findAllById 에서 빠진다.
            reportRepository.findAllById(ids).forEach(r -> reports.put(r.getReportId(), r));
            for (Long id : ids) {
                ReportRefreshPolicy policy = policies.get(id);
                Report report = reports.get(id);
                if (report == null || policy == null || !policy.isEnabled() || policy.isSuspended()) continue;
                out.add(new Candidate(report, policy));
            }
            if (ids.size() < SCAN_PAGE_SIZE) break;
        }
        return out;
    }

    /**
     * 좌표를 못 찾은 회차도 결과를 남긴다. 조용히 건너뛰면 화면에는 "켜져 있고 막힌 이유도 없는데
     * 마지막 확인이 영원히 비어 있는" 상태로만 보여서, 사용자가 무엇을 고쳐야 하는지 알 길이 없다.
     */
    private void noteTargetUnresolved(Long reportId, LocalDateTime now) {
        log.warn("[auto-refresh] 실행 좌표를 찾지 못해 건너뜀 (reportId={})", reportId);
        try {
            policyStore.applyRunState(reportId, new RefreshPolicyStore.RunState(
                    now, null, null, List.of(), TARGET_UNRESOLVED, null));
        } catch (Exception e) {
            log.warn("[auto-refresh] 정책 기록 실패 (reportId={}): {}", reportId, e.toString());
        }
    }

    private void noteOwnerLeftUniverse(Long reportId, LocalDateTime now) {
        log.warn("[auto-refresh] 소유자가 보고서의 Universe 를 떠나 정지 (reportId={})", reportId);
        try {
            policyStore.applyRunState(reportId, new RefreshPolicyStore.RunState(
                    now, null, null, List.of(), null, OWNER_LEFT_UNIVERSE));
        } catch (Exception e) {
            log.warn("[auto-refresh] 정책 기록 실패 (reportId={}): {}", reportId, e.toString());
        }
    }

    private void noteOwnerNotValid(Long reportId, LocalDateTime now) {
        log.warn("[auto-refresh] 소유자 계정이 유효하지 않아 정지 (reportId={})", reportId);
        try {
            policyStore.applyRunState(reportId, new RefreshPolicyStore.RunState(
                    now, null, null, List.of(), null, OWNER_NOT_VALID));
        } catch (Exception e) {
            log.warn("[auto-refresh] 정책 기록 실패 (reportId={}): {}", reportId, e.toString());
        }
    }

    private boolean isDue(ReportRefreshPolicy policy, LocalDateTime now) {
        return ReportRefreshSchedule.isDue(policy, policyStore.floorSec(),
                policyStore.effectiveIntervalSec(policy), now, clock.getZone());
    }

    private boolean tryReserve(Long reportId, List<Long> sourceIds) {
        if (!inFlightReports.add(reportId)) return false;
        if (slots.tryReserve(sourceIds)) return true;
        inFlightReports.remove(reportId);
        return false;
    }

    private void release(Long reportId, List<Long> sourceIds) {
        slots.release(sourceIds);
        inFlightReports.remove(reportId);
    }

    private void submit(Report report, ReportRefreshPolicy policy, List<DbSource> targets,
                        List<Long> sourceIds) {
        try {
            executor.execute(() -> {
                try {
                    runUnderLease(report, policy, targets);
                } catch (Exception e) {
                    log.error("[auto-refresh] 처리 실패 (reportId={})", report.getReportId(), e);
                } finally {
                    release(report.getReportId(), sourceIds);
                }
            });
        } catch (Exception e) {
            release(report.getReportId(), sourceIds);
            log.warn("[auto-refresh] 제출 실패 (reportId={}): {}", report.getReportId(), e.toString());
        }
    }

    private void runUnderLease(Report report, ReportRefreshPolicy policy, List<DbSource> targets) {
        Long reportId = report.getReportId();
        String key = LEASE_KEY_PREFIX + reportId;
        LeaseService.Owner owner = leases.self();
        // 다른 인스턴스가 도는 중이다 — 그쪽이 결과를 기록하므로 여기서는 아무것도 남기지 않는다.
        if (!leases.tryAcquire(key, owner, LEASE_SECONDS)) return;
        try {
            // 후보는 tick 시작에 읽은 것이다 — 다른 인스턴스가 그 사이 끝내고 놓았다면 이미 갱신된 보고서를 또 돌리게 된다.
            ReportRefreshPolicy latest = policyStore.readReportPolicy(reportId);
            if (!latest.isEnabled() || latest.isSuspended() || !isDue(latest, LocalDateTime.now(clock))) return;
            runOne(report, latest, targets);
        } finally {
            try {
                leases.release(key, owner);
            } catch (RuntimeException e) {
                log.warn("[auto-refresh] lease 해제 실패 — 만료를 기다린다 (reportId={}): {}", reportId, e.toString());
            }
        }
    }

    /**
     * 한 보고서의 확인 1회. <b>정책 객체를 고치지 않는다</b> — 결과만 모아 {@link RefreshPolicyStore}
     * 에 넘기고, 최신 정책 위에 얹는 것은 거기서 한다. 여기서 스냅샷을 통째로 쓰면 이 refresh 가
     * 도는 몇 분 사이의 설정 변경이 되돌아간다.
     *
     * <p>어느 경로로 끝나든 결과는 기록된다 — {@code lastCheckedAt} 을 안 밀면 그 보고서가 매 tick
     * 마다 재시도돼 실패가 곧 폭주가 된다.
     */
    private void runOne(Report report, ReportRefreshPolicy policy, List<DbSource> targets) {
        Long reportId = report.getReportId();
        LocalDateTime checkedAt = LocalDateTime.now(clock);
        LocalDateTime refreshedAt = null;
        String probeValue = null;
        String failure = null;
        String suspendReason = null;

        boolean shouldRefresh = true;
        if (policy.hasProbe()) {
            try {
                ReportWatermarkProbe.Result probe = watermarkProbe.measure(
                        policy, targets, UUID.randomUUID().toString(), report.getUserId());
                probeValue = probe.fingerprint();
                shouldRefresh = !probe.fingerprint().equals(policy.getLastProbeValue());

                // 상한은 대상별로 본다 — 합계로 보면 대상이 늘어날수록 각 쿼리가 느려도 통과하고,
                // 정작 어느 테이블이 문제인지도 못 말해 준다.
                int budget = policyStore.probeBudgetMs();
                ReportWatermarkProbe.Measurement slow = probe.measurements().stream()
                        .filter(m -> m.elapsedMs() > budget)
                        .findFirst().orElse(null);
                if (slow != null) {
                    // 감시 컬럼에 인덱스가 없는 전형적 증상. 매 tick 반복될 부하라 여기서 끊는다.
                    suspendReason = String.format(
                            "watermark query on %s took %dms (budget %dms) — check that the watched "
                                    + "column is indexed, then turn it back on",
                            slow.table(), slow.elapsedMs(), budget);
                    shouldRefresh = false;
                }
            } catch (IllegalArgumentException e) {
                // probe 정의 자체가 틀렸다 — 재시도해도 같은 결과라 멈추고 사유를 남긴다.
                suspendReason = "invalid watermark setting: " + e.getMessage();
                shouldRefresh = false;
            } catch (Exception e) {
                // 실행 실패는 일시적일 수 있어 한 번으로 멈추지 않는다. 단 "변경 없음"으로 접지도
                // 않는다(그러면 실패가 조용한 영구 미갱신이 된다) — 대신 연속 실패를 세어 끊는다.
                // tick 은 요청 밖이라 이어 줄 요청 ID 가 없다 — 사유와 이 log 줄을 잇는 ID 를 여기서 만든다.
                String errorId = AgentExceptions.newReferenceId();
                // 감시 문장에는 소유자의 Access Rule 조건이 실려 있고 DB 거부 원문은 그것을 되풀이한다 — 거부면 예외를 싣지 않는다.
                String dbRefusal = DbRefusalText.loggableShape(
                        e instanceof ReportWatermarkProbe.Failure ? e.getCause() : e);
                if (dbRefusal != null) {
                    log.warn("[auto-refresh] 워터마크 측정 실패 (reportId={}, errorId={}): {}", reportId, errorId, dbRefusal);
                } else {
                    log.warn("[auto-refresh] 워터마크 측정 실패 (reportId={}, errorId={})", reportId, errorId, e);
                }
                failure = RefreshFailureReason.withErrorId(
                        e instanceof ReportWatermarkProbe.Failure ? e.getMessage() : RefreshFailureReason.of(e),
                        e, errorId);
                shouldRefresh = false;
            }
        }

        if (shouldRefresh) {
            try {
                // 칸 하나의 실패는 refresh 가 던지지 않고 응답에 싣는다 — 던진 것만 실패로 읽으면 고객 DB 장애가 성공으로 기록된다.
                failure = datasetFailureOf(reportService.refresh(reportId, report.getUserId()));
                if (failure == null) refreshedAt = LocalDateTime.now(clock);
            } catch (Exception e) {
                String errorId = AgentExceptions.newReferenceId();
                log.warn("[auto-refresh] 갱신 실패 (reportId={}, errorId={})", reportId, errorId, e);
                // 사유는 설정 화면으로 나간다 — 예외 원문(DB 호스트·드라이버 내부)은 위 log 에만 남긴다.
                failure = RefreshFailureReason.withErrorId(RefreshFailureReason.of(e), e, errorId);
            }
        }

        // 지문은 마지막으로 성공한 갱신의 기준값이다 — 갱신이 실패했거나 측정이 상한을 넘어 멈춘 회차가
        // 새 값을 남기면 다음 회차(다시 시작한 뒤 포함)가 "변경 없음"으로 읽어, 바뀐 데이터가 다음 변경
        // 때까지 스냅샷에 안 들어온다.
        String baseline = failure == null && suspendReason == null ? probeValue : null;
        try {
            policyStore.applyRunState(reportId, new RefreshPolicyStore.RunState(
                    checkedAt, refreshedAt, baseline, policy.probeTables(), failure, suspendReason));
        } catch (Exception e) {
            log.warn("[auto-refresh] 정책 기록 실패 (reportId={}): {}", reportId, e.toString());
        }
    }

    private static String datasetFailureOf(ReportRefreshResponse response) {
        if (response == null || response.getDatasets() == null) return null;
        List<ReportRefreshResponse.DatasetMeta> failed = response.getDatasets().stream()
                .filter(ReportRefreshResponse.DatasetMeta::isFailed).toList();
        if (failed.isEmpty()) return null;
        // 거절 사유는 소유자가 고칠 제품 문장이라 그대로 둔다. 그 밖의 원인은 서버 log 에만 있다.
        return failed.stream().map(ReportRefreshResponse.DatasetMeta::getRefusal).filter(Objects::nonNull)
                .findFirst().orElse(RefreshFailureReason.DATASET_FAILED);
    }

    @PreDestroy
    void shutdown() {
        if (!(executor instanceof ExecutorService local)) return;
        local.shutdown();
        try {
            if (!local.awaitTermination(10, TimeUnit.SECONDS)) {
                local.shutdownNow();
            }
        } catch (InterruptedException e) {
            local.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    List<Long> inFlightReportIds() {
        return new ArrayList<>(inFlightReports);
    }
}
