package com.daquv.quvi.service.sl.retrieval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.daquv.quvi.service.sl.branch.MainVersionCommitted;
import com.daquv.quvi.service.sl.retrieval.RetrievalAutoTuneJobManager.JobState;
import com.daquv.quvi.service.sl.retrieval.RetrievalAutoTuneJobManager.Status;
import com.daquv.quvi.service.sl.retrieval.RetrievalAutoTuner.DomainTuningSummary;
import com.daquv.quvi.service.sl.retrieval.RetrievalAutoTuner.TuningResult;

/**
 * Purpose: invariant — a merge's new main is measured once and its Proposal is applied by the server with no person
 *          involved, under fixed guards: only the Version's latest measurement, once, never a failed run's, and only one
 *          that found an improvement. The search itself writes nothing, and a failed application leaves the measurement
 *          COMPLETED and the merge untouched.
 *
 * Rule: SLR-C13, SLR-C14, SLR-C16
 */
@ExtendWith(MockitoExtension.class)
class RetrievalAutoApplyAfterMergeTest {

    @Mock private RetrievalAutoTuner autoTuner;
    @Mock private GoldCaseLoader goldCaseLoader;

    private final Deque<Runnable> queued = new ArrayDeque<>();
    private RetrievalAutoTuneJobManager manager;
    private RetrievalAutoTuneMergeTrigger trigger;

    private static final long NEW_MAIN = 42L;
    private static final long OLD_MAIN = 41L;

    @BeforeEach
    void setUp() {
        // 제출된 측정을 시험이 정한 순서로 돌린다 — 두 측정이 겹치는 경우를 만든다.
        Executor queue = queued::add;
        manager = new RetrievalAutoTuneJobManager(autoTuner, goldCaseLoader, queue);
        trigger = new RetrievalAutoTuneMergeTrigger(manager);
        when(goldCaseLoader.resolveUniverseId(NEW_MAIN)).thenReturn(7L);
    }

    private static TuningResult resultWithChanges() {
        DomainTuningSummary expression = new DomainTuningSummary(
                RetrievalDomain.EXPRESSION.value(), 0.4, 0.6, 4, 6, 10, 30,
                Map.of(RetrievalConfigKeys.WEIGHT_BM25, 1.75), List.of(), null, 0.5, 0.7, 3, List.of(), 0.02, null, null);
        return new TuningResult(expression, DomainTuningSummary.empty(RetrievalDomain.TABLE.value(), 10), 12, 100L);
    }

    private static TuningResult resultWithoutChanges() {
        return new TuningResult(DomainTuningSummary.empty(RetrievalDomain.EXPRESSION.value(), 10),
                DomainTuningSummary.empty(RetrievalDomain.TABLE.value(), 10), 12, 100L);
    }

    private JobState merge(String reason) {
        trigger.onMainVersionCommitted(new MainVersionCommitted(NEW_MAIN, OLD_MAIN, reason));
        return manager.latestForVersion(NEW_MAIN);
    }

    private void runQueued() {
        queued.removeFirst().run();
    }

    @Test
    @DisplayName("merge 뒤 새 main 의 Proposal 은 사람 없이 한 번 적용된다")
    void theNewMainsProposalIsAppliedOnce() {
        when(autoTuner.tune(eq(NEW_MAIN), any())).thenReturn(resultWithChanges());

        JobState state = merge("Merge: feature-x");
        verify(autoTuner, never()).applyProposal(any(), any());
        runQueued();

        assertThat(state.status).isEqualTo(Status.COMPLETED);
        assertThat(state.applied).isTrue();
        verify(autoTuner, times(1)).applyProposal(NEW_MAIN, state.result);
    }

    @Test
    @DisplayName("같은 version 에 더 새 측정이 있으면 옛 측정의 Proposal 은 적용하지 않고, 최신 것만 적용한다")
    void onlyTheLatestMeasurementIsApplied() {
        when(autoTuner.tune(eq(NEW_MAIN), any())).thenReturn(resultWithChanges());

        JobState older = merge("Merge: feature-x");
        JobState latest = merge("Merge: feature-y");
        runQueued();
        runQueued();

        assertThat(older.status).isEqualTo(Status.COMPLETED);
        assertThat(older.applied).as("옛 측정은 그 사이 바뀌었을 수 있는 카탈로그 위의 값이다").isFalse();
        assertThat(latest.applied).isTrue();
        verify(autoTuner, times(1)).applyProposal(eq(NEW_MAIN), any());
    }

    @Test
    @DisplayName("개선을 찾지 못한 측정은 아무것도 적용하지 않는다")
    void noImprovementAppliesNothing() {
        when(autoTuner.tune(eq(NEW_MAIN), any())).thenReturn(resultWithoutChanges());

        JobState state = merge("Merge: feature-x");
        runQueued();

        assertThat(state.status).isEqualTo(Status.COMPLETED);
        assertThat(state.applied).isFalse();
        verify(autoTuner, never()).applyProposal(any(), any());
    }

    @Test
    @DisplayName("실패한 측정의 결과는 적용하지 않는다")
    void aFailedMeasurementAppliesNothing() {
        when(autoTuner.tune(eq(NEW_MAIN), any())).thenThrow(new IllegalStateException("gold 를 못 읽었다"));

        JobState state = merge("Merge: feature-x");
        runQueued();

        assertThat(state.status).isEqualTo(Status.FAILED);
        assertThat(state.applied).isFalse();
        verify(autoTuner, never()).applyProposal(any(), any());
    }

    @Test
    @DisplayName("적용이 실패해도 측정은 완료로 남고 merge 쪽으로 던지지 않는다")
    void aFailedApplicationLeavesTheMeasurementCompleted() {
        when(autoTuner.tune(eq(NEW_MAIN), any())).thenReturn(resultWithChanges());
        doThrow(new IllegalStateException("main 이 내려갔다")).when(autoTuner).applyProposal(eq(NEW_MAIN), any());

        JobState state = merge("Merge: feature-x");
        runQueued();

        assertThat(state.status).isEqualTo(Status.COMPLETED);
        assertThat(state.applied).isFalse();
    }
}
