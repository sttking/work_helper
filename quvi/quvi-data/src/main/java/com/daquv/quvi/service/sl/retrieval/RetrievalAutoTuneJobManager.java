package com.daquv.quvi.service.sl.retrieval;

import java.util.Map;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicLong;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.concurrent.DelegatingSecurityContextRunnable;
import org.springframework.stereotype.Service;

import com.daquv.quvi.exception.agent.AgentExceptions;
import com.daquv.quvi.service.scheduler.WorkHeldHere;
import com.daquv.quvi.service.sl.retrieval.RetrievalAutoTuner.DomainTuningSummary;
import com.daquv.quvi.service.sl.retrieval.RetrievalAutoTuner.ProgressCallback;
import com.daquv.quvi.service.sl.retrieval.RetrievalAutoTuner.TuningResult;

import lombok.extern.slf4j.Slf4j;

/**
 * RetrievalAutoTuner 비동기 실행 + 진행 상황 in-memory 보관. 탐색이 끝나면 그 Proposal 을 사람의 확인 없이 적용한다 —
 * 가드는 {@link #applyAutomatically}. 화면과 agent 는 여기서 측정과 적용 결과를 읽기만 한다.
 *
 * <p>Proposal 을 DB 에 넣지 않는 이유: Proposal 은 <i>탐색 시점의 카탈로그</i> 위에서만 유효해 오래 살 이유가 없다.
 * 재기동으로 소실되면 다음 merge 가 다시 잰다 (auto-tune 은 idempotent).
 *
 * <p>jobId 단위로 상태 저장. 동시 여러 job 허용 (domain 이 다른 retriever 이라도 weight 변경은
 * RetrievalConfigService.set 시점에 직렬화됨).
 *
 * <p>보관 상한은 개수 하나뿐이다 (TTL 없음) — merge 마다 job 이 생기므로 상한이 없으면 실패 case
 * 전량을 담은 결과가 무한히 쌓인다. RUNNING 은 밀려나지 않는다.
 */
@Slf4j
@Service
public class RetrievalAutoTuneJobManager implements WorkHeldHere {

    public enum Status { RUNNING, COMPLETED, FAILED }

    public static final class JobState {
        public final String jobId;
        public final Long versionId;
        public final Long universeId;
        public volatile Status status = Status.RUNNING;
        // Overall progress (gold loading + 두 domain 합산) — UI 의 main bar.
        public volatile String phase = "starting";
        public volatile int current = 0;
        public volatile int total = 1;
        // domain 별 단독 progress — UI 의 보조 bar 두 개.
        public volatile int expressionCurrent = 0;
        public volatile int expressionTotal = 0;
        public volatile int tableCurrent = 0;
        public volatile int tableTotal = 0;
        public volatile int expressionEntryCount = 0;
        public volatile int tableEntryCount = 0;
        /** 계약: 채워졌으면 가중치 제안이 확정됐다는 뜻이다 — 적용 가드가 이걸 본다. */
        public volatile TuningResult result;
        public volatile String errorMessage;
        public final long startedAt = System.currentTimeMillis();
        public volatile long completedAt = 0;
        /** Proposal 을 이 version 에 적용했는가. 바뀐 가중치가 없었거나, 더 새 job 이 있었거나, 적용이 실패하면 false 로 남는다. */
        public volatile boolean applied;
        public volatile long appliedAt = 0;
        // "최신 job" 판정용. startedAt(밀리초)은 연속 제출에서 동률이 나 순서를 못 가른다.
        final long seq;
        /** merge 자동 실행이면 그 merge 의 커밋 메시지 — 운영자가 "무엇 때문에 돌았나" 를 안다. */
        public final String triggerReason;

        JobState(String jobId, Long versionId, Long universeId, String triggerReason, long seq) {
            this.jobId = jobId;
            this.versionId = versionId;
            this.universeId = universeId;
            this.triggerReason = triggerReason;
            this.seq = seq;
        }
    }

    private final RetrievalAutoTuner autoTuner;
    private final GoldCaseLoader goldCaseLoader;
    private final Executor dbExecutor;
    private final Map<String, JobState> jobs = new ConcurrentHashMap<>();
    private final AtomicLong seqGenerator = new AtomicLong();

    // 화면은 version 별 최신 하나만 본다. 여유를 두되 무한히 쌓이지는 않게.
    private static final int MAX_RETAINED_JOBS = 32;

    public RetrievalAutoTuneJobManager(RetrievalAutoTuner autoTuner,
                                        GoldCaseLoader goldCaseLoader,
                                        @Qualifier("dbExecutor") Executor dbExecutor) {
        this.autoTuner = autoTuner;
        this.goldCaseLoader = goldCaseLoader;
        this.dbExecutor = dbExecutor;
    }

    public JobState start(Long versionId) {
        return start(versionId, null);
    }

    public JobState start(Long versionId, String triggerReason) {
        // versionId 의 종속 정보. 호출자가 따로 보내지 않고 서버가 lookup — JobState 응답에
        // 노출해서 UI 가 그대로 표시할 수 있게 한다.
        Long universeId = goldCaseLoader.resolveUniverseId(versionId);
        String jobId = UUID.randomUUID().toString();
        JobState state = new JobState(jobId, versionId, universeId, triggerReason, seqGenerator.incrementAndGet());
        jobs.put(jobId, state);
        evictOldJobs();
        // ⛔ `@Async` 로 바꾸지 말 것 — same-class self-call 이라 Spring proxy 가 우회되어
        // 동기 실행되고 진행률 polling 이 무의미해진다. 그래서 executor 를 직접 쓴다.
        // ⛔ DelegatingSecurityContextRunnable 을 벗기지 말 것 — 백그라운드 스레드엔 인증 컨텍스트가
        // 없어 userId 가 null 이 되고, 그러면 빈 manifest + postgres dialect 로 조용히 분석된다.
        // throw 가 아니라 침묵이라 결과만 비어서 돌아온다 (2026-06-22: expression/semantic table 0-evaluable).
        try {
            dbExecutor.execute(new DelegatingSecurityContextRunnable(() -> runAsync(state)));
        } catch (RuntimeException e) {
            // dbExecutor 는 다른 DB 작업과 함께 쓰는 bounded queue 라 거절될 수 있다. 등록된 job 을
            // RUNNING 으로 두면 밀려나지도 끝나지도 않아 화면이 끝없이 돈다 — 실패로 닫고 알린다.
            fail(state, e);
            throw e;
        }
        return state;
    }

    // dbExecutor 의 자리를 기다리는 job 도 센다 — 멈추면 다음 merge 까지 아무도 다시 재지 않는다.
    @Override
    public long heldHere() {
        return jobs.values().stream().filter(s -> s.status == Status.RUNNING).count();
    }

    public JobState get(String jobId) {
        return jobs.get(jobId);
    }

    /**
     * 오래된 job 을 버린다 — 트리거가 merge 자동 실행이 되면서 job 이 merge 마다 쌓이는데, 각
     * job 은 실패 case 전량을 담은 {@link RetrievalAutoTuner.TuningResult} 를 들고 있다.
     *
     * <p>RUNNING 은 남긴다(진행 중 polling 이 끊긴다). 화면이 보는 것은 version 별 최신 하나
     * ({@link #latestForVersion}) 뿐이라 옛 job 을 지워도 흐름이 끊기지 않는다 — polling 중이던
     * 화면이 밀려나면 404 로 떨어진다.
     */
    private void evictOldJobs() {
        if (jobs.size() <= MAX_RETAINED_JOBS) return;
        List<JobState> finished = jobs.values().stream()
                .filter(s -> s.status != Status.RUNNING)
                .sorted(Comparator.comparingLong(s -> s.seq))
                .toList();
        int excess = jobs.size() - MAX_RETAINED_JOBS;
        for (int i = 0; i < Math.min(excess, finished.size()); i++) {
            jobs.remove(finished.get(i).jobId);
        }
    }

    /**
     * 이 version 에서 가장 최근에 시작된 job. 화면이 jobId 를 모르는 채로(merge 직후 새로고침 등)
     * 상태를 물어보는 입구다. {@code null} 이면 이 version 에서 돈 적이 없다.
     */
    public JobState latestForVersion(Long versionId) {
        if (versionId == null) return null;
        JobState latest = null;
        for (JobState s : jobs.values()) {
            if (!versionId.equals(s.versionId)) continue;
            if (latest == null || s.seq > latest.seq) latest = s;
        }
        return latest;
    }

    private boolean isLatest(JobState state) {
        return latestForVersion(state.versionId) == state;
    }

    void runAsync(JobState state) {
        try {
            ProgressCallback cb = new ProgressCallback() {
                @Override public void overall(String phase, int current, int total) {
                    state.phase = phase;
                    state.current = current;
                    state.total = total;
                }
                @Override public void domain(RetrievalDomain domain, int current, int total) {
                    if (domain == RetrievalDomain.EXPRESSION) {
                        state.expressionCurrent = current;
                        state.expressionTotal = total;
                    } else if (domain == RetrievalDomain.TABLE) {
                        state.tableCurrent = current;
                        state.tableTotal = total;
                    }
                }
                @Override public void entryCount(RetrievalDomain domain, int count) {
                    if (domain == RetrievalDomain.EXPRESSION) {
                        state.expressionEntryCount = count;
                    } else if (domain == RetrievalDomain.TABLE) {
                        state.tableEntryCount = count;
                    }
                }
            };
            TuningResult result = autoTuner.tune(state.versionId, cb);
            state.result = result;
            // 끝났다고 알리기 전에 적용한다 — 화면이 COMPLETED 를 먼저 보면 곧 적용될 Proposal 을 적용 안 됨으로 그린다.
            applyAutomatically(state);
            // 모든 bar 를 100% 로 강제 — 실제 evals 가 upper bound 보다 적게 끝났을 수 있으므로.
            state.phase = "completed";
            state.current = state.total;
            state.expressionCurrent = state.expressionTotal;
            state.tableCurrent = state.tableTotal;
            state.status = Status.COMPLETED;
            state.completedAt = System.currentTimeMillis();
            log.info("[AutoTune] jobId={} done in {}ms", state.jobId, result.durationMs());
        } catch (Exception e) {
            fail(state, e);
        } catch (Error e) {
            // 튜닝은 case 수에 비례해 heap 을 쓴다 — OOM 도 FAILED 로 닫아야 RUNNING 으로 영영 남지 않는다.
            fail(state, e);
            throw e;
        }
    }

    /**
     * 가드: 이 version 의 최신 job 의 Proposal 만, 한 번, 개선을 찾았을 때만 적용한다. 실패한 job 은 여기 오지 않는다 —
     * 중간 결과는 어디까지 온 것인지 보장이 없다.
     */
    private synchronized void applyAutomatically(JobState state) {
        if (state.applied || state.result == null || !changesWeights(state.result)) {
            return;
        }
        // 옛 job 의 Proposal 은 그 사이 바뀌었을 수 있는 카탈로그 위의 값이다 — 최신 job 이 따로 잰다.
        if (!isLatest(state)) {
            log.info("[AutoTune] jobId={} 적용 건너뜀 — 같은 version 에 더 새 job 이 있다 versionId={}",
                    state.jobId, state.versionId);
            return;
        }
        // 실패를 삼켜 job 이 COMPLETED 로 끝나게 한다 — merge 는 이미 끝났고, 다음 merge 가 다시 잰다.
        try {
            autoTuner.applyProposal(state.versionId, state.result);
            state.applied = true;
            state.appliedAt = System.currentTimeMillis();
            log.info("[AutoTune] jobId={} applied versionId={}", state.jobId, state.versionId);
        } catch (RuntimeException e) {
            log.warn("[AutoTune] jobId={} 자동 적용 실패 versionId={}: {}",
                    state.jobId, state.versionId, AgentExceptions.rootMessage(e), e);
        }
    }

    private static boolean changesWeights(TuningResult result) {
        return result != null
                && (hasChanges(result.expression()) || hasChanges(result.table()));
    }

    private static boolean hasChanges(DomainTuningSummary summary) {
        return summary != null && summary.changedWeights() != null && !summary.changedWeights().isEmpty();
    }

    private void fail(JobState state, Throwable e) {
        // 요청 밖(작업 thread)이라 ID 를 여기서 만든다 — 화면에는 일반 문구와 이 ID, 원문은 같은 ID 를 단 로그 줄에만.
        String errorId = AgentExceptions.newReferenceId();
        state.status = Status.FAILED;
        state.errorMessage = AgentExceptions.userMessage(e, errorId);
        state.completedAt = System.currentTimeMillis();
        log.error("[AutoTune] jobId={} failed (errorId={}): {}", state.jobId, errorId,
                AgentExceptions.rootMessage(e), e);
    }
}
