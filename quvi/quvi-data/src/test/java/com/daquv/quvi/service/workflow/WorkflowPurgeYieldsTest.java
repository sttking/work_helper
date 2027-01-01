package com.daquv.quvi.service.workflow;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.QueryResult;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.SchedulerLock;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.repository.GenerationRepository;
import com.daquv.quvi.repository.Nl2sqlResultRepository;
import com.daquv.quvi.repository.NodeRepository;
import com.daquv.quvi.repository.RewriteProposalClaimRepository;
import com.daquv.quvi.repository.SupportCallLinkRepository;
import com.daquv.quvi.repository.SchedulerLockRepository;
import com.daquv.quvi.repository.TextStoreRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.nl2sql.AnalysisEvidenceStore;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultRowStore;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import com.daquv.quvi.service.scheduler.SchedulerLockService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 만료 turn 정리는 turn 의 결과를 한 문장으로 지우지 않고 조각마다 커밋하며, 조각이 느려지면 그
 *          주기를 접고 물러선다. 접힌 turn 은 남아 다음 주기가 이어서 거두고, 다른 instance 가 lease 를 쥐고 있는
 *          동안에는 아무것도 지우지 않는다.
 */
class WorkflowPurgeYieldsTest extends BaseIntegrationTest {

    @Autowired private GenerationRepository generationRepository;
    @Autowired private NodeRepository nodeRepository;
    @Autowired private WorkflowRepository workflowRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private AnalysisEvidenceStore analysisEvidenceStore;
    @Autowired private TextStoreRepository textStoreRepository;
    @Autowired private Nl2sqlResultRepository resultRepository;
    @Autowired private RewriteProposalClaimRepository rewriteProposalClaimRepository;
    @Autowired private SupportCallLinkRepository supportCallLinkRepository;
    @Autowired private Nl2sqlResultRowStore rowStore;
    @Autowired private Nl2sqlResultStorageService storage;
    @Autowired private SchedulerLockService lockService;
    @Autowired private SchedulerLockRepository lockRepository;
    @Autowired private InstanceIdProvider instanceIdProvider;
    @Autowired private PlatformTransactionManager transactionManager;

    // lease 는 자기 트랜잭션에서 커밋되므로 테스트 롤백이 거두지 않는다 — 남기면 뒤 테스트의 정리가 lease 를 못 잡는다.
    @AfterEach
    void releaseTheOtherInstancesLease() {
        lockService.release(SchedulerLock.LOCK_WORKFLOW_DATA_CLEANUP, "instance-other");
    }

    @Test
    void reapsATurnWhoseResultIsLargerThanOneSlice() {
        String big = expiredTurn("wf-cleanup-big", 1_500, 2_500);

        scheduler(Long.MAX_VALUE).cleanupExpiredWorkflowData();

        assertThat(workflowRepository.existsById(big)).isFalse();
        assertThat(textFields(big)).isEmpty();
        assertThat(rowStore.read(big, 0, 0, 10_000)).isEmpty();
        assertThat(resultRepository.findByWorkflowId(big)).isEmpty();
    }

    @Test
    void aSlowSliceEndsTheCycleAndTheNextCycleFinishes() {
        String big = expiredTurn("wf-cleanup-busy", 1_500, 2_500);

        // 어떤 조각이든 느린 것으로 본다 — 첫 조각 뒤 물러선다.
        scheduler(-1L).cleanupExpiredWorkflowData();

        assertThat(workflowRepository.existsById(big)).as("물러선 turn 은 다시 잡히게 남는다").isTrue();
        assertThat(textFields(big)).as("첫 조각만 지웠다").isNotEmpty().hasSizeLessThan(1_500);

        scheduler(Long.MAX_VALUE).cleanupExpiredWorkflowData();

        assertThat(workflowRepository.existsById(big)).isFalse();
        assertThat(textFields(big)).isEmpty();
        assertThat(rowStore.read(big, 0, 0, 10_000)).isEmpty();
    }

    @Test
    void doesNothingWhileAnotherInstanceHoldsTheLease() {
        String turn = expiredTurn("wf-cleanup-leased", 3, 3);
        SchedulerLock lock = lockRepository.acquire(SchedulerLock.LOCK_WORKFLOW_DATA_CLEANUP)
                .orElseGet(() -> lockRepository.save(SchedulerLock.builder()
                        .lockId(11L).lockName(SchedulerLock.LOCK_WORKFLOW_DATA_CLEANUP).build()));
        assertThat(lockService.tryAcquire(SchedulerLock.LOCK_WORKFLOW_DATA_CLEANUP, "instance-other", 600)).isTrue();

        scheduler(Long.MAX_VALUE).cleanupExpiredWorkflowData();

        assertThat(workflowRepository.existsById(turn)).isTrue();
        assertThat(lock.getOwnerInstance()).endsWith("/instance-other");
    }

    // 느림 기준을 test 가 정한다 — CPU 가 붐빈 build 에서 조각이 우연히 느려져 결과가 갈리지 않게.
    private WorkflowPurgeScheduler scheduler(long slowSliceNanos) {
        WorkflowDataEraser eraser = new WorkflowDataEraser(generationRepository, nodeRepository, workflowRepository,
                textStoreService, analysisEvidenceStore, resultRepository,
                rewriteProposalClaimRepository, supportCallLinkRepository, rowStore);
        WorkflowPurgeScheduler scheduler = new WorkflowPurgeScheduler(workflowRepository, eraser,
                lockService, instanceIdProvider, transactionManager);
        ReflectionTestUtils.setField(scheduler, "expireTimeHours", 168);
        ReflectionTestUtils.setField(scheduler, "zombieExpireTimeHours", 720);
        ReflectionTestUtils.setField(scheduler, "slowSliceNanos", slowSliceNanos);
        return scheduler;
    }

    /** 60일 전에 끝난 테스트 turn — text_store 에 옛 자리의 행 {@code legacyRows} 개, 결과 행 테이블에 {@code rows} 개. */
    private String expiredTurn(String workflowId, int legacyRows, int rows) {
        workflowRepository.save(Workflow.builder()
                .workflowId(workflowId)
                .userId("u-cleanup")
                .workflowType(WorkflowType.EVAL)
                .workflowStart(LocalDateTime.now().minusDays(60))
                .workflowStatus(WorkflowStatus.completed)
                .build());
        Map<String, String> legacy = new LinkedHashMap<>();
        for (int n = 0; n < legacyRows; n++) legacy.put("exec:1:row:" + n, "[" + n + "]");
        textStoreService.insertBatchFields(TextStoreEntityType.NL2SQL_RESULT, workflowId, legacy);

        List<Object[]> values = new ArrayList<>();
        for (int n = 0; n < rows; n++) values.add(new Object[]{n});
        QueryResult item = new QueryResult("SELECT n FROM t", List.of(),
                new SqlResult(List.of(new ColumnHeader("n", ColumnType.INTEGER)), values));
        item.setExecIndex(0);
        storage.saveItem(workflowId, "u-cleanup", item);
        assertThat(rowStore.read(workflowId, 0, 0, 10_000)).hasSize(rows);
        return workflowId;
    }

    private List<String> textFields(String workflowId) {
        return textStoreRepository.findFieldNames(TextStoreEntityType.NL2SQL_RESULT.code(), workflowId,
                PageRequest.of(0, 10_000));
    }
}
