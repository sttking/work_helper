package com.daquv.quvi.service.queryguard;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.entity.QueryGuardRun;
import com.daquv.quvi.entity.QueryGuardRunStatus;
import com.daquv.quvi.repository.QueryGuardRunRepository;
import com.daquv.quvi.repository.QueryGuardSchedulerLockRepository;
import com.daquv.quvi.service.TextStoreService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import static com.daquv.quvi.fixture.JsonMaps.listAt;

/**
 * Purpose: incident — 2026-05-18. 운영자가 단일 단계를 단독 수동 실행하면 그 cycle 에 step row 가
 * 하나뿐인데, STEP_NAMES 순서로 "first incomplete" 를 골라 앞선 단계를 active 로 표시했다.
 * RUNNING row 우선 규칙을 잠근다.
 *
 * Rule: YJ-Q045
 */
@ExtendWith(MockitoExtension.class)
public class QueryGuardRunServiceTest {

    @Mock
    private QueryGuardRunRepository repository;

    @Mock
    private TextStoreService textStoreService;

    @Mock
    private QueryGuardSchedulerLockRepository schedulerLockRepository;

    @Mock
    private InstanceIdProvider instanceIdProvider;

    @Mock
    private QueryGuardLiveCycleRegistry liveCycleRegistry;

    @InjectMocks
    private QueryGuardRunService service;

    private static final String RUN_ID = "eval-run";

    private QueryGuardRun cycleRow;

    @BeforeEach
    void setUp() {
        cycleRow = row("cycle", null, QueryGuardRunStatus.RUNNING);
    }

    @Test
    @DisplayName("revalidate RUNNING row 존재 → activeStep=revalidate, 그 step status=RUNNING")
    void activeStep_firstStepRunning() {
        // Given
        List<QueryGuardRun> rows = new ArrayList<>();
        rows.add(cycleRow);
        rows.add(row("revalidate", null, QueryGuardRunStatus.RUNNING));
        wireRepository(rows);

        // When
        Map<String, Object> summary = service.buildCurrentCycleSummary();

        // Then
        assertThat(summary.get("currentStep")).isEqualTo("revalidate");
        assertThat(stepStatus(summary, "revalidate")).isEqualTo("RUNNING");
        assertThat(stepStatus(summary, "promote_candidate")).isEqualTo("PENDING");
    }

    @Test
    @DisplayName("revalidate SUCCESS + promote_candidate RUNNING → activeStep=promote_candidate")
    void activeStep_nextStepRunning() {
        // Given — revalidate SUCCESS, promote_candidate RUNNING
        List<QueryGuardRun> rows = new ArrayList<>();
        rows.add(cycleRow);
        rows.add(row("revalidate", null, QueryGuardRunStatus.SUCCESS));
        rows.add(row("promote_candidate", null, QueryGuardRunStatus.RUNNING));
        wireRepository(rows);

        // When
        Map<String, Object> summary = service.buildCurrentCycleSummary();

        // Then
        assertThat(summary.get("currentStep")).isEqualTo("promote_candidate");
        assertThat(stepStatus(summary, "revalidate")).isEqualTo("SUCCESS");
        assertThat(stepStatus(summary, "promote_candidate")).isEqualTo("RUNNING");
        assertThat(stepStatus(summary, "tune_blocked")).isEqualTo("PENDING");
    }

    @Test
    @DisplayName("manual single-step trigger: cycle 에 promote_candidate RUNNING row 만 — activeStep=promote_candidate (앞선 단계 아님)")
    void activeStep_singleStepRunningOnly_manualTriggerCase() {
        // Given — 단일 단계 수동 실행이 만든 새 cycle. revalidate row 0건.
        List<QueryGuardRun> rows = new ArrayList<>();
        rows.add(cycleRow);
        rows.add(row("promote_candidate", null, QueryGuardRunStatus.RUNNING));
        wireRepository(rows);

        // When — 앞선 단계 row 가 없어도 RUNNING row 가 우선이라 promote_candidate 로 잡혀야 함
        Map<String, Object> summary = service.buildCurrentCycleSummary();

        // Then
        assertThat(summary.get("currentStep")).isEqualTo("promote_candidate");
        assertThat(stepStatus(summary, "promote_candidate")).isEqualTo("RUNNING");
        // 이번 cycle 에서 실행 안 한 단계는 PENDING (운영자가 직전 full cycle 에서 끝냈더라도 이 cycle scope 안에선 미실행).
        assertThat(stepStatus(summary, "revalidate")).isEqualTo("PENDING");
        assertThat(stepStatus(summary, "resync_pool")).isEqualTo("PENDING");
    }

    @Test
    @DisplayName("cycle FAILED + revalidate FAILED row → currentStep=null, revalidate step status=FAILED 노출")
    void cycleFailed_failedStepSurfacedAsFailed() {
        // Given
        cycleRow.setStatus(QueryGuardRunStatus.FAILED);
        cycleRow.setEndedAt(LocalDateTime.now());
        List<QueryGuardRun> rows = new ArrayList<>();
        rows.add(cycleRow);
        rows.add(row("revalidate", null, QueryGuardRunStatus.FAILED));
        wireRepository(rows);

        // When
        Map<String, Object> summary = service.buildCurrentCycleSummary();

        // Then — FAILED cycle 은 active 없음, but FAILED step 자체는 그 status 가 그대로 노출되어야 함
        assertThat(summary.get("currentStep")).isNull();
        assertThat(stepStatus(summary, "revalidate")).isEqualTo("FAILED");
        assertThat(stepStatus(summary, "promote_candidate")).isEqualTo("PENDING");
    }

    @Test
    @DisplayName("failStaleRunningRows: startedAt 이 임계 초과한 RUNNING 만 FAILED, 임계 이내 RUNNING 은 보존")
    void failStaleRunningRows_marksOnlyStale() {
        // Given — 임계 1시간. 2시간 전 시작한 RUNNING(좀비) + 방금 시작한 RUNNING(정상 진행 중).
        long thresholdMs = 3_600_000L; // 1h
        QueryGuardRun stale = row("revalidate", null, QueryGuardRunStatus.RUNNING);
        stale.setStartedAt(LocalDateTime.now().minusHours(2));
        QueryGuardRun fresh = row("revalidate", null, QueryGuardRunStatus.RUNNING);
        fresh.setStartedAt(LocalDateTime.now().minusMinutes(5));
        when(repository.findByStatus(QueryGuardRunStatus.RUNNING))
                .thenReturn(new ArrayList<>(List.of(stale, fresh)));

        // When
        service.failStaleRunningRows(thresholdMs);

        // Then — stale 만 FAILED 로 닫고, fresh 는 닫지 않는다
        verify(repository).closeIfUnchanged(same(stale), eq(QueryGuardRunStatus.RUNNING),
                eq(QueryGuardRunStatus.FAILED), any(), any());
        verify(repository, never()).closeIfUnchanged(same(fresh), any(), any(), any(), any());
    }

    @Test
    @DisplayName("failStaleRunningRows: stale row 없으면 아무것도 닫지 않는다")
    void failStaleRunningRows_noStale_noSave() {
        // Given — 모두 임계 이내
        QueryGuardRun fresh = row("revalidate", null, QueryGuardRunStatus.RUNNING);
        fresh.setStartedAt(LocalDateTime.now().minusMinutes(1));
        when(repository.findByStatus(QueryGuardRunStatus.RUNNING))
                .thenReturn(new ArrayList<>(List.of(fresh)));

        // When
        service.failStaleRunningRows(3_600_000L);

        // Then
        verify(repository, never()).closeIfUnchanged(any(), any(), any(), any(), any());
    }

    // ---------- helpers ----------

    private void wireRepository(List<QueryGuardRun> rows) {
        QueryGuardRun pickedCycle = rows.stream()
                .filter(r -> "cycle".equals(r.getStepName()))
                .findFirst()
                .orElseThrow();
        if (pickedCycle.getStatus() == QueryGuardRunStatus.RUNNING) {
            when(repository.findFirstByStepNameAndStatusOrderByStartedAtDesc("cycle", QueryGuardRunStatus.RUNNING))
                    .thenReturn(Optional.of(pickedCycle));
        } else {
            when(repository.findFirstByStepNameAndStatusOrderByStartedAtDesc("cycle", QueryGuardRunStatus.RUNNING))
                    .thenReturn(Optional.empty());
            when(repository.findFirstByStepNameAndStatusOrderByStartedAtDesc("cycle", QueryGuardRunStatus.PAUSED))
                    .thenReturn(Optional.empty());
            when(repository.findFirstByStepNameOrderByStartedAtDesc("cycle"))
                    .thenReturn(Optional.of(pickedCycle));
        }
        when(repository.findByRunIdOrderByStartedAtAsc(eq(RUN_ID))).thenReturn(rows);
    }

    private QueryGuardRun row(String stepName, Long dbConnectionId, QueryGuardRunStatus status) {
        return QueryGuardRun.builder()
                .runId(RUN_ID)
                .stepName(stepName)
                .dbConnectionId(dbConnectionId)
                .startedAt(LocalDateTime.now())
                .endedAt(status == QueryGuardRunStatus.RUNNING ? null : LocalDateTime.now())
                .status(status)
                .build();
    }

    @SuppressWarnings("unchecked")
    private String stepStatus(Map<String, Object> summary, String stepName) {
        List<Map<String, Object>> steps = listAt(summary, "steps");
        return steps.stream()
                .filter(s -> stepName.equals(s.get("name")))
                .findFirst()
                .map(s -> (String) s.get("status"))
                .orElse(null);
    }
}
