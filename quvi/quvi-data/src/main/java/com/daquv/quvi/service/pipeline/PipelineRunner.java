package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.ColumnHandling;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.HttpSource;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.RecordStep;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.SchemaChangePolicy;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.SliceKind;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Slicing;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.StepKind;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Stream;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.ValuesFrom;
import com.daquv.quvi.dto.pipeline.PipelineObjectKind;
import com.daquv.quvi.dto.pipeline.PipelineRunState;
import com.daquv.quvi.dto.pipeline.PipelineRunTrigger;
import com.daquv.quvi.dto.pipeline.PipelineSourceKind;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbTransport;
import com.daquv.quvi.entity.Pipeline;
import com.daquv.quvi.entity.PipelineCursor;
import com.daquv.quvi.entity.PipelineObject;
import com.daquv.quvi.entity.PipelineQuarantine;
import com.daquv.quvi.entity.PipelineRun;
import com.daquv.quvi.entity.PipelineRunStream;
import com.daquv.quvi.entity.SchedulerLock;
import com.daquv.quvi.exception.agent.AgentExceptions;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.PipelineObjectRepository;
import com.daquv.quvi.repository.PipelineQuarantineRepository;
import com.daquv.quvi.repository.PipelineRepository;
import com.daquv.quvi.repository.PipelineRunRepository;
import com.daquv.quvi.repository.PipelineRunStreamRepository;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.pipeline.PipelineDefinitionStore.ShapeChanges;
import com.daquv.quvi.service.pipeline.RecordTransformer.Bad;
import com.daquv.quvi.service.pipeline.RecordTransformer.ChildRow;
import com.daquv.quvi.service.pipeline.RecordTransformer.ChildSpec;
import com.daquv.quvi.service.pipeline.RecordTransformer.Record;
import com.daquv.quvi.service.pipeline.TargetTableReader.CursorSpan;
import com.daquv.quvi.service.scheduler.NamedLock;
import com.daquv.quvi.service.sql.DesignatedOperator;
import com.daquv.quvi.service.sql.Exemption;
import com.daquv.quvi.service.sql.PipelineTargetConnection;
import com.daquv.quvi.service.sql.ProxyService;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.util.ProductZone;
import com.daquv.quvi.util.Utf8Text;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

/**
 * 실행 한 번 — Stream 마다 받기, 원본 남기기, 모양 보기, 바꾸기(격리 포함), 싣기. Stream 은 나란히 따로 싣고 따로 실패한다: 하나가
 * 실패하면 실행은 FAILED 지만 실은 Stream 은 그대로 남는다(DP-I3). 실행은 WAITING 으로 서고, 배포 전체의 동시 실행 상한 안에서
 * 자리를 얻어 RUNNING 이 된다(DP-I21). 실행 중 표시는 조건을 건 UPDATE 로 걸어 같은 Pipeline 의 실행이 둘 겹치지 않는다(DP-I5).
 * 싣기는 언제나 남긴 원본에서 읽는다 — replay 는 받기를 건너뛴 같은 길이다(DP-I6).
 */
@Slf4j
@Component
public class PipelineRunner {

    static final String SERVER_ERROR = "실행 중 서버 오류가 났습니다";
    // 만들기·적재·바꿔 끼우기와 바꿔 끼우기 전 검사의 행 수 세기는 한 연결 위의 여러 문장이라 판정 대신 이 면제로 나간다.
    private static final Exemption LOAD = Exemption.because("사람이 승인한 쓰기 — System Admin 이 저장한 정의의 이름·type 으로 "
            + "짠 만들기·적재·바꿔 끼우기다(DP-A1). 정의에는 판정할 계획이 없다.");

    // 상한은 모두 유한하다(DP-I21) — 설정이 넘쳐도 이 값으로 자른다.
    static final int MAX_CONCURRENT_RUNS = 64;
    static final int MAX_FETCH_PARALLELISM = 32;
    static final long MAX_STREAM_ROWS = 100_000_000L;
    static final int MAX_STREAM_VALUES = 100_000;

    private final PipelineRepository pipelines;
    private final PipelineRunRepository runs;
    private final PipelineRunStreamRepository runStreams;
    private final PipelineQuarantineRepository quarantines;
    private final PipelineObjectRepository objects;
    private final DbSourceRepository dbSources;
    private final PipelineDefinitionStore store;
    private final PipelineCursorStore cursors;
    private final EgressHttpClient http;
    private final DbSourceFetcher dbFetcher;
    private final TargetTableReader tableReader;
    private final PipelineTargetConnection targets;
    private final ProxyService proxy;
    private final ObjectMapper json;
    private final InstanceIdProvider instance;
    private final int concurrentRuns;
    private final ExecutorService executor;
    // 원천의 최소 간격은 Pipeline 하나의 모든 받기에 걸린다(DP-I8) — 나란한 Stream·조각이 한 차례를 나눠 쓴다. Pipeline 수만큼만 쌓인다.
    private final Map<Long, CallPacer> pacers = new ConcurrentHashMap<>();

    private NamedLock namedLock;
    private UserRoleService roles;
    private DesignatedOperator designatedOperator;
    private AuditLogService audit;
    private PipelineNotifier notifier;
    private StoredSources storedSources;

    // 풀어 낸 응답 하나의 상한 — 압축 폭탄이 힙을 채우지 못하게 한다.
    @Value("${quvi.pipeline.decoded-max-bytes:268435456}")
    private long decodedMaxBytes = RecordDecoder.DEFAULT_MAX_BYTES;
    @Value("${quvi.pipeline.raw-keep-runs:7}")
    private int rawKeepRuns = 7;
    @Value("${quvi.pipeline.run-history:200}")
    private int runHistory = 200;
    @Value("${quvi.pipeline.http-max-pages:10000}")
    private int maxPages = 10000;
    @Value("${quvi.pipeline.http-timeout-ms:60000}")
    private long httpTimeoutMs = 60000;
    @Value("${quvi.pipeline.http-retry-base-ms:2000}")
    private long retryBaseMs = 2000;
    // Stream 하나가 남기는 세대 수(DP-I12) — 0 이면 남기지 않는다. PipelineLoader.MAX_GENERATIONS 를 넘으면 그것으로 자른다.
    @Value("${quvi.pipeline.generations:1}")
    private int generations = 1;
    // 실행 하나의 Stream 하나가 읽을 수 있게 남기는 격리 레코드의 상한 — 넘는 것은 세기만 한다(DP-I7).
    @Value("${quvi.pipeline.quarantine-keep-per-stream:1000}")
    private int quarantineKeep = 1000;
    // 실행 하나가 한꺼번에 하는 받기 수 — Stream 과 조각 모두(DP-I21).
    @Value("${quvi.pipeline.run-fetch-parallelism:4}")
    private int fetchParallelism = 4;
    // Stream 하나가 받을 수 있는 레코드 수 — 닿으면 일부를 싣지 않고 실패한다(DP-I21).
    @Value("${quvi.pipeline.stream-max-rows:5000000}")
    private long streamMaxRows = 5_000_000L;
    // 다른 Stream 의 칸에서 읽은 값 수 — 값마다 한 번 부르니 원천을 부르는 수의 상한이다. 넘으면 받지 않고 실패한다(DP-I21).
    @Value("${quvi.pipeline.stream-max-values:1000}")
    private int streamMaxValues = 1000;

    public PipelineRunner(PipelineRepository pipelines, PipelineRunRepository runs,
                          PipelineRunStreamRepository runStreams, PipelineQuarantineRepository quarantines,
                          PipelineObjectRepository objects, DbSourceRepository dbSources, PipelineDefinitionStore store,
                          PipelineCursorStore cursors, EgressHttpClient http, DbSourceFetcher dbFetcher,
                          TargetTableReader tableReader, PipelineTargetConnection targets, ProxyService proxy,
                          ObjectMapper json,
                          InstanceIdProvider instance,
                          @Value("${quvi.pipeline.concurrent-runs:2}") int concurrentRuns) {
        this.pipelines = pipelines;
        this.runs = runs;
        this.runStreams = runStreams;
        this.quarantines = quarantines;
        this.objects = objects;
        this.dbSources = dbSources;
        this.store = store;
        this.cursors = cursors;
        this.http = http;
        this.dbFetcher = dbFetcher;
        this.tableReader = tableReader;
        this.targets = targets;
        this.proxy = proxy;
        this.json = json;
        this.instance = instance;
        this.concurrentRuns = Math.max(1, Math.min(MAX_CONCURRENT_RUNS, concurrentRuns));
        this.executor = Executors.newFixedThreadPool(this.concurrentRuns, r -> {
            Thread t = new Thread(r, "pipeline-run");
            t.setDaemon(true);
            return t;
        });
    }

    // 실행의 앞뒤(자리 얻기·Operator·알림·의존·Audit Log)를 잇는 것들 — 받침 시험은 runOnce 만 돌려 이것 없이 만든다.
    @Autowired
    void wire(NamedLock namedLock, UserRoleService roles, DesignatedOperator designatedOperator, AuditLogService audit,
              PipelineNotifier notifier) {
        this.namedLock = namedLock;
        this.roles = roles;
        this.designatedOperator = designatedOperator;
        this.audit = audit;
        this.notifier = notifier;
    }

    // 올린 파일·값 표를 읽는 것 — HTTP·DB 원천만 도는 받침 시험은 이것 없이 만든다.
    @Autowired
    void setStoredSources(StoredSources storedSources) {
        this.storedSources = storedSources;
    }

    @PreDestroy
    void stop() {
        executor.shutdownNow();
    }

    public int generations() {
        return Math.max(0, Math.min(PipelineLoader.MAX_GENERATIONS, generations));
    }

    public int concurrentRuns() {
        return concurrentRuns;
    }

    int fetchParallelism() {
        return Math.max(1, Math.min(MAX_FETCH_PARALLELISM, fetchParallelism));
    }

    long streamMaxRows() {
        return Math.max(1, Math.min(MAX_STREAM_ROWS, streamMaxRows));
    }

    int streamMaxValues() {
        return Math.max(1, Math.min(MAX_STREAM_VALUES, streamMaxValues));
    }

    void setStreamMaxValues(int n) {
        this.streamMaxValues = n;
    }

    void setFetchParallelism(int n) {
        this.fetchParallelism = n;
    }

    void setStreamMaxRows(long n) {
        this.streamMaxRows = n;
    }

    /**
     * 실행이 무엇으로 시작했는가 — replay 의 원래 실행, replay·reset 의 Stream 하나, backfill 의 기간, 의존 실행의 앞 실행.
     * 비운 것은 해당이 없다.
     */
    public record RunSpec(PipelineRunTrigger trigger, String startedBy, Long replayOfRunId, String stream,
                          LocalDate periodFrom, LocalDate periodTo, Long upstreamRunId) {

        public static RunSpec of(PipelineRunTrigger trigger, String startedBy) {
            return new RunSpec(trigger, startedBy, null, null, null, null, null);
        }
    }

    /**
     * 실행을 WAITING 으로 세우고 실행 중 표시를 건 뒤 자리를 나눈다. 같은 Pipeline 의 실행이 이미 WAITING·RUNNING 이면 아무것도 하지
     * 않고 비어 있다.
     */
    public Optional<Long> start(Long pipelineId, RunSpec spec) {
        PipelineRun replayOf = spec.replayOfRunId() == null ? null : runs.findById(spec.replayOfRunId()).orElse(null);
        LocalDate today = LocalDate.now(ProductZone.ZONE);
        LocalDate runDate = replayOf != null ? replayOf.getRunDate() : spec.periodTo() != null ? spec.periodTo() : today;
        LocalDate from = spec.periodFrom() != null ? spec.periodFrom()
                : replayOf != null && replayOf.getPeriodFrom() != null ? replayOf.getPeriodFrom() : runDate;
        LocalDate to = spec.periodTo() != null ? spec.periodTo()
                : replayOf != null && replayOf.getPeriodTo() != null ? replayOf.getPeriodTo() : runDate;
        LocalDateTime now = LocalDateTime.now();
        PipelineRun waiting = PipelineRun.builder().pipelineId(pipelineId).trigger(spec.trigger())
                .replayOfRunId(spec.replayOfRunId()).state(PipelineRunState.WAITING).runDate(runDate)
                .startedBy(spec.startedBy()).startedAt(now).upstreamRunId(spec.upstreamRunId())
                .targetStream(spec.stream()).periodFrom(from).periodTo(to).build();
        // WAITING 행과 실행 중 표시는 한 트랜잭션으로 함께 보인다 — 표시를 쥐기 전의 WAITING 이 보이면 자리 나누기가 그것을 올려
        // 같은 Pipeline 의 도는 실행 옆에서 돌린다. 자리 나누기와 같은 울타리 안에서 걸어 둘이 서로의 행을 기다리며 엇갈리지 않는다.
        Long runId = namedLock == null ? markWaiting(waiting, now)
                : namedLock.inLock(SchedulerLock.LOCK_PIPELINE, () -> markWaiting(waiting, now));
        if (runId == null) return Optional.empty();
        dispatch();
        return Optional.of(runId);
    }

    private Long markWaiting(PipelineRun waiting, LocalDateTime now) {
        PipelineRun run = runs.save(waiting);
        if (pipelines.markRunning(run.getPipelineId(), run.getPipelineRunId(), instance.get(), instance.bootId(), now)
                == 1) {
            return run.getPipelineRunId();
        }
        // 같은 트랜잭션 밖에서는 아무도 보지 못한 행이다 — 이미 도는 실행의 행이 아니다.
        runs.delete(run);
        return null;
    }

    /** 일정 시점이나 앞 Pipeline 의 성공이 도는 실행에 막혀 건너뛰었다 — 세고, SKIPPED 로 남긴다(DP-I5). */
    public void skip(Long pipelineId, PipelineRunTrigger trigger, Long upstreamRunId) {
        pipelines.countSkip(pipelineId);
        LocalDateTime now = LocalDateTime.now();
        runs.save(PipelineRun.builder().pipelineId(pipelineId).trigger(trigger).state(PipelineRunState.SKIPPED)
                .runDate(LocalDate.now(ProductZone.ZONE)).startedAt(now).endedAt(now).upstreamRunId(upstreamRunId)
                .failureReason("같은 Pipeline 의 실행이 기다리거나 도는 중이라 건너뛰었습니다.").build());
    }

    /**
     * WAITING 실행에 자리를 준다 — 배포 전체에서 RUNNING 이 상한보다 적은 만큼, 기다리기 시작한 차례로. 자리를 나누는 일은 instance
     * 사이의 울타리 안에서 하고, 얻은 실행은 이 instance 가 돈다.
     */
    public void dispatch() {
        if (namedLock == null) return;
        List<PipelineRun> promoted;
        try {
            promoted = namedLock.inLock(SchedulerLock.LOCK_PIPELINE, this::promoteWaiting);
        } catch (RuntimeException e) {
            log.warn("[pipeline] 기다리는 실행에 자리를 나누지 못함 — 다음 tick 이 다시 나눈다", e);
            return;
        }
        if (promoted == null) return;
        for (PipelineRun r : promoted) {
            executor.execute(() -> execute(r.getPipelineId(), r.getPipelineRunId()));
        }
    }

    List<PipelineRun> promoteWaiting() {
        long running = runs.countByState(PipelineRunState.RUNNING);
        List<PipelineRun> promoted = new ArrayList<>();
        for (PipelineRun w : runs.findByStateOrderByPipelineRunIdAsc(PipelineRunState.WAITING)) {
            if (running >= concurrentRuns) break;
            LocalDateTime now = LocalDateTime.now();
            // 실행 중 표시를 쥔 실행만 자리를 얻는다 — 쥐지 못한 WAITING 을 올리면 같은 Pipeline 의 실행 위에서 돈다(DP-I5).
            if (pipelines.claimOwner(w.getPipelineId(), w.getPipelineRunId(), instance.get(), instance.bootId(), now) != 1) {
                runs.close(w.getPipelineRunId(), List.of(PipelineRunState.WAITING), PipelineRunState.UNKNOWN,
                        "실행 중 표시를 쥐지 못한 채 기다리던 실행이라 닫았습니다.", now);
                continue;
            }
            if (runs.promote(w.getPipelineRunId(), PipelineRunState.WAITING, PipelineRunState.RUNNING, now) != 1) continue;
            promoted.add(w);
            running++;
        }
        return promoted;
    }

    void execute(Long pipelineId, Long runId) {
        PipelineRun run = runs.findById(runId).orElseThrow();
        Pipeline p = null;
        // 멈춘 것으로 닫힌 실행(UNKNOWN)은 이제 아무것도 막지 않는다 — 같은 Pipeline 의 새 실행이 같은 대상·임시 테이블을 쓴다.
        // 그래서 도는 쪽이 쪽마다, 바꿔 끼우기와 cursor 옮기기 전에 아직 RUNNING 인지 묻고, 아니면 그만둔다.
        Ownership owned = () -> runs.stateOf(runId).orElse(null) == PipelineRunState.RUNNING;
        try {
            if (!owned.held()) throw new PipelineRunFailure(Ownership.LOST);
            p = pipelines.findById(pipelineId)
                    .orElseThrow(() -> new PipelineRunFailure("Pipeline 이 지워졌습니다."));
            String identity = identityOf(p, run);
            PipelineRun replayOf = run.getReplayOfRunId() == null ? null : runs.findById(run.getReplayOfRunId())
                    .orElseThrow(() -> new PipelineRunFailure("replay 할 실행 " + run.getReplayOfRunId() + " 이(가) 없습니다."));
            runOnce(p, store.read(pipelineId), run, replayOf, new RunContext(identity, run.getTrigger(),
                    run.getTargetStream(), actorOf(p, run), owned));
            // 부름 상한에서 멈춘 Stream 이 있으면 runOnce 가 BUDGET_STOPPED 로 적어 두었다(DP-I28).
            if (run.getState() == PipelineRunState.RUNNING) run.setState(PipelineRunState.SUCCEEDED);
        } catch (PipelineRunFailure e) {
            fail(run, e.getMessage());
        } catch (RuntimeException e) {
            failUnexpected(run, e);
        } finally {
            run.setEndedAt(LocalDateTime.now());
            end(run);
            pipelines.clearRunning(pipelineId, runId);
            prune(pipelineId);
            after(p, run);
        }
    }

    /**
     * 실행의 끝을 적는다. 그 사이 UNKNOWN 으로 닫혔으면 덮지 않고 저장된 끝을 {@code run} 에 옮긴다. 던지지 않는다 — 끝을 적지 못해도
     * 부르는 쪽은 실행 중 표시를 풀어야 한다.
     */
    private void end(PipelineRun run) {
        try {
            if (writeEnd(run) == 1) return;
            runs.findById(run.getPipelineRunId()).ifPresent(stored -> {
                run.setState(stored.getState());
                run.setFailureReason(stored.getFailureReason());
                run.setErrorId(stored.getErrorId());
            });
            return;
        } catch (RuntimeException e) {
            // 사유·행 수 중 하나가 칸에 맞지 않았을 수 있다 — 정해진 짧은 문구로 한 번 더 적는다.
            Hidden h = hide("Pipeline " + run.getPipelineId() + " 실행 " + run.getPipelineRunId() + " 의 끝 저장", e);
            run.setState(PipelineRunState.FAILED);
            run.setFailureReason(h.reason());
            run.setErrorId(h.errorId());
        }
        try {
            writeEnd(run);
        } catch (RuntimeException e) {
            log.error("[pipeline] 실행 {} 의 끝을 적지 못함. 실행 중 표시는 푼다", run.getPipelineRunId(), e);
        }
    }

    private int writeEnd(PipelineRun run) {
        return runs.end(run.getPipelineRunId(), PipelineRunState.RUNNING, run.getState(), run.getEndedAt(),
                run.getFailureReason(), run.getErrorId(), run.getRowsFetched(), run.getRowsLoaded(),
                run.getRowsQuarantined(), run.getRowsFiltered(), run.getRowsRounded(), run.getRowsNulled(),
                run.getSlicesEmpty(), run.isRawKept());
    }

    // 사람이 누른 실행은 그 사람으로, 아무도 누르지 않은 실행은 Operator 로 나간다 — Operator 가 유효하지 않거나 System Admin 이
    // 아니면 받지 않는다(DP-I22). 역할 조회는 회수·만료된 계정도 지나간다 — 대상 테이블 읽기가 DB 원천 받기보다 먼저 나가니 여기서 묻는다.
    private String identityOf(Pipeline p, PipelineRun run) {
        if (run.getTrigger().pressed()) return run.getStartedBy();
        String operator = p.operator();
        String rejection = designatedOperator == null ? null : designatedOperator.rejectionFor(operator);
        if (rejection != null) throw new PipelineRunFailure(rejection);
        if (roles != null && !roles.rolesOfUserId(operator).contains(QuviRole.SYSTEM_ADMIN)) {
            throw new PipelineRunFailure("Operator '" + operator + "' 이(가) 더 이상 System Admin 이 아니어서 받지 않았습니다"
                    + " — System Admin 이 다른 Operator 로 정의를 저장합니다.");
        }
        return operator;
    }

    // 일정·의존 실행의 Audit Log 줄은 Pipeline 을 행위자로 적는다 — Operator 는 이 실행을 누르지 않았다.
    static String actorOf(Pipeline p, PipelineRun run) {
        return run.getTrigger().pressed() && run.getStartedBy() != null ? run.getStartedBy() : "pipeline:" + p.getName();
    }

    private void after(Pipeline p, PipelineRun run) {
        try {
            if (audit != null && p != null) {
                audit.recordAs(actorOf(p, run), "pipeline.run", "pipeline:" + p.getPipelineId(),
                        run.getState() == PipelineRunState.SUCCEEDED, run.getFailureReason(),
                        "run=" + run.getPipelineRunId() + " trigger=" + run.getTrigger() + " state=" + run.getState()
                                + " fetched=" + run.getRowsFetched() + " loaded=" + run.getRowsLoaded()
                                + (run.getErrorId() == null ? "" : " errorId=" + run.getErrorId()));
            }
            if (notifier != null) notifier.afterRun(p, run);
            if (p != null && run.getState() == PipelineRunState.SUCCEEDED) {
                pipelines.clearStaleNotified(p.getPipelineId());
                startDownstream(p, run);
            }
        } catch (RuntimeException e) {
            log.warn("[pipeline] 실행 {} 의 뒷일 실패", run.getPipelineRunId(), e);
        }
        dispatch();
    }

    /** 앞 Pipeline 의 실행이 SUCCEEDED 로 끝났다 — 그 뒤에 도는 켜진 Pipeline 을 한 번씩 돌린다(DP-I17). */
    void startDownstream(Pipeline upstream, PipelineRun run) {
        for (Pipeline d : pipelines.findByUpstreamPipelineId(upstream.getPipelineId())) {
            if (!d.isEnabled()) continue;
            RunSpec spec = new RunSpec(PipelineRunTrigger.DEPENDENCY, null, null, null, null, null,
                    run.getPipelineRunId());
            if (start(d.getPipelineId(), spec).isEmpty()) {
                skip(d.getPipelineId(), PipelineRunTrigger.DEPENDENCY, run.getPipelineRunId());
            }
        }
    }

    /**
     * 실행이 누구로 나가고 무엇을 도는가.
     *
     * @param identity DB 원천의 문장과 gateway 암호화를 부르는 신원 — 누른 사람이거나 Operator
     * @param stream   replay·reset 이 고른 Stream 하나, 아니면 null
     * @param actor    대상에 만들고 바꿔 끼운 일의 Audit Log 행위자
     * @param budget   이 실행의 부름 상한 — 정의가 상한을 두지 않았거나 replay 면 null
     * @param earlier  앞 실행들, 최근 것부터 — 상한에서 멈춘 Stream 의 조각을 이어 받을 곳(DP-I28)
     * @param inRun    이 실행이 도는 Stream 들의 기록, table 이름별 — 레코드 간 변환이 다른 Stream 의 원본을 읽는 곳(DP-I32)
     */
    record RunContext(String identity, PipelineRunTrigger trigger, String stream, String actor, Ownership owned,
                      CallBudget budget, List<PipelineRun> earlier, Map<String, PipelineRunStream> inRun) {

        RunContext(String identity, PipelineRunTrigger trigger, String stream, String actor, Ownership owned,
                   CallBudget budget, List<PipelineRun> earlier) {
            this(identity, trigger, stream, actor, owned, budget, earlier, Map.of());
        }

        RunContext(String identity, PipelineRunTrigger trigger, String stream, String actor, Ownership owned) {
            this(identity, trigger, stream, actor, owned, null, List.of());
        }

        RunContext withInRun(Map<String, PipelineRunStream> streams) {
            return new RunContext(identity, trigger, stream, actor, owned, budget, earlier, streams);
        }

        RunContext(String identity, PipelineRunTrigger trigger, String stream, String actor) {
            this(identity, trigger, stream, actor, Ownership.ALWAYS);
        }

        RunContext withContinuation(CallBudget callBudget, List<PipelineRun> earlierRuns) {
            return new RunContext(identity, trigger, stream, actor, owned, callBudget, earlierRuns, inRun);
        }

        static RunContext of(String identity, PipelineRunTrigger trigger) {
            return new RunContext(identity, trigger, null, null);
        }

        void stillOwned() {
            if (!owned.held()) throw new PipelineRunFailure(Ownership.LOST);
        }
    }

    /** 이 실행이 아직 RUNNING 인가 — 부를 때마다 저장된 상태를 다시 읽는다. */
    @FunctionalInterface
    interface Ownership {
        Ownership ALWAYS = () -> true;
        String LOST = "멈춘 것으로 정리된 실행이라 그만둡니다.";

        boolean held();
    }

    /** replay 이면 원본을 쓸 실행 — 받침 시험이 부르는 짧은 길이다. */
    void runOnce(Pipeline p, PipelineDefinition def, PipelineRun run, PipelineRun replayOf) {
        runOnce(p, def, run, replayOf, RunContext.of(p.operator(),
                replayOf != null ? PipelineRunTrigger.REPLAY : PipelineRunTrigger.RUN_NOW));
    }

    /** Stream 을 차례마다 나란히 싣는다(DP-I21). 실패한 Stream 이 있으면 실은 행 수를 적은 뒤 그 이유들로 던진다. */
    void runOnce(Pipeline p, PipelineDefinition def, PipelineRun run, PipelineRun replayOf, RunContext given) {
        boolean budgeted = replayOf == null && p.getSourceKind() == PipelineSourceKind.HTTP && def.http() != null
                && def.http().hasCallBudget();
        RunContext started = budgeted
                ? given.withContinuation(new CallBudget(def.http().callBudget()), earlierRuns(p, run))
                : given;
        DbSource target = loadableTarget(p.getTargetDbSourceId());
        TargetDialect dialect = TargetDialect.of(target.getDbType())
                .orElseThrow(() -> new PipelineRunFailure(target.getDbType() + " 에는 Pipeline 이 싣지 않습니다."));
        List<Stream> streams = def.streamsOrEmpty();
        if (streams.isEmpty()) throw new PipelineRunFailure("정의에 Stream 이 없습니다.");
        RunContext ctx = started;
        if (replayOf != null && !replayOf.isRawKept()) {
            throw new PipelineRunFailure("실행 " + replayOf.getPipelineRunId() + " 의 원본이 남아 있지 않습니다.");
        }
        if (replayOf == null) run.setRawKept(true);
        List<String> failures = Collections.synchronizedList(new ArrayList<>());
        List<PipelineRunStream> results = new ArrayList<>();
        List<Stream> chosen = new ArrayList<>();
        for (Stream s : streams) {
            if (ctx.stream() != null && !ctx.stream().equals(s.table())) continue;
            PipelineRunStream rs = runStreams.save(PipelineRunStream.builder().pipelineRunId(run.getPipelineRunId())
                    .pipelineId(p.getPipelineId()).streamTable(s.table()).state(PipelineRunState.RUNNING)
                    .startedAt(LocalDateTime.now()).build());
            String refused = refusalFor(ctx.trigger(), s);
            if (refused != null) {
                // replay·backfill 이 고르지 않은 Stream 이 그 Sync Mode 로는 돌 수 없다 — 그 Stream 만 건너뛴다(DP-C5).
                rs.setState(PipelineRunState.SKIPPED);
                rs.setFailureReason(refused);
                rs.setEndedAt(LocalDateTime.now());
                runStreams.save(rs);
                continue;
            }
            results.add(rs);
            chosen.add(s);
        }
        if (chosen.isEmpty()) throw new PipelineRunFailure("이 실행이 돌 Stream 이 없습니다.");
        Semaphore fetches = new Semaphore(fetchParallelism());
        ExecutorService slices = fetchParallelism() > 1 ? Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "pipeline-slice");
            t.setDaemon(true);
            return t;
        }) : null;
        Map<String, PipelineRunStream> byTable = new HashMap<>();
        for (int i = 0; i < chosen.size(); i++) byTable.put(chosen.get(i).table(), results.get(i));
        RunContext running = ctx.withInRun(byTable);
        try {
            for (List<Integer> wave : waves(chosen, replayOf == null)) {
                List<Integer> going = new ArrayList<>();
                for (int i : wave) {
                    List<String> froms = replayOf == null ? valuesFromIn(chosen.get(i), byTable) : List.of();
                    String missed = froms.stream().filter(f -> byTable.get(f).getState() != PipelineRunState.SUCCEEDED)
                            .findFirst().orElse(null);
                    String unread = missed != null || replayOf != null ? null : recordsMissed(chosen.get(i), chosen, byTable);
                    if (missed == null && unread == null) {
                        going.add(i);
                        continue;
                    }
                    // 이번 실행이 새로 하려다 못 한 값 목록 대신 직전 테이블을 쓰면 한 실행이 두 시점을 섞는다 — 받지 않는다.
                    PipelineRunStream rs = results.get(i);
                    rs.setState(PipelineRunState.SKIPPED);
                    rs.setFailureReason(missed != null
                            ? "값을 읽을 Stream " + missed + " 이(가) 이번 실행에서 싣지 못해 받지 않습니다."
                            : "레코드를 읽을 Stream " + unread + " 이(가) 이번 실행에서 받지 못했거나 싣지 못해 싣지 않습니다.");
                    rs.setEndedAt(LocalDateTime.now());
                    if (ctx.owned().held()) runStreams.save(rs);
                }
                runWave(p, def, target, dialect, chosen, results, going, run, replayOf, running, fetches, slices,
                        failures);
            }
        } finally {
            if (slices != null) slices.shutdownNow();
        }
        long loaded = 0;
        long fetched = 0;
        long quarantined = 0;
        long filtered = 0;
        long rounded = 0;
        long nulled = 0;
        long slicesEmpty = 0;
        for (PipelineRunStream rs : results) {
            loaded += rs.getRowsLoaded() == null ? 0 : rs.getRowsLoaded();
            fetched += rs.getRowsFetched() == null ? 0 : rs.getRowsFetched();
            quarantined += rs.getRowsQuarantined() == null ? 0 : rs.getRowsQuarantined();
            filtered += rs.getRowsFiltered() == null ? 0 : rs.getRowsFiltered();
            rounded += rs.getRowsRounded() == null ? 0 : rs.getRowsRounded();
            nulled += rs.getRowsNulled() == null ? 0 : rs.getRowsNulled();
            slicesEmpty += rs.getSlicesEmpty() == null ? 0 : rs.getSlicesEmpty();
        }
        run.setRowsLoaded(loaded);
        run.setRowsFetched(fetched);
        run.setRowsQuarantined(quarantined);
        run.setRowsFiltered(filtered);
        run.setRowsRounded(rounded);
        run.setRowsNulled(nulled);
        run.setSlicesEmpty(slicesEmpty);
        if (!failures.isEmpty()) throw new PipelineRunFailure(String.join(" / ", failures));
        List<String> stopped = results.stream().filter(rs -> rs.getState() == PipelineRunState.BUDGET_STOPPED)
                .map(PipelineRunStream::getStreamTable).toList();
        if (!stopped.isEmpty()) {
            run.setState(PipelineRunState.BUDGET_STOPPED);
            run.setFailureReason(cut("Stream " + String.join(", ", stopped) + " 이(가) 부름 상한(" + ctx.budget().limit()
                    + "번)에 닿아 받기를 멈췄습니다 — 받은 조각은 남겼고 다음 실행이 이어 받습니다."));
        }
    }

    private DbSource loadableTarget(Long dbSourceId) {
        DbSource target = dbSources.findById(dbSourceId)
                .orElseThrow(() -> new PipelineRunFailure("대상 DB Source 가 없습니다."));
        if (!target.isActive()) {
            throw new PipelineRunFailure("대상 DB Source 가 비활성이라 싣지 않습니다 — System Admin 이 그 DB Source 를 다시 활성화합니다.");
        }
        if (!Boolean.TRUE.equals(target.getWritesEnabled()) || target.transport() != DbTransport.JDBC) {
            throw new PipelineRunFailure("대상 DB Source 가 쓰기를 허용하지 않습니다 — System Admin 이 그 DB Source 의 쓰기를 켭니다.");
        }
        return target;
    }

    /**
     * 대상에 나가는 실행마다 그 직전에 부른다 — 실행을 시작할 때 읽은 사본으로 나가면 그 사이 저장된 수정·비활성화를 건너뛰어 옛 접속
     * 정보로 풀이 다시 선다.
     *
     * @param started 실행을 시작할 때 읽은 대상
     */
    private DbSource storedTarget(DbSource started) {
        DbSource stored = loadableTarget(started.getId());
        // cursor 와 값 조각은 앞서 읽은 데이터베이스의 것이다 — 남은 싣기만 다른 데이터베이스로 가면 늘어난 몫만 실린 테이블이 남는다.
        if (!stored.sameTarget(started)) {
            throw new PipelineRunFailure("실행 중에 대상 DB Source 가 다른 데이터베이스를 가리키게 바뀌어 싣지 않습니다"
                    + " — 다시 실행하면 바뀐 곳에 싣습니다.");
        }
        return stored;
    }

    // 상한에서 멈춘 Stream 의 조각을 이어 받을 앞 실행들 — 원본이 남은 실행만, 최근 것부터(DP-I28). 최근 몇 실행으로 먼저 자르지 않는다:
    // 원본이 없는 SKIPPED 실행이 그 자리를 채워 이어 받을 실행을 밀어낸다. 원본이 남은 실행의 수는 prune 이 묶는다.
    List<PipelineRun> earlierRuns(Pipeline p, PipelineRun run) {
        return runs.findByPipelineIdAndRawKeptOrderByStartedAtDescPipelineRunIdDesc(p.getPipelineId(), true).stream()
                .filter(r -> !r.getPipelineRunId().equals(run.getPipelineRunId()) && !r.getState().occupies())
                .toList();
    }

    // 이 Stream 이 상한에서 멈추고 끝까지 받은 조각의 표시가 남은 앞 실행들, 최근 것부터.
    private List<Long> carriersOf(RunContext ctx, String table) {
        List<Long> out = new ArrayList<>();
        for (PipelineRun r : ctx.earlier()) {
            Long id = r.getPipelineRunId();
            boolean stopped = runStreams.findByPipelineRunIdOrderByPipelineRunStreamIdAsc(id).stream()
                    .anyMatch(x -> table.equals(x.getStreamTable()) && x.getState() == PipelineRunState.BUDGET_STOPPED);
            if (stopped && store.hasSliceMarks(id, table)) out.add(id);
        }
        return out;
    }

    private void runWave(Pipeline p, PipelineDefinition def, DbSource target, TargetDialect dialect, List<Stream> chosen,
                         List<PipelineRunStream> results, List<Integer> wave, PipelineRun run, PipelineRun replayOf,
                         RunContext ctx, Semaphore fetches, ExecutorService slices, List<String> failures) {
        int parallelism = Math.min(fetchParallelism(), wave.size());
        if (parallelism <= 1) {
            for (int i : wave) {
                oneStream(p, def, target, dialect, chosen.get(i), run, replayOf, ctx, results.get(i), fetches, slices,
                        failures);
            }
            return;
        }
        ExecutorService pool = Executors.newFixedThreadPool(parallelism, r -> {
            Thread t = new Thread(r, "pipeline-stream");
            t.setDaemon(true);
            return t;
        });
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int i : wave) {
                Stream s = chosen.get(i);
                PipelineRunStream rs = results.get(i);
                futures.add(pool.submit(() -> oneStream(p, def, target, dialect, s, run, replayOf, ctx, rs, fetches,
                        slices, failures)));
            }
            for (Future<?> f : futures) await(f);
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * 받는 차례 — 값을 이 실행이 도는 다른 Stream 의 테이블에서 읽는 Stream 은 그 Stream 의 차례 뒤에 둔다. 저장이 고리를 거절해(DP-C3)
     * 늘 끝난다. replay 는 받지 않으니 모두 한 차례다.
     *
     * @return {@code chosen} 의 자리들, 차례마다
     */
    static List<List<Integer>> waves(List<Stream> chosen, boolean fetches) {
        Map<String, Stream> byTable = new HashMap<>();
        for (Stream s : chosen) byTable.put(s.table(), s);
        List<List<Integer>> out = new ArrayList<>();
        Set<String> done = new HashSet<>();
        List<Integer> left = new ArrayList<>();
        for (int i = 0; i < chosen.size(); i++) left.add(i);
        while (!left.isEmpty()) {
            List<Integer> wave = new ArrayList<>();
            for (int i : left) {
                if (!fetches || done.containsAll(valuesFromIn(chosen.get(i), byTable))
                        && done.containsAll(recordsFromIn(chosen.get(i), byTable))) wave.add(i);
            }
            if (wave.isEmpty()) throw new PipelineRunFailure("Stream 이 서로의 칸이나 레코드를 읽어 어느 것도 먼저 받을 수 없습니다.");
            for (int i : wave) done.add(chosen.get(i).table());
            left.removeAll(wave);
            out.add(wave);
        }
        return out;
    }

    /** 값을 읽는 Stream 들 가운데 이 실행에 든 것의 table 이름 — 들지 않은 Stream 의 테이블은 지금 그대로 읽는다. */
    private static List<String> valuesFromIn(Stream s, Map<String, ?> inRun) {
        List<String> out = new ArrayList<>();
        for (Slicing slicing : s.valueReads()) {
            String from = slicing.valuesFrom().stream();
            if (inRun.containsKey(from) && !out.contains(from)) out.add(from);
        }
        return out;
    }

    /** 레코드 간 변환이 읽는 Stream 들 가운데 이 실행에 든 것의 table 이름 — 그 Stream 의 차례 뒤에 둔다. */
    private static List<String> recordsFromIn(Stream s, Map<String, ?> inRun) {
        List<String> out = new ArrayList<>();
        for (RecordStep step : s.recordStepsOrEmpty()) {
            if (step.readsOther() && inRun.containsKey(step.other()) && !out.contains(step.other())) out.add(step.other());
        }
        return out;
    }

    /**
     * 레코드를 읽을 Stream 이 읽을 것을 내지 못했는가(DP-I32 행 3) — 이번 실행의 레코드로 읽는 Stream 은 끝까지 받았어야 하고, 테이블로
     * 읽는 Stream(증분)은 이번 실행에 실었어야 한다. 없으면 null.
     */
    private static String recordsMissed(Stream s, List<Stream> chosen, Map<String, PipelineRunStream> byTable) {
        Map<String, Stream> streams = new HashMap<>();
        for (Stream c : chosen) streams.put(c.table(), c);
        for (String from : recordsFromIn(s, byTable)) {
            PipelineRunStream read = byTable.get(from);
            boolean table = StreamRecords.readsTable(streams.get(from), true);
            if (table ? read.getState() != PipelineRunState.SUCCEEDED : !read.isRawComplete()) return from;
        }
        return null;
    }

    /** 이 시작 종류로는 그 Stream 을 돌릴 수 없는 까닭 — 없으면 null(DP-C5). */
    static String refusalFor(PipelineRunTrigger trigger, Stream s) {
        SyncMode mode = s.syncModeOrDefault();
        if ((trigger == PipelineRunTrigger.REPLAY || trigger == PipelineRunTrigger.BACKFILL) && mode == SyncMode.HISTORY) {
            return "history Stream 은 앞으로만 나아가 replay·backfill 하지 않습니다.";
        }
        if (trigger == PipelineRunTrigger.BACKFILL && mode == SyncMode.FULL_REFRESH_OVERWRITE) {
            return "full refresh overwrite Stream 을 지난 기간으로 채우면 오늘의 테이블이 지난 기간으로 바뀌어 backfill 하지 않습니다.";
        }
        if (trigger == PipelineRunTrigger.RESET && mode != SyncMode.INCREMENTAL_APPEND
                && mode != SyncMode.INCREMENTAL_DEDUP) {
            return "reset 은 incremental append·incremental dedup Stream 만 합니다.";
        }
        return null;
    }

    private static void await(Future<?> f) {
        try {
            f.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PipelineRunFailure("실행이 중단되었습니다.");
        } catch (ExecutionException e) {
            // oneStream 은 자기 실패를 적고 던지지 않는다 — 여기 오는 것은 적지도 못한 실패다.
            throw new PipelineRunFailure("Stream 을 돌리지 못했습니다: " + hide("Pipeline Stream", e.getCause()).reason());
        }
    }

    private void oneStream(Pipeline p, PipelineDefinition def, DbSource target, TargetDialect dialect, Stream s,
                           PipelineRun run, PipelineRun replayOf, RunContext ctx, PipelineRunStream rs,
                           Semaphore fetches, ExecutorService slices, List<String> failures) {
        try {
            runStream(p, def, target, dialect, s, run, replayOf, ctx, rs, fetches, slices);
            rs.setState(PipelineRunState.SUCCEEDED);
        } catch (CallBudgetReached e) {
            // 실패가 아니다 — 받은 조각은 원본에 남았고 Stream 의 대상은 그대로다(DP-I28).
            rs.setState(PipelineRunState.BUDGET_STOPPED);
            rs.setFailureReason(cut(e.getMessage()));
        } catch (PipelineRunFailure e) {
            failStream(p, rs, e.getMessage(), null, failures);
        } catch (SQLException | RuntimeException e) {
            Hidden h = hide("Pipeline " + p.getPipelineId() + " Stream " + rs.getStreamTable(), e);
            failStream(p, rs, h.reason(), h.errorId(), failures);
        } finally {
            rs.setEndedAt(LocalDateTime.now());
            // 닫힌 실행의 Stream 은 UNKNOWN 으로 남긴다.
            if (ctx.owned().held()) runStreams.save(rs);
        }
    }

    /** @param hiddenErrorId 원문을 ERROR 줄에 남기고 사유를 정해진 문구로 바꾼 실패의 오류 ID — 실행이 쓴 거절이면 null */
    private static void failStream(Pipeline p, PipelineRunStream rs, String reason, String hiddenErrorId,
                                   List<String> failures) {
        String errorId = hiddenErrorId;
        if (errorId == null) {
            errorId = AgentExceptions.newReferenceId();
            log.info("[pipeline] Pipeline {} Stream {} 실패 (errorId={}): {}", p.getPipelineId(), rs.getStreamTable(),
                    errorId, reason);
        }
        rs.setState(PipelineRunState.FAILED);
        rs.setFailureReason(cut(reason));
        rs.setErrorId(errorId);
        failures.add("Stream " + rs.getStreamTable() + ": " + reason);
    }

    private void runStream(Pipeline p, PipelineDefinition def, DbSource target, TargetDialect dialect, Stream s,
                           PipelineRun run, PipelineRun replayOf, RunContext ctx, PipelineRunStream rs,
                           Semaphore fetches, ExecutorService slices) throws SQLException {
        Long pid = p.getPipelineId();
        Long runId = run.getPipelineRunId();
        String schema = p.getTargetSchema();
        String table = s.table();
        SyncMode mode = s.syncModeOrDefault();
        // 저장 뒤 DB Source 의 종류가 바뀌었을 수 있다 — 트랜잭션 없이 지우고 넣다 실패하면 곁의 새 테이블이 반쯤 바뀐다.
        if (mode != SyncMode.FULL_REFRESH_OVERWRITE && !dialect.transactionalDml()) {
            throw new PipelineRunFailure("이 대상은 쓰기를 한 트랜잭션에 묶지 못해 full refresh overwrite 만 실을 수 있습니다.");
        }
        boolean reset = ctx.trigger() == PipelineRunTrigger.RESET;
        boolean backfill = ctx.trigger() == PipelineRunTrigger.BACKFILL;
        // replay·backfill 은 cursor 를 옮기지 않는다 — reset 만 지우고 다시 센다(DP-I13).
        boolean movesCursor = replayOf == null && !backfill;
        // 레코드를 JSON 문서로 받는 원천 — DB 원천만 행의 JSON 줄이다.
        boolean fromHttp = p.getSourceKind() != PipelineSourceKind.DB;
        HttpSource src = p.getSourceKind() == PipelineSourceKind.HTTP ? PipelineStreams.http(def.http(), s) : null;
        String recordsPath = PipelineStreams.recordsPath(p.getSourceKind(), src, s);
        PipelineObjectRegistry registry = new PipelineObjectRegistry(objects, target.getId(), pid, p.getName(), table,
                created -> created(ctx, p, created), adopted -> adopted(ctx, p, adopted),
                dropped -> dropped(ctx, p, runId, dropped));
        ShapeChanges known = store.readShape(pid, table);
        List<Column> columns = widened(RecordTransformer.loaded(s.columnsOrEmpty()), known);
        Column cursorColumn = s.hasCursor() ? find(columns, s.cursorColumn()) : null;
        boolean keepsCursor = mode.keepsCursor(s.hasCursor());
        // 기간으로 받는 요청은 처음부터 받아도 이번 기간뿐이다 — key 가 없는 Stream 이 그것으로 다시 채우면 backfill 한 행을 잃는다.
        boolean refill = movesCursor && keepsCursor && cursors.needsRefill(pid, table)
                && (mode.keyed() || !PipelineStreams.asksByPeriod(def, p.getSourceKind(), s));

        // ── 원본 ──
        int pages;
        Long rawRun;
        List<Long> carriers = List.of();
        Set<String> sliceKeys = new HashSet<>();
        String cursorFrom = null;
        if (replayOf != null) {
            rawRun = replayOf.getPipelineRunId();
            List<PipelineRunStream> prior = runStreams.findByPipelineRunIdOrderByPipelineRunStreamIdAsc(rawRun);
            PipelineRunStream same = prior.stream()
                    .filter(x -> table.equals(x.getStreamTable())).findFirst()
                    .orElseThrow(() -> new PipelineRunFailure("실행 " + rawRun + " 에 이 Stream 의 원본이 없습니다."));
            // 받기가 중간에 멈춘 원본을 실으면 통째 덮어쓰기가 테이블을 그 일부로 바꾼다(DP-I8·DP-I21).
            if (!same.isRawComplete()) {
                throw new PipelineRunFailure("실행 " + rawRun + " 은(는) 이 Stream 의 원본을 끝까지 받지 못해 replay 하지 않습니다.");
            }
            pages = same.getRawPages();
        } else {
            // 다시 채울 표시는 reset 도 적재가 끝나야 지운다 — 먼저 지우고 실패하면 일부만 있는 테이블에서 이어 간다.
            if (reset && keepsCursor && !refill) cursors.clear(pid, table);
            if (cursorColumn != null && !reset && !backfill && !refill) {
                cursorFrom = startingCursor(target, dialect, registry, schema, s, cursorColumn, keepsCursor, pid,
                        ctx.identity(), runId);
            } else if (cursorColumn != null) {
                cursorFrom = PipelineCursorStore.normalized(cursorColumn, blankToNull(s.cursorInitial()));
            }
            RunVariables vars = PipelineCursorStore.carry(new RunVariables(run.getRunDate(), null, null,
                    run.getPeriodFrom() == null ? run.getRunDate() : run.getPeriodFrom(),
                    run.getPeriodTo() == null ? run.getRunDate() : run.getPeriodTo(), null, null, null), cursorColumn,
                    cursorFrom);
            boolean firstWithRecords = s.slicings().stream().anyMatch(Slicing::stopsAtFirstWithRecords);
            RawKeeper raw = new RawKeeper(runId, table, rs, ctx, firstWithRecords ? fromHttp : null, recordsPath);
            carriers = src != null && ctx.budget() != null ? carriersOf(ctx, table) : List.of();
            List<Long> from = carriers;
            List<RunVariables> parts = partsOf(target, dialect, registry, schema, def, s, vars, ctx.identity(), runId);
            if (!carriers.isEmpty()) {
                for (RunVariables part : parts) sliceKeys.add(HttpSourceFetcher.sliceKey(src, part));
            }
            boolean stopped = false;
            if (firstWithRecords) {
                // 적은 차례로 하나씩 — 나란히 받으면 멈출 값 뒤의 값도 이미 불렀다.
                for (RunVariables part : parts) {
                    try {
                        if (fetchPart(p, def, s, src, part, ctx, raw, from, fetches)) break;
                    } catch (CallBudgetReached e) {
                        // 이 값에 레코드가 있는지 모른다 — 뒤의 값을 옮겨 오면 앞선 날을 건너뛴다.
                        stopped = true;
                        break;
                    }
                }
            } else if (parts.size() == 1 || slices == null) {
                for (RunVariables part : parts) {
                    try {
                        fetchPart(p, def, s, src, part, ctx, raw, from, fetches);
                    } catch (CallBudgetReached e) {
                        // 남은 조각도 이어 받을 것이 있으면 옮겨 둔다 — 부르지 않고 앞 실행에서 가져오는 조각이다.
                        stopped = true;
                    }
                }
            } else {
                List<Future<?>> futures = new ArrayList<>();
                for (RunVariables part : parts) {
                    futures.add(slices.submit(() -> fetchPart(p, def, s, src, part, ctx, raw, from, fetches)));
                }
                // 조각 하나가 실패하면 Stream 이 실패한다 — 남은 조각은 끊는다. 부름 상한은 실패가 아니라, 나머지가 끝나길 기다린다.
                try {
                    for (Future<?> f : futures) {
                        try {
                            f.get();
                        } catch (ExecutionException e) {
                            if (!(e.getCause() instanceof CallBudgetReached)) throw e;
                            stopped = true;
                        }
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new PipelineRunFailure("실행이 중단되었습니다.");
                } catch (ExecutionException e) {
                    futures.forEach(f -> f.cancel(true));
                    Throwable cause = e.getCause();
                    throw cause instanceof PipelineRunFailure f ? f
                            : new PipelineRunFailure("조각 하나를 받지 못했습니다: " + hide("Pipeline Stream " + table + " 조각",
                            cause).reason(), cause);
                }
            }
            pages = raw.pages();
            rawRun = runId;
            if (stopped) {
                rs.setRawPages(pages);
                throw new CallBudgetReached(ctx.budget().limit());
            }
            rs.setRawComplete(true);
        }
        rs.setRawPages(pages);

        boolean stepped = !s.recordStepsOrEmpty().isEmpty();
        SourceShape shape = new SourceShape(json, s, columns, fromHttp, recordsPath,
                fromHttp ? null : store.readResultColumns(rawRun, table),
                stepped ? RecordStepChecks.fieldsOf(s, !fromHttp) : null);

        // ── 레코드 간 변환(DP-I31) — 모양과 싣기가 단계를 거친 레코드를 본다 ──
        StepRun stepRun = null;
        if (stepped) {
            StreamRecords others = new StreamRecords(json, store, p.getSourceKind(), def, s, runId, rawRun,
                    replayOf != null, ctx.inRun().keySet(),
                    replayOf == null ? ctx.inRun()::get : replayStreams(rawRun)::get,
                    other -> tableRows(target, dialect, registry, schema, def, other, ctx.identity(), runId),
                    streamMaxRows());
            stepRun = runSteps(s, rawRun, pages, fromHttp, recordsPath,
                    columns.stream().anyMatch(Column::carriesSliceValue), others, shape, ctx);
        }

        // ── 모양(DP-I14) ──
        if (stepRun == null) {
            for (int page = 1; page <= pages; page++) shape.page(raw(rawRun, table, page), page);
        } else {
            shape.records(stepRun.rows().stream().map(StepRow::node).toList());
        }
        SourceShape.Verdict verdict = shape.verdict(s.policyOrStop());
        List<String> added = new ArrayList<>(verdict.added());
        added.removeAll(known.addedOrEmpty());
        if (!added.isEmpty() || !verdict.widened().isEmpty()) {
            store.writeShape(pid, table, known.plus(added, verdict.widened()));
        }
        if (verdict.failure() != null) throw new PipelineRunFailure(verdict.failure());
        List<Column> effective = verdict.columns();

        // ── 바꾸기·격리·암호화 ──
        Set<String> required = new LinkedHashSet<>(s.keyColumnsOrEmpty());
        if (s.hasCursor()) required.add(s.cursorColumn());
        List<ChildSpec> childSpecs = RecordTransformer.flatten(s.childrenOrEmpty());
        RecordTransformer transformer = new RecordTransformer(json, effective, required, childSpecs, recordsPath,
                s.rowFilter(), s.readsBlankTextAsNull(), !fromHttp);
        Column effectiveCursor = s.hasCursor() ? find(effective, s.cursorColumn()) : null;
        int cursorIndex = effectiveCursor == null ? -1 : effective.indexOf(effectiveCursor);
        boolean filterPastCursor = mode == SyncMode.INCREMENTAL_APPEND && replayOf == null && !backfill && !reset
                && cursorFrom != null;
        long[] fetched = {stepRun == null ? 0 : stepRun.fetched()};
        long[] quarantined = {0};
        long[] filtered = {stepRun == null ? 0 : stepRun.filtered()};
        long[] rounded = {0};
        long[] nulled = {0};
        String[] largest = {null};
        String[] smallest = {null};
        int maxCount = s.quarantineMaxCount() == null ? 0 : Math.max(0, s.quarantineMaxCount());
        long rowCap = streamMaxRows();
        Encryption encryption = new Encryption(effective, childSpecs, ctx.identity(), "pipeline-run-" + runId);
        String fromCursor = cursorFrom;
        boolean carriesValue = effective.stream().anyMatch(Column::carriesSliceValue);
        PipelineLoader.QuarantinedKeys quarantinedKeys = new PipelineLoader.QuarantinedKeys();
        // 받은 쪽 하나(레코드 간 변환이 있으면 변환을 거친 한 묶음)의 격리·한도·cursor·넘침을 센다.
        Function<RecordTransformer.Page, List<Record>> accept = result -> {
            for (Bad bad : result.bad()) {
                quarantinedKeys.add(bad.key());
                if (++quarantined[0] <= quarantineKeep) quarantine(pid, runId, table, bad);
            }
            // 세는 한도는 넘는 순간 안다 — 나머지를 바꾸지 않고 멈춘다.
            if (quarantined[0] > maxCount) throw thresholdFailure(s, quarantined[0], fetched[0]);
            List<Record> kept = new ArrayList<>();
            for (Record r : result.records()) {
                if (cursorIndex >= 0) {
                    String v = RecordTransformer.textOf(r.values()[cursorIndex]);
                    if (filterPastCursor && !PipelineCursorStore.past(effectiveCursor, v, fromCursor)) {
                        continue;
                    }
                    largest[0] = PipelineCursorStore.larger(effectiveCursor, largest[0], v);
                    if (smallest[0] == null || PipelineCursorStore.past(effectiveCursor, smallest[0], v)) smallest[0] = v;
                }
                if (r.rounded()) rounded[0]++;
                if (r.nulledOut()) nulled[0]++;
                kept.add(r);
            }
            encryption.apply(kept);
            return kept;
        };
        Iterator<List<Record>> rows;
        if (s.recordStepsOrEmpty().isEmpty()) {
            rows = new Iterator<>() {
                int next = 1;

                @Override
                public boolean hasNext() {
                    return next <= pages;
                }

                @Override
                public List<Record> next() {
                    if (!hasNext()) throw new NoSuchElementException();
                    ctx.stillOwned();
                    int page = next++;
                    RecordTransformer.Page result = transformer.page(raw(rawRun, table, page), page, fromHttp,
                            carriesValue ? store.readPageValues(rawRun, table, page) : Map.of());
                    fetched[0] += result.fetched();
                    filtered[0] += result.filtered();
                    if (fetched[0] > rowCap) {
                        throw new PipelineRunFailure("받은 레코드가 Stream 하나의 상한(" + rowCap + "건)을 넘어 일부만 싣지 않고 실패로 끝냅니다.");
                    }
                    return accept.apply(result);
                }
            };
        } else {
            // 단계를 거친 레코드를 묶음으로 싣는다 — 단계가 격리한 것은 첫 묶음과 함께 센다.
            StepRun done = stepRun;
            rows = new Iterator<>() {
                int at;
                boolean first = true;

                @Override
                public boolean hasNext() {
                    return first || at < done.rows().size();
                }

                @Override
                public List<Record> next() {
                    if (!hasNext()) throw new NoSuchElementException();
                    ctx.stillOwned();
                    int to = Math.min(done.rows().size(), at + STEP_BATCH);
                    RecordTransformer.Page batch = transformer.stepRecords(done.rows().subList(at, to));
                    at = to;
                    List<Bad> bad = batch.bad();
                    if (first) {
                        first = false;
                        bad = new ArrayList<>(done.early());
                        bad.addAll(batch.bad());
                    }
                    return accept.apply(new RecordTransformer.Page(batch.records(), bad, 0, 0));
                }
            };
        }

        // ── 싣기 ──
        List<PipelineLoader.ChildTable> children = new ArrayList<>();
        for (ChildSpec c : childSpecs) children.add(new PipelineLoader.ChildTable(c.table(), c.depth(), c.columns()));
        PipelineLoader.Plan plan = new PipelineLoader.Plan(mode, schema, table, effective, s.keyColumnsOrEmpty(),
                s.hasCursor() ? s.cursorColumn() : null,
                mode == SyncMode.FULL_REFRESH_APPEND ? s.dateColumnOrDefault() : null, children,
                s.adopts() ? 0 : generations(), s.adopts(), s.policyOrStop() == SchemaChangePolicy.WIDEN);
        PipelineLoader.Context loadCtx = new PipelineLoader.Context(run.getRunDate(), runId,
                replacedRun(run, replayOf), LocalDateTime.now(),
                // key 가 없으면 처음부터 받은 레코드가 이미 있는 행과 겹쳐 두 번 실린다 — key 가 있으면 같은 key 의 행을 바꾼다.
                reset || refill && !mode.keyed(), quarantinedKeys);
        long[] swappedRows = {0};
        boolean cursorMoves = movesCursor && keepsCursor && effectiveCursor != null;
        String[] moved = {null};
        Map<Long, CursorSpan> loadedSpans = (replayOf != null || backfill) && mode == SyncMode.INCREMENTAL_APPEND
                && effectiveCursor != null
                ? cursorSpans(target, dialect, registry, schema, table, effectiveCursor, ctx.identity(), runId)
                : Map.of();
        PipelineLoader.BeforeSwap check = (newRows, previous) -> {
            ctx.stillOwned();
            refuseLoadedByAnotherRun(replayOf, loadCtx.carriedRunId(), effectiveCursor, smallest[0], largest[0],
                    loadedSpans);
            swappedRows[0] = newRows;
            // 옮길 cursor 가 칸에 들지 않으면 바꿔 끼우기 전에 멈춘다 — 바꾼 뒤에 저장이 실패하면 테이블은 새것인데 실행은 FAILED 다.
            if (cursorMoves) {
                moved[0] = reset ? largest[0] : PipelineCursorStore.larger(effectiveCursor, largest[0], fromCursor);
                if (Utf8Text.exceedsBytes(moved[0], PipelineCursor.VALUE_MAX_BYTES)) {
                    throw new PipelineRunFailure("cursor 칸 '" + effectiveCursor.name() + "' 의 가장 큰 값이 "
                            + PipelineCursor.VALUE_MAX_BYTES + " byte 를 넘어 cursor 로 둘 수 없으므로 바꿔 끼우지 않습니다.");
                }
            }
            double maxPercent = s.quarantineMaxPercent() == null ? 0 : s.quarantineMaxPercent();
            if (quarantined[0] > maxCount || fetched[0] > 0 && quarantined[0] * 100.0 / fetched[0] > maxPercent) {
                throw thresholdFailure(s, quarantined[0], fetched[0]);
            }
            Integer drop = s.rowDropLimitPercent();
            if (drop != null && previous != null && previous > 0 && newRows < previous * (100 - drop) / 100.0) {
                throw new PipelineRunFailure("새 테이블의 행 수 " + newRows + " 이(가) 바꿔 끼울 테이블의 " + previous
                        + " 보다 " + drop + "% 넘게 적어 바꿔 끼우지 않습니다.");
            }
        };
        try {
            Map<String, Long> familyRows = new HashMap<>();
            long loaded = targets.inTarget(storedTarget(target), LOAD, conn -> {
                PipelineLoader loader = new PipelineLoader(dialect, conn, registry);
                // cursor 를 옮기지 않는 replay·backfill 도 없어진 테이블을 새로 만든다 — 그 테이블에는 일부만 있으므로 다음 실행이 거기서 이어
                // 가지 않고 처음부터 받게 적어 둔다. 이어받은 테이블은 적재가 실패해도 만든 채 남으므로 만들기 전에 적는다(DP-I4).
                if (keepsCursor && !movesCursor) {
                    loader.putAsideBackBeforeCursor(schema, table);
                    if (!loader.exists(schema, table)) cursors.markRefill(pid, table, runId);
                }
                long n = loader.load(plan, loadCtx, rows, check);
                if (mode == SyncMode.HISTORY && !s.hasCursor() && quarantinedKeys.unread()) {
                    log.warn("[pipeline] 실행 {} Stream {} — 격리한 레코드의 key 를 읽지 못해 이번에 오지 않은 key 의 열린 행을 닫지 않음",
                            runId, table);
                }
                familyRows.putAll(loader.childRows());
                return n;
            });
            // 바꿔 끼우기 전에 센 새 테이블의 행 수가 Pipeline Object 의 행 수다(DP-I4) — 대상을 다시 훑지 않는다. 자식 테이블도 같은
            // 바꿔 끼우기로 실렸으니 함께 적는다.
            familyRows.put(table, swappedRows[0]);
            markLoaded(target.getId(), schema, familyRows);
            rs.setRowsLoaded(loaded);
            recordSwap(ctx, p, schema, table, loaded, s.adopts());
        } finally {
            rs.setRowsFetched(fetched[0]);
            rs.setRowsQuarantined(quarantined[0]);
            rs.setRowsFiltered(filtered[0]);
            rs.setRowsRounded(rounded[0]);
            rs.setRowsNulled(nulled[0]);
        }

        // ── cursor(DP-I13) — 바꿔 끼운 뒤에만 옮긴다 ──
        if (cursorMoves && moved[0] != null) {
            ctx.stillOwned();
            cursors.move(pid, table, moved[0], runId);
            rs.setCursorValue(moved[0]);
        }

        // 실은 조각은 다시 이어 받지 않게 표시를 지운다(DP-I28). 앞 실행에 남은 다른 요청(다른 기간·값)의 조각까지 지우면, 사이에 다른
        // 실행이 실을 때마다 나눠 받던 backfill 이 처음부터 다시 받는다.
        if (src != null && ctx.budget() != null) {
            store.deleteSliceMarks(runId, table);
            for (Long from : carriers) store.deleteSliceMarks(from, table, sliceKeys);
        }
    }

    /** 단계를 거친 레코드 — {@code early} 는 행 조건과 단계가 격리한 레코드, {@code filtered} 는 행 조건과 단계가 뺀 수다. */
    private record StepRun(List<StepRow> rows, List<Bad> early, long fetched, long filtered) {
    }

    // 레코드 간 변환은 Stream 이 받은 레코드 전부를 본다(DP-I31) — 행 조건을 지난 레코드를 모아 단계를 거친다.
    private StepRun runSteps(Stream s, Long rawRun, int pages, boolean fromHttp, String recordsPath, boolean carriesValue,
                             StreamRecords others, SourceShape shape, RunContext ctx) {
        String table = s.table();
        long rowCap = streamMaxRows();
        RecordTransformer filter = new RecordTransformer(json, List.of(), List.of(), List.of(), recordsPath,
                s.rowFilter(), s.readsBlankTextAsNull(), !fromHttp);
        List<StepRow> input = new ArrayList<>();
        List<Bad> early = new ArrayList<>();
        long fetched = 0;
        long filtered = 0;
        for (int page = 1; page <= pages; page++) {
            ctx.stillOwned();
            Map<String, String> values = carriesValue ? store.readPageValues(rawRun, table, page) : Map.of();
            int no = 0;
            for (JsonNode node : RecordTransformer.recordNodes(json, raw(rawRun, table, page), page, fromHttp,
                    recordsPath)) {
                no++;
                if (++fetched > rowCap) {
                    throw new PipelineRunFailure("받은 레코드가 Stream 하나의 상한(" + rowCap + "건)을 넘어 일부만 싣지 않고 실패로 끝냅니다.");
                }
                shape.fetched(node);
                try {
                    if (!filter.passesRowFilter(node)) {
                        filtered++;
                        continue;
                    }
                } catch (RecordExpression.Unevaluable e) {
                    early.add(new Bad(page, no, RecordTransformer.ROW_FILTER,
                            "행 조건을(를) 평가할 수 없습니다: " + e.getMessage(), node.toString()));
                    continue;
                }
                input.add(new StepRow(node, values, page, no));
            }
        }
        RecordSteps.Outcome outcome = new RecordSteps(s.recordStepsOrEmpty(), !fromHttp, s.readsBlankTextAsNull(), rowCap)
                .apply(input, others);
        for (RecordStep step : s.recordStepsOrEmpty()) {
            if (step.kind() == StepKind.UNION) others.records(step.other()).forEach(r -> shape.united(r.node()));
        }
        for (RecordSteps.Quarantined q : outcome.bad()) {
            early.add(new Bad(q.row().page(), q.row().no(), "(" + q.step() + ")",
                    q.step() + " 을(를) 평가할 수 없습니다: " + q.reason(), q.row().node().toString()));
        }
        return new StepRun(outcome.rows(), early, fetched, filtered + outcome.leftOut());
    }

    // 레코드 간 변환이 남긴 레코드를 칸의 행으로 바꿔 싣는 묶음의 크기.
    private static final int STEP_BATCH = 1000;

    // replay 가 읽는 원본을 받은 실행의 Stream 기록, table 이름별.
    private Map<String, PipelineRunStream> replayStreams(Long rawRun) {
        Map<String, PipelineRunStream> out = new HashMap<>();
        for (PipelineRunStream x : runStreams.findByPipelineRunIdOrderByPipelineRunStreamIdAsc(rawRun)) {
            out.putIfAbsent(x.getStreamTable(), x);
        }
        return out;
    }

    // 다른 Stream 의 테이블에 있는 대로의 행(DP-I32 행 4·5) — 그 Stream 의 그대로 싣는 칸을 칸 이름으로 읽는다.
    private List<JsonNode> tableRows(DbSource target, TargetDialect dialect, PipelineObjectRegistry registry, String schema,
                                     PipelineDefinition def, Stream other, String identity, Long runId) {
        boolean present = targets.inTarget(storedTarget(target),
                Exemption.because("테이블을 읽지 않는 문장 — 읽을 테이블이 있는지만 WHERE 1 = 0 으로 묻는다. 행을 하나도 읽지 않아 "
                        + "DB 를 붙들지 않는다."),
                conn -> new PipelineLoader(dialect, conn, registry).exists(schema, other.table()));
        if (!present) {
            throw new PipelineRunFailure("레코드를 읽을 Stream " + other.table() + " 의 테이블이 아직 없어 읽지 않습니다.");
        }
        List<String> columns = other.columnsOrEmpty().stream().filter(c -> c.handlingOrLoad() == ColumnHandling.LOAD)
                .map(Column::name).toList();
        return new ArrayList<>(tableReader.rows(storedTarget(target), dialect, schema, other.table(), columns, identity, runId));
    }

    /** 한 Stream 의 원본을 쪽 번호 순으로 쓴다 — 나란한 조각이 번호 하나를 나눠 쓰고, 조각마다 자기 쪽 번호를 안다. */
    private final class RawKeeper {
        private final Long runId;
        private final String table;
        private final PipelineRunStream rs;
        private final RunContext ctx;
        private final AtomicInteger next = new AtomicInteger();
        private final AtomicBoolean columnsKept = new AtomicBoolean();
        // 쪽마다 레코드를 세는 것은 레코드가 온 첫 조각에서 멈추는 Stream 뿐이다 — 아니면 null 이고 세지 않는다.
        private final Boolean countsHttp;
        private final String recordsPath;
        private final AtomicLong records = new AtomicLong();

        RawKeeper(Long runId, String table, PipelineRunStream rs, RunContext ctx, Boolean countsHttp,
                  String recordsPath) {
            this.runId = runId;
            this.table = table;
            this.rs = rs;
            this.ctx = ctx;
            this.countsHttp = countsHttp;
            this.recordsPath = recordsPath;
        }

        // 조각들이 나란히 받아 쪽 번호가 섞이므로 값 조각의 값은 쪽마다 원본 곁에 둔다 — replay 가 값을 칸에 다시 싣는다(DP-I6).
        int add(Map<String, String> values, String body) {
            ctx.stillOwned();
            int at = next.incrementAndGet();
            // 적재가 같은 쪽을 같은 길로 읽는다 — 여기서 읽지 못하는 쪽은 거기서도 Stream 을 실패시킨다.
            if (countsHttp != null) {
                records.addAndGet(RecordTransformer.recordNodes(json, body, at, countsHttp, recordsPath).size());
            }
            if (!values.isEmpty()) store.writePageValues(runId, table, at, values);
            store.writePage(runId, table, at, body);
            synchronized (rs) {
                rs.setRawPages(Math.max(rs.getRawPages(), at));
            }
            return at;
        }

        int pages() {
            return next.get();
        }

        void countEmptySlice() {
            synchronized (rs) {
                rs.setSlicesEmpty((rs.getSlicesEmpty() == null ? 0 : rs.getSlicesEmpty()) + 1);
            }
        }

        long emptySlices() {
            synchronized (rs) {
                return rs.getSlicesEmpty() == null ? 0 : rs.getSlicesEmpty();
            }
        }

        SliceSink sink(RunVariables part) {
            return new SliceSink(part);
        }

        final class SliceSink implements HttpSourceFetcher.PageSink {
            private final RunVariables part;
            final List<Integer> pages = new ArrayList<>();

            SliceSink(RunVariables part) {
                this.part = part;
            }

            @Override
            public void page(int page, String body) {
                pages.add(add(part.values(), body));
            }

            // 조각마다 같은 문장이라 결과 칸도 같다 — 한 번만 적는다.
            @Override
            public void resultColumns(List<ColumnHeader> columns) {
                if (columnsKept.compareAndSet(false, true)) store.writeResultColumns(runId, table, columns);
            }

            @Override
            public void emptySlice(String code) {
                countEmptySlice();
            }
        }
    }

    // 조각 하나 — 앞 실행이 끝까지 받은 같은 조각이 있으면 그 원본을 옮겨 오고, 없으면 받는다. 상한이 있는 원천은 끝까지 받은 조각을
    // 표시해 둔다(DP-I28).
    /** @return 이 조각에 레코드가 왔는가 — 레코드를 세는 Stream(레코드가 온 첫 조각에서 멈추는 것)에서만 뜻이 있다 */
    private boolean fetchPart(Pipeline p, PipelineDefinition def, Stream s, HttpSource src, RunVariables part,
                              RunContext ctx, RawKeeper raw, List<Long> carriers, Semaphore fetches) {
        Long runId = raw.runId;
        long recordsBefore = raw.records.get();
        long emptyBefore = raw.emptySlices();
        String key = src != null && ctx.budget() != null ? HttpSourceFetcher.sliceKey(src, part) : null;
        List<Integer> moved = key == null ? null : carryOver(carriers, s.table(), key, part, raw);
        if (moved != null) {
            if (moved.isEmpty()) raw.countEmptySlice();
            store.writeSliceDone(runId, s.table(), key, moved);
        } else {
            RawKeeper.SliceSink sink = raw.sink(part);
            fetchOne(p, def, s, src, part, ctx.identity(), runId, sink, fetches, ctx.budget());
            if (key != null) store.writeSliceDone(runId, s.table(), key, sink.pages);
        }
        boolean hasRecords = raw.records.get() > recordsBefore;
        // 레코드 없는 쪽으로 답한 값도 빈 조각이다 — 응답 규칙이 이미 센 것은 다시 세지 않는다.
        if (raw.countsHttp != null && !hasRecords && raw.emptySlices() == emptyBefore) raw.countEmptySlice();
        return hasRecords;
    }

    private List<Integer> carryOver(List<Long> carriers, String table, String key, RunVariables part, RawKeeper raw) {
        for (Long from : carriers) {
            List<Integer> pages = store.readSliceDone(from, table, key);
            if (pages == null) continue;
            List<String> bodies = new ArrayList<>();
            for (int page : pages) {
                String body = store.readPage(from, table, page);
                if (body == null) break;
                bodies.add(body);
            }
            // 열 수 없는 쪽이 하나라도 있으면(at-rest 키가 바뀌었다) 그 조각은 다시 받는다.
            if (bodies.size() != pages.size()) continue;
            List<Integer> mine = new ArrayList<>();
            for (String body : bodies) mine.add(raw.add(part.values(), body));
            return mine;
        }
        return null;
    }

    // 이번 적재가 대신하는 실행 — incremental append 는 그 실행이 실은 행을 지우고 그 실행을 실어 다시 싣는다(DP-I3). replay 는 원래
    // 실행을, 같은 기간의 backfill 과 그 replay 는 그 기간을 처음 backfill 한 실행을 대신해, 몇 번 눌러도 그 기간의 행은 한 벌이다.
    private Long replacedRun(PipelineRun run, PipelineRun replayOf) {
        PipelineRun base = replayOf != null ? replayOf : run;
        if (base.getTrigger() == PipelineRunTrigger.BACKFILL && base.getPeriodFrom() != null && base.getPeriodTo() != null) {
            Optional<Long> first = runs.findFirstByPipelineIdAndTriggerAndPeriodFromAndPeriodToOrderByPipelineRunIdAsc(
                    base.getPipelineId(), PipelineRunTrigger.BACKFILL, base.getPeriodFrom(), base.getPeriodTo())
                    .map(PipelineRun::getPipelineRunId);
            if (first.isPresent() && first.get() < base.getPipelineRunId()) return first.get();
        }
        return replayOf == null ? null : replayOf.getPipelineRunId();
    }

    // 뒤의 실행은 앞 실행이 실은 가장 큰 cursor 값을 지난 레코드만 싣는다 — 그 값을 넘지 않는 행이 뒤 실행의 것으로 있으면 그 실행이
    // 처음부터 다시 받은 것(reset, 없어진 테이블을 다시 채운 실행, 실패한 실행을 이은 실행)이라, replay 가 같은 레코드를 한 번 더
    // 싣는다(DP-C5). backfill 은 cursor 와 상관없이 지난 기간을 실어 앞뒤로 견줄 수 없다 — backfill 이 싣는 레코드와 backfill 이
    // 실어 둔 행은 cursor 값의 범위가 다른 실행의 것과 겹치는지로 본다. 이번 적재가 지우고 다시 싣는 실행(carried)의 행은 보지 않는다.
    private void refuseLoadedByAnotherRun(PipelineRun replayOf, long carried, Column cursorColumn, String smallest,
                                          String largest, Map<Long, CursorSpan> loadedSpans) {
        if (largest == null) return;
        boolean loadsBackfill = replayOf == null || replayOf.getTrigger() == PipelineRunTrigger.BACKFILL;
        String press = replayOf == null ? "backfill" : "replay";
        loadedSpans.forEach((other, span) -> {
            if (other == carried || PipelineCursorStore.past(cursorColumn, span.lowest(), largest)) return;
            boolean otherBackfill = runs.findById(other).filter(r -> r.getTrigger() == PipelineRunTrigger.BACKFILL)
                    .isPresent();
            if (replayOf != null && other > replayOf.getPipelineRunId() && !otherBackfill) {
                throw new PipelineRunFailure("실행 " + replayOf.getPipelineRunId() + " 의 레코드를 뒤의 실행 " + other
                        + " 이(가) 이미 실어, 같은 레코드가 두 번 실리지 않게 replay 하지 않습니다 — 매핑을 고쳐 다시 실으려면 실행 "
                        + other + " 을(를) replay 하거나 reset 하세요.");
            }
            if ((loadsBackfill || otherBackfill) && !PipelineCursorStore.past(cursorColumn, smallest, span.largest())) {
                throw new PipelineRunFailure("실을 레코드의 cursor 값 범위(" + smallest + " ~ " + largest + ")가 실행 " + other
                        + " 이(가) 실은 행(" + span.lowest() + " ~ " + span.largest() + ")과 겹쳐, 같은 레코드가 두 번 실리지 않게 "
                        + press + " 하지 않습니다 — 그 레코드를 다시 실으려면 실행 " + other + " 을(를) replay 하거나 reset 하세요.");
            }
        });
    }

    private void fetchOne(Pipeline p, PipelineDefinition def, Stream s, HttpSource src, RunVariables vars,
                          String identity, Long runId, HttpSourceFetcher.PageSink sink, Semaphore fetches,
                          CallBudget budget) {
        try {
            fetches.acquire();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PipelineRunFailure("실행이 중단되었습니다.");
        }
        try {
            if (p.getSourceKind() == PipelineSourceKind.FILE) {
                storedSources.fetchFile(p.getPipelineId(), s.file(), sink);
            } else if (p.getSourceKind() == PipelineSourceKind.TABLE) {
                storedSources.fetchConstants(s.constants(), sink);
            } else if (src != null) {
                new HttpSourceFetcher(http, json, Thread::sleep, maxPages, httpTimeoutMs, retryBaseMs,
                        pacers.computeIfAbsent(p.getPipelineId(), k -> new CallPacer()))
                        .decodedMaxBytes(decodedMaxBytes)
                        .fetch(src, p.hasSourceKey() ? p.openSourceKey() : null, vars, sink, budget);
            } else {
                DbSource source = dbSources.findById(def.db() == null ? null : def.db().dbSourceId())
                        .orElseThrow(() -> new PipelineRunFailure("DB 원천의 DB Source 가 없습니다."));
                dbFetcher.fetch(source, PipelineStreams.statement(def, s), vars, identity, runId, sink);
            }
        } finally {
            fetches.release();
        }
    }

    /**
     * 조각마다 나눈 것을 모두 곱한 실행 변수들 — 조각이 없으면 하나다. 조각이 둘 이상이면 곱이 Stream 하나의 값 수 상한을 넘을 때 받지 않는다.
     */
    private List<RunVariables> partsOf(DbSource target, TargetDialect dialect, PipelineObjectRegistry registry,
                                       String schema, PipelineDefinition def, Stream s, RunVariables vars,
                                       String identity, Long runId) {
        List<Slicing> axes = s.slicings();
        List<RunVariables> parts = List.of(vars);
        int cap = streamMaxValues();
        for (Slicing axis : axes) {
            List<RunVariables> next = new ArrayList<>();
            if (axis.readsValues()) {
                List<Map<String, String>> tuples = valueTuples(target, dialect, registry, schema, def, axis, identity,
                        runId);
                failOverCap(axes.size(), (long) parts.size() * tuples.size(), cap);
                for (RunVariables part : parts) {
                    for (Map<String, String> tuple : tuples) next.add(part.withValues(tuple));
                }
            } else {
                for (RunVariables part : parts) next.addAll(slicesOf(axis, part));
                failOverCap(axes.size(), next.size(), cap);
            }
            parts = next;
        }
        return parts;
    }

    // 한 조각만 있는 Stream 의 상한은 그 조각이 읽는 값 수에 이미 걸려 있다 — 적어 둔 목록과 기간·key 범위는 그동안 재지 않았다.
    private static void failOverCap(int axes, long calls, int cap) {
        if (axes > 1 && calls > cap) {
            throw new PipelineRunFailure("조각을 곱한 호출 " + calls + "번이 Stream 하나의 상한(" + cap + "번)을 넘어 받지 않습니다.");
        }
    }

    // 값은 그 Stream 의 테이블에서 읽는다 — 이번 실행의 레코드가 아니다. incremental Stream 의 이번 레코드는 늘어난 몫뿐이고, 이번
    // 실행에 들지 않은 Stream(backfill 이 건너뛴 full refresh overwrite, Stream 하나만 고른 reset)은 테이블만 있다.
    private List<Map<String, String>> valueTuples(DbSource target, TargetDialect dialect, PipelineObjectRegistry registry,
                                                  String schema, PipelineDefinition def, Slicing axis, String identity,
                                                  Long runId) {
        ValuesFrom from = axis.valuesFrom();
        boolean present = targets.inTarget(storedTarget(target),
                Exemption.because("테이블을 읽지 않는 문장 — 값을 읽을 테이블이 있는지만 WHERE 1 = 0 으로 묻는다. 행을 하나도 "
                        + "읽지 않아 DB 를 붙들지 않는다."),
                conn -> new PipelineLoader(dialect, conn, registry).exists(schema, from.stream()));
        if (!present) {
            throw new PipelineRunFailure("값을 읽을 Stream " + from.stream() + " 의 테이블이 아직 없어 받지 않습니다.");
        }
        Set<String> textColumns = new HashSet<>();
        def.streamsOrEmpty().stream().filter(x -> from.stream().equals(x.table())).findFirst()
                .ifPresent(source -> source.columnsOrEmpty().stream().filter(c -> c.type() == NeutralType.TEXT)
                        .forEach(c -> textColumns.add(c.name())));
        List<String> refs = axis.valueRefs();
        String where = from.stream() + "." + String.join(", ", from.groupColumns());
        // 빈 글은 NULL 처럼 값이 아니다 — Oracle 밖의 엔진은 '' 을 NULL 과 따로 담고, 정의에 적는 값 목록도 빈 값을 거절한다. 같은 글로
        // 읽히는 서로 다른 값(1.0 과 1.00)은 한 번만 부른다.
        Set<List<String>> rows = new LinkedHashSet<>();
        for (List<String> row : tableReader.values(storedTarget(target), dialect, schema, from, textColumns, identity, runId)) {
            if (row.stream().noneMatch(String::isBlank)) rows.add(row);
        }
        // 빈 목록으로 받으면 full refresh overwrite 가 테이블을 비운다.
        if (rows.isEmpty()) {
            throw new PipelineRunFailure("값을 읽을 칸 " + where + " 에 값이 없어 받지 않습니다.");
        }
        int cap = streamMaxValues();
        if (rows.size() > cap) {
            throw new PipelineRunFailure("값을 읽을 칸 " + where + " 의 값 " + rows.size() + "개가 Stream 하나의 상한(" + cap
                    + "개)을 넘어 받지 않습니다.");
        }
        List<Map<String, String>> out = new ArrayList<>();
        for (List<String> row : rows) {
            Map<String, String> tuple = new LinkedHashMap<>();
            for (int i = 0; i < refs.size(); i++) tuple.put(refs.get(i), row.get(i));
            out.add(tuple);
        }
        return out;
    }

    /** 정의의 조각 하나로 나눈 실행 변수 — 조각이 없으면 하나다. 다른 Stream 의 칸에서 읽는 값은 나누지 않는다(그 테이블이 있어야 안다). */
    static List<RunVariables> slicesOf(Slicing slicing, RunVariables vars) {
        if (slicing == null || slicing.kind() == null) return List.of(vars);
        List<RunVariables> out = new ArrayList<>();
        if (slicing.kind() == SliceKind.PERIOD) {
            int days = slicing.days() == null || slicing.days() < 1 ? 1 : slicing.days();
            LocalDate end = vars.periodEnd();
            for (LocalDate at = vars.periodStart(); !at.isAfter(end); at = at.plusDays(days)) {
                LocalDate last = at.plusDays(days - 1L);
                out.add(vars.withPeriod(at, last.isAfter(end) ? end : last));
            }
        } else if (slicing.kind() == SliceKind.VALUES) {
            // 날짜를 채운 뒤 같아진 값(연말 며칠을 뺀 두 해)은 한 번만 부른다 — 두 번 부르면 같은 레코드가 두 번 실린다.
            Set<String> filled = new LinkedHashSet<>();
            for (String v : slicing.valuesOrEmpty()) filled.add(vars.fillDates(v));
            for (String v : filled) out.add(vars.withValue(slicing.valueRef(), v));
        } else {
            List<String> bounds = slicing.boundsOrEmpty();
            for (int i = 0; i + 1 < bounds.size(); i++) out.add(vars.withKeyRange(bounds.get(i), bounds.get(i + 1)));
        }
        return out.isEmpty() ? List.of(vars) : out;
    }

    /** Stream 의 조각들을 곱한 첫 실행 변수 — 값을 읽는 조각의 변수는 빈 채다. 미리 보기가 첫 조각의 첫 쪽을 본다. */
    static RunVariables firstSlice(Stream s, RunVariables vars) {
        RunVariables out = vars;
        for (Slicing axis : s.slicings()) out = slicesOf(axis, out).get(0);
        return out;
    }

    private void markLoaded(Long dbSourceId, String schema, Map<String, Long> rowsByTable) {
        Map<String, Long> rows = new HashMap<>();
        rowsByTable.forEach((t, n) -> rows.put(PipelineObjectRegistry.norm(t), n));
        LocalDateTime now = LocalDateTime.now();
        for (PipelineObject o : objects.findByDbSourceIdAndKind(dbSourceId, PipelineObjectKind.TABLE)) {
            Long rowCount = rows.get(PipelineObjectRegistry.norm(o.getObjectName()));
            if (!Objects.equals(o.getSchemaName(), PipelineObjectRegistry.norm(schema)) || rowCount == null) {
                continue;
            }
            o.setPresent(Boolean.TRUE);
            o.setLastLoadAt(now);
            o.setCheckedAt(now);
            o.setRowCount(rowCount);
            objects.save(o);
        }
    }

    private void created(RunContext ctx, Pipeline p, String what) {
        if (audit == null) return;
        audit.recordAs(ctx.actor() == null ? "pipeline:" + p.getName() : ctx.actor(), "pipeline.create", what, true, null, "pipeline=" + p.getPipelineId());
    }

    // 실행이 목록에서 빠진 이어받은 테이블을 다시 올린 것 — 만든 것은 다른 이라 만든 줄이 아니라 이어받은 줄이다.
    private void adopted(RunContext ctx, Pipeline p, String what) {
        if (audit == null) return;
        audit.recordAs(ctx.actor() == null ? "pipeline:" + p.getName() : ctx.actor(), "pipeline.adopt", what, true, null, "pipeline=" + p.getPipelineId());
    }

    private void dropped(RunContext ctx, Pipeline p, Long runId, String what) {
        if (audit == null) return;
        audit.recordAs(ctx.actor() == null ? "pipeline:" + p.getName() : ctx.actor(), "pipeline.drop", what, true, null,
                "pipeline=" + p.getPipelineId() + " run=" + runId);
    }

    // 이어받은 테이블은 바꿔 끼우지 않고 그 자리에 싣는다 — 줄의 Action 이 그 차이를 보인다.
    private void recordSwap(RunContext ctx, Pipeline p, String schema, String table, long loaded, boolean inPlace) {
        if (audit == null) return;
        audit.recordAs(ctx.actor() == null ? "pipeline:" + p.getName() : ctx.actor(),
                inPlace ? "pipeline.load" : "pipeline.swap",
                schema == null ? table : schema + "." + table, true, null,
                "pipeline=" + p.getPipelineId() + " rows=" + loaded);
    }

    // readable: 목록에 있고 cursor 칸이 있어 가장 큰 값을 읽을 테이블이다.
    private record Floor(boolean present, boolean readable) {
    }

    private static final Floor ABSENT = new Floor(false, false);

    // 저장된 cursor 와 대상 테이블의 가장 큰 값 중 큰 것 — 옮긴 기록을 잃은 적재를 두 번 싣지 않는다. 테이블이 없으면 처음부터(DP-I4).
    private String startingCursor(DbSource target, TargetDialect dialect, PipelineObjectRegistry registry, String schema,
                                  Stream s, Column cursorColumn, boolean keepsCursor, Long pid, String identity,
                                  Long runId) {
        targets.inTarget(storedTarget(target), LOAD, conn -> {
            new PipelineLoader(dialect, conn, registry).putAsideBackBeforeCursor(schema, s.table());
            return null;
        });
        Floor floor = targets.inTarget(storedTarget(target),
                Exemption.because("테이블을 읽지 않는 문장 — 대상 테이블이 있는지만 WHERE 1 = 0 으로 묻는다. 행을 하나도 "
                        + "읽지 않아 DB 를 붙들지 않는다."),
                conn -> {
                    PipelineLoader loader = new PipelineLoader(dialect, conn, registry);
                    if (!loader.exists(schema, s.table())) return ABSENT;
                    // 이어받은 테이블에 아직 cursor 칸이 없으면(widen 이 적재 때 더한다) 읽을 가장 큰 값이 없다.
                    boolean readable = registry.isListed(schema, s.table())
                            && loader.missingColumns(schema, s.table(), List.of(cursorColumn)).isEmpty();
                    return new Floor(true, readable);
                });
        if (!floor.present() && keepsCursor) cursors.clear(pid, s.table());
        String stored = keepsCursor && floor.present() ? cursors.read(pid, s.table()).orElse(null) : null;
        // 가장 큰 값은 표를 훑는 읽기라 위 입구가 아니라 Query Guard 판정을 받고 나간다.
        String largest = floor.readable()
                ? tableReader.largest(storedTarget(target), dialect, schema, s.table(), cursorColumn.name(), identity, runId).orElse(null)
                : null;
        String larger = PipelineCursorStore.larger(cursorColumn, stored, largest);
        return larger != null ? larger : PipelineCursorStore.normalized(cursorColumn, blankToNull(s.cursorInitial()));
    }

    // 실행마다 테이블에 실은 행의 cursor 값 범위(DP-C5) — 테이블이나 읽을 칸이 없으면 비어 있다. 표를 훑는 읽기라 적재의 연결이 아니라
    // Query Guard 판정을 받고 나간다.
    private Map<Long, CursorSpan> cursorSpans(DbSource target, TargetDialect dialect, PipelineObjectRegistry registry,
                                              String schema, String table, Column cursorColumn, String identity,
                                              Long runId) {
        // 끊긴 바꿔 끼우기가 비켜 둔 테이블을 먼저 돌려놓는다 — 없는 테이블로 보면 적재가 돌려놓은 뒤 겹친 레코드를 싣는다.
        targets.inTarget(storedTarget(target), LOAD, conn -> {
            new PipelineLoader(dialect, conn, registry).putAsideBackBeforeCursor(schema, table);
            return null;
        });
        boolean readable = targets.inTarget(storedTarget(target),
                Exemption.because("테이블을 읽지 않는 문장 — 대상 테이블과 읽을 칸이 있는지만 WHERE 1 = 0 으로 묻는다. 행을 하나도 "
                        + "읽지 않아 DB 를 붙들지 않는다."),
                conn -> {
                    PipelineLoader loader = new PipelineLoader(dialect, conn, registry);
                    return registry.isListed(schema, table) && loader.exists(schema, table)
                            && loader.missingColumns(schema, table, List.of(cursorColumn, Column.of(
                                    PipelineLoader.RUN_ID_COLUMN, NeutralType.BIGINT, null, null, null, null, null))).isEmpty();
                });
        return readable
                ? tableReader.cursorSpans(storedTarget(target), dialect, schema, table, cursorColumn.name(), identity, runId)
                : Map.of();
    }

    private static PipelineRunFailure thresholdFailure(Stream s, long quarantined, long fetched) {
        return new PipelineRunFailure("격리한 레코드 " + quarantined + "건(받은 " + fetched + "건 중)이 한도(" + (s.quarantineMaxCount()
                == null ? 0 : s.quarantineMaxCount()) + "건·" + (s.quarantineMaxPercent() == null ? 0 : s.quarantineMaxPercent())
                + "%)를 넘어 싣지 않습니다 — 격리한 레코드는 실행 곁에 남아 있습니다.");
    }

    private void quarantine(Long pid, Long runId, String table, Bad bad) {
        PipelineQuarantine q = quarantines.save(PipelineQuarantine.builder().pipelineRunId(runId).pipelineId(pid)
                .streamTable(table).pageNo(bad.page()).recordNo(bad.recordNo()).columnName(cutTo(bad.column(), 128))
                .reason(cutTo(bad.reason(), 1000)).createdAt(LocalDateTime.now()).build());
        store.writeQuarantined(runId, q.getPipelineQuarantineId(), bad.raw());
    }

    private String raw(Long runId, String streamTable, int page) {
        String body = store.readPage(runId, streamTable, page);
        if (body == null) throw new PipelineRunFailure(page + "쪽 원본이 없거나 열 수 없습니다.");
        return body;
    }

    /** 앞 실행이 넓힌 칸은 넓힌 type 으로 싣는다 — 대상 테이블이 이미 그 type 이다. */
    static List<Column> widened(List<Column> columns, ShapeChanges known) {
        if (known.widenedOrEmpty().isEmpty()) return columns;
        List<Column> out = new ArrayList<>();
        for (Column c : columns) {
            Column w = known.widenedOrEmpty().get(c.name());
            out.add(w == null || w.type() == null ? c : c.withType(w.type(), w.length(), w.precision(), w.scale()));
        }
        return out;
    }

    private static Column find(List<Column> columns, String name) {
        for (Column c : columns) {
            if (c.name().equalsIgnoreCase(name)) return c;
        }
        throw new PipelineRunFailure("칸 '" + name + "' 이(가) 싣는 칸에 없습니다.");
    }

    /**
     * 암호화해 싣는 칸의 값을 그 칸이 이름 붙인 gateway 에 넘겨 암호문으로 바꾼다(DP-I16). gateway 가 실패하면 Stream 이 실패한다 —
     * 평문으로 싣는 길은 없다.
     */
    private final class Encryption {
        private final List<Column> root;
        private final List<ChildSpec> children;
        private final String userId;
        private final String workflowId;

        Encryption(List<Column> root, List<ChildSpec> children, String userId, String workflowId) {
            this.root = root;
            this.children = children;
            this.userId = userId;
            this.workflowId = workflowId;
        }

        void apply(List<Record> records) {
            if (records.isEmpty()) return;
            for (int i = 0; i < root.size(); i++) {
                if (root.get(i).handlingOrLoad() != ColumnHandling.ENCRYPTED) continue;
                int at = i;
                List<Object[]> rows = records.stream().map(Record::values).toList();
                encrypt(root.get(i), rows, at);
            }
            for (int c = 0; c < children.size(); c++) {
                List<Column> cols = children.get(c).columns();
                for (int i = 0; i < cols.size(); i++) {
                    if (cols.get(i).handlingOrLoad() != ColumnHandling.ENCRYPTED) continue;
                    List<Object[]> rows = new ArrayList<>();
                    for (Record r : records) {
                        for (ChildRow cr : r.children()) {
                            if (cr.child() == c) rows.add(cr.values());
                        }
                    }
                    encrypt(cols.get(i), rows, i);
                }
            }
        }

        private void encrypt(Column column, List<Object[]> rows, int at) {
            if (rows.isEmpty()) return;
            List<String> plain = new ArrayList<>(rows.size());
            for (Object[] row : rows) plain.add((String) row[at]);
            // 넘길 때마다 다시 읽는다 — 사본을 두면 Stream 이 도는 동안 저장된 수정·비활성화를 건너뛰어 평문이 옛 주소로 나간다.
            Long gatewayId = column.gatewayDbSourceId();
            DbSource gateway = gatewayId == null ? null : dbSources.findById(gatewayId).orElse(null);
            if (gateway == null || gateway.transport() != DbTransport.PROXY) {
                throw new PipelineRunFailure("칸 '" + column.name() + "' 의 gateway 가 PROXY DB Source 가 아닙니다.");
            }
            List<String> sealed;
            try {
                sealed = proxy.encryptValues(gateway, column.encryptionKeyName(), plain, workflowId, userId);
            } catch (RuntimeException e) {
                throw new PipelineRunFailure("칸 '" + column.name() + "' 을(를) gateway 가 암호화하지 못했습니다: "
                        + hide("Pipeline 칸 " + column.name() + " 암호화", e).reason(), e);
            }
            for (int i = 0; i < rows.size(); i++) rows.get(i)[at] = sealed.get(i);
        }
    }

    private static void fail(PipelineRun run, String reason) {
        String errorId = AgentExceptions.newReferenceId();
        log.info("[pipeline] Pipeline {} 실행 {} 실패 (errorId={}): {}", run.getPipelineId(), run.getPipelineRunId(),
                errorId, reason);
        run.setState(PipelineRunState.FAILED);
        run.setFailureReason(cut(reason));
        run.setErrorId(errorId);
    }

    private static void failUnexpected(PipelineRun run, Throwable e) {
        Hidden h = hide("Pipeline " + run.getPipelineId() + " 실행 " + run.getPipelineRunId(), e);
        run.setState(PipelineRunState.FAILED);
        run.setFailureReason(cut(h.reason()));
        run.setErrorId(h.errorId());
    }

    private record Hidden(String reason, String errorId) {
    }

    // 실행이 쓴 거절(PipelineRunFailure)과 요청 거절만 사유에 그대로 둔다. 그 밖의 원문은 대상 DB driver·코드의 것(테이블·칸·제약
    // 이름, 내부 주소, 클래스 이름)이라 오류 ID 를 실은 ERROR 줄에만 남기고, 사유에는 정해진 문구와 그 ID 를 쓴다. 대상 DB 의 실패도
    // 여기로 온다 — 적재 문장은 제품이 짠 것이고, JdbcTemplate 이 SQLException 을 framework 예외로 바꿔 던진다.
    private static Hidden hide(String where, Throwable e) {
        String errorId = Optional.ofNullable(AgentExceptions.currentReferenceId())
                .orElseGet(AgentExceptions::newReferenceId);
        if (AgentExceptions.isWrittenForUser(e)) {
            log.warn("{} 거절됨 (errorId={}) - {}", where, errorId, e.toString());
            return new Hidden(AgentExceptions.userMessage(e, null), errorId);
        }
        log.error("{} 실패 [오류 ID: {}]", where, errorId, e);
        return new Hidden(AgentExceptions.withReference(SERVER_ERROR, errorId, null), errorId);
    }

    static String cut(String reason) {
        return cutTo(reason, 2000);
    }

    // 칸 폭은 byte 로 잰다 — Oracle 의 VARCHAR 는 byte 를 세고, 한글 한 자는 3 byte 다.
    private static String cutTo(String s, int maxBytes) {
        if (s == null || !Utf8Text.exceedsBytes(s, maxBytes)) return s;
        return Utf8Text.truncateToBytes(s, maxBytes - Utf8Text.charUtf8Bytes('…')) + "…";
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    // 원본·격리 원문은 최근 몇 실행의 것만, 실행 기록은 최근 몇백 개만 남긴다.
    void prune(Long pipelineId) {
        try {
            List<PipelineRun> all = runs.findByPipelineIdOrderByStartedAtDescPipelineRunIdDesc(pipelineId);
            int kept = 0;
            for (int i = 0; i < all.size(); i++) {
                PipelineRun r = all.get(i);
                boolean live = r.getState().occupies();
                if (r.isRawKept() && !live) {
                    if (++kept > rawKeepRuns) {
                        dropRaw(r.getPipelineRunId());
                        r.setRawKept(false);
                        runs.save(r);
                    }
                }
                if (i >= runHistory && !live) {
                    dropRaw(r.getPipelineRunId());
                    runStreams.deleteByPipelineRunId(r.getPipelineRunId());
                    runs.delete(r);
                }
            }
        } catch (RuntimeException e) {
            log.warn("Pipeline {} 원본 정리 실패 — 다음 실행이 다시 정리한다", pipelineId, e);
        }
    }

    /** 실행 하나의 원본과 격리 레코드를 함께 지운다(DP-I6). */
    void dropRaw(Long runId) {
        store.deleteRaw(runId);
        quarantines.deleteByPipelineRunId(runId);
    }

    /**
     * 끝을 받지 못한 실행을 UNKNOWN 으로 닫고 실행 중 표시를 푼다. 그 실행이 아직 어디선가 돌고 있으면 다음 쪽에서 닫힌 것을 보고
     * 그만두며, 끝을 덮지 않는다.
     */
    public void closeUnknown(Pipeline p, String reason) {
        Long runId = p.getRunningRunId();
        // 표시보다 행을 먼저 닫는다 — 도는 쪽은 행의 상태를 보고 그만두니, 새 실행이 표시를 쥘 때에는 이미 닫혀 있다.
        if (runs.close(runId, List.of(PipelineRunState.WAITING, PipelineRunState.RUNNING), PipelineRunState.UNKNOWN,
                reason, LocalDateTime.now()) == 1) {
            for (PipelineRunStream rs : runStreams.findByPipelineRunIdOrderByPipelineRunStreamIdAsc(runId)) {
                if (rs.getState() == PipelineRunState.RUNNING) {
                    rs.setState(PipelineRunState.UNKNOWN);
                    rs.setEndedAt(LocalDateTime.now());
                    runStreams.save(rs);
                }
            }
        }
        pipelines.clearRunning(p.getPipelineId(), runId);
    }
}
