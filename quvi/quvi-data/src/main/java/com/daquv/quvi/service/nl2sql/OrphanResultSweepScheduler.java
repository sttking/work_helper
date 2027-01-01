package com.daquv.quvi.service.nl2sql;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.Nl2sqlResultRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.scheduler.SliceSweepCycle;
import com.daquv.quvi.service.scheduler.SliceSweepCycle.Stop;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.function.LongSupplier;

/**
 * workflow 가 이미 없는 NL2SQL 결과 저장소를 거둔다 — 그 결과를 읽을 turn 이 없다.
 *
 * <p>{@code WorkflowPurgeScheduler} 는 turn 을 거둘 때 결과도 함께 거두지만, 그렇게 되기 전에 거둔 turn 의
 * 결과는 행 수 상한도 없던 때의 것이라 그대로 남아 있다. 여기서는 그 찌꺼기만 본다 — workflow 가 살아 있는 결과의
 * 보관 수명은 이 정리의 일이 아니다.
 */
@Slf4j
@Component
public class OrphanResultSweepScheduler {

    // 결과 하나가 수백만 행일 수 있어 한 문장으로 지우면 그동안 같은 테이블의 다른 쓰기(SL Branch merge 의
    // 본문 삭제 등)가 그 뒤에 줄을 선다. 조각마다 커밋해 문장 하나를 짧게 유지한다.
    private static final int SLICE_FIELDS = 1000;
    private static final int SLICE_ROWS = 1000;

    private final Nl2sqlResultRepository resultRepository;
    private final TextStoreService textStoreService;
    private final Nl2sqlResultRowStore resultRowStore;
    private final PlatformTransactionManager transactionManager;
    private final int graceHours;
    private final int batch;
    private final long slowSliceNanos;
    private final Duration workBudget;
    private final LongSupplier nanoClock;
    private final Clock clock;

    @Autowired
    public OrphanResultSweepScheduler(
            Nl2sqlResultRepository resultRepository,
            TextStoreService textStoreService,
            Nl2sqlResultRowStore resultRowStore,
            PlatformTransactionManager transactionManager,
            // 결과가 workflow 행보다 먼저 커밋되는 경로가 생겨도 쓰는 중인 결과를 지우지 않게 둔 여유.
            @Value("${quvi.workflow-data.orphan-result-grace-hours:24}") int graceHours,
            @Value("${quvi.workflow-data.orphan-result-batch:500}") int batch) {
        this(resultRepository, textStoreService, resultRowStore, transactionManager, graceHours, batch,
                SliceSweepCycle.SLOW_SLICE.toNanos(), SliceSweepCycle.WORK_BUDGET, System::nanoTime,
                Clock.systemDefaultZone());
    }

    /** {@code clock} 은 grace 기준 시각, {@code nanoClock} 은 조각·시간 상한을 재는 단조 나노초다. */
    OrphanResultSweepScheduler(Nl2sqlResultRepository resultRepository, TextStoreService textStoreService,
                               Nl2sqlResultRowStore resultRowStore, PlatformTransactionManager transactionManager,
                               int graceHours, int batch, long slowSliceNanos, Duration workBudget,
                               LongSupplier nanoClock, Clock clock) {
        this.resultRepository = resultRepository;
        this.textStoreService = textStoreService;
        this.resultRowStore = resultRowStore;
        this.transactionManager = transactionManager;
        this.graceHours = graceHours;
        this.batch = batch;
        this.slowSliceNanos = slowSliceNanos;
        this.workBudget = workBudget;
        this.nanoClock = nanoClock;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${quvi.workflow-data.orphan-result-sweep-delay-ms:60000}",
            initialDelayString = "${quvi.workflow-data.orphan-result-sweep-initial-delay-ms:300000}")
    public void sweep() {
        List<String> orphans = resultRepository.findOrphanWorkflowIds(
                LocalDateTime.now(clock).minusHours(graceHours), PageRequest.of(0, batch));
        if (orphans.isEmpty()) {
            return;
        }
        // 시간 상한에 걸려 남은 것은 다음 주기가 이어서 거둔다 — 조각까지 지운 결과도 workflow 가 없는 채로 다시 잡힌다.
        SliceSweepCycle cycle = new SliceSweepCycle(slowSliceNanos, workBudget, nanoClock);
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        int reaped = 0;
        int failed = 0;
        Stop stop = Stop.DONE;
        for (String workflowId : orphans) {
            try {
                stop = cycle.empty(() -> emptyBodiesSlice(workflowId));
                if (stop != Stop.DONE) {
                    break;
                }
                tx.executeWithoutResult(status -> resultRepository.deleteByWorkflowIdIn(List.of(workflowId)));
                reaped++;
            } catch (Exception e) {
                failed++;
                log.warn("[orphan-result] 거두기 실패(다음 주기 재시도) - workflowId={}", workflowId, e);
            }
        }
        if (failed > 0) {
            log.warn("[orphan-result] workflow 없는 NL2SQL 결과 {}건 거둠, {}건 실패{}", reaped, failed, stop.logSuffix());
        } else {
            log.info("[orphan-result] workflow 없는 NL2SQL 결과 {}건 거둠{}", reaped, stop.logSuffix());
        }
    }

    /**
     * 본문(text_store)을 먼저, 다 비면 결과 행을 한 조각 지운다. 결과 행(quvi_nl2sql_result)은 둘 다 빌 때만 지우므로
     * 중간에 멈춰도 다음 주기에 다시 잡힌다.
     */
    private int emptyBodiesSlice(String workflowId) {
        int deleted = textStoreService.deleteFieldsSlice(TextStoreEntityType.NL2SQL_RESULT, workflowId, SLICE_FIELDS);
        return deleted != 0 ? deleted : resultRowStore.deleteSlice(workflowId, SLICE_ROWS);
    }
}
