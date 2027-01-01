package com.daquv.quvi.service.nl2sql;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.QueryResult;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.Nl2sqlResult;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.Nl2sqlResultRepository;
import com.daquv.quvi.repository.TextStoreRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.scheduler.SliceSweepCycle;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 고아 결과 정리는 결과 하나를 한 문장으로 지우지 않고 조각마다 커밋하며, 조각이 느려지거나
 *          시간 상한을 넘으면 그 주기를 접고 물러선다. 접힌 결과는 workflow 없는 채로 남아 다음 주기가 이어서 끝까지 거둔다.
 */
class OrphanResultSweepYieldsTest extends BaseIntegrationTest {

    @Autowired private Nl2sqlResultRepository resultRepository;
    @Autowired private Nl2sqlResultStorageService storage;
    @Autowired private Nl2sqlResultRowStore rowStore;
    @Autowired private TextStoreService textStoreService;
    @Autowired private TextStoreRepository textStoreRepository;
    @Autowired private PlatformTransactionManager transactionManager;

    @Test
    void reapsAResultLargerThanOneSliceInBothStores() {
        String big = orphan("wf-sweep-big", 1_500, 2_500);

        sweeper(Long.MAX_VALUE).sweep();

        assertThat(textFields(big)).isEmpty();
        assertThat(rowStore.read(big, 0, 0, 10_000)).isEmpty();
        assertThat(resultRepository.findByWorkflowId(big)).isEmpty();
    }

    @Test
    void aSlowSliceEndsTheCycleAndTheNextCycleFinishes() {
        String big = orphan("wf-sweep-busy", 1_500, 2_500);

        // 어떤 조각이든 느린 것으로 본다 — 첫 조각 뒤 물러선다.
        sweeper(-1L).sweep();

        assertThat(resultRepository.findByWorkflowId(big)).as("물러선 결과는 다시 잡히게 남는다").isPresent();
        assertThat(textFields(big)).as("첫 조각만 지웠다").isNotEmpty().hasSizeLessThan(1_500);

        sweeper(Long.MAX_VALUE).sweep();

        assertThat(textFields(big)).isEmpty();
        assertThat(rowStore.read(big, 0, 0, 10_000)).isEmpty();
        assertThat(resultRepository.findByWorkflowId(big)).isEmpty();
    }

    @Test
    void runningOutOfTheWorkBudgetEndsTheCycleAndTheNextCycleFinishes() {
        String big = orphan("wf-sweep-late", 1_500, 2_500);

        // 읽을 때마다 1ns 씩 가는 시계에 상한 0 — 첫 조각 뒤 시간이 다 된다.
        AtomicLong ticks = new AtomicLong();
        sweeper(Long.MAX_VALUE, Duration.ZERO, ticks::incrementAndGet).sweep();

        assertThat(resultRepository.findByWorkflowId(big)).as("시간이 다 된 결과는 다시 잡히게 남는다").isPresent();
        assertThat(textFields(big)).as("첫 조각만 지웠다").isNotEmpty().hasSizeLessThan(1_500);

        sweeper(Long.MAX_VALUE).sweep();

        assertThat(textFields(big)).isEmpty();
        assertThat(rowStore.read(big, 0, 0, 10_000)).isEmpty();
        assertThat(resultRepository.findByWorkflowId(big)).isEmpty();
    }

    // 느림 기준을 test 가 정한다 — CPU 가 붐빈 build 에서 조각이 우연히 느려져 결과가 갈리지 않게.
    private OrphanResultSweepScheduler sweeper(long slowSliceNanos) {
        return sweeper(slowSliceNanos, SliceSweepCycle.WORK_BUDGET, System::nanoTime);
    }

    private OrphanResultSweepScheduler sweeper(long slowSliceNanos, Duration workBudget, LongSupplier nanoClock) {
        return new OrphanResultSweepScheduler(resultRepository, textStoreService, rowStore, transactionManager,
                24, 500, slowSliceNanos, workBudget, nanoClock, Clock.systemDefaultZone());
    }

    /** text_store 에 옛 자리의 행 {@code legacyRows} 개, 결과 행 테이블에 {@code rows} 개를 가진 60일 전 결과. */
    private String orphan(String workflowId, int legacyRows, int rows) {
        resultRepository.save(Nl2sqlResult.builder()
                .workflowId(workflowId)
                .userId("u-sweep")
                .createdAt(LocalDateTime.now().minusDays(60))
                .build());
        Map<String, String> legacy = new LinkedHashMap<>();
        for (int n = 0; n < legacyRows; n++) legacy.put("exec:1:row:" + n, "[" + n + "]");
        textStoreService.insertBatchFields(TextStoreEntityType.NL2SQL_RESULT, workflowId, legacy);

        List<Object[]> values = new ArrayList<>();
        for (int n = 0; n < rows; n++) values.add(new Object[]{n});
        QueryResult item = new QueryResult("SELECT n FROM t", List.of(),
                new SqlResult(List.of(new ColumnHeader("n", ColumnType.INTEGER)), values));
        item.setExecIndex(0);
        storage.saveItem(workflowId, "u-sweep", item);
        assertThat(rowStore.read(workflowId, 0, 0, 10_000)).hasSize(rows);
        return workflowId;
    }

    private List<String> textFields(String workflowId) {
        return textStoreRepository.findFieldNames(TextStoreEntityType.NL2SQL_RESULT.code(), workflowId,
                PageRequest.of(0, 10_000));
    }
}
