package com.daquv.quvi.service.report;

import com.daquv.quvi.service.scheduler.SliceSweepCycle;
import com.daquv.quvi.service.scheduler.SliceSweepCycle.Stop;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.function.LongSupplier;

/**
 * 보고서 dataset 의 거둘 행 칸을 비운다 — 이전 스냅샷의 것, 버린 실행의 것, 실행 중 열고 저장되지 못한 것.
 * 저장 없이 떠나 묵은 draft 도 먼저 거두어, 그 draft 의 행 칸이 같은 주기에 거둘 대상이 되게 한다.
 *
 * <p>저장은 그 칸을 지우지 않고 표시만 한다. 한 칸이 수백만 행일 수 있어 저장 트랜잭션에서 지우면 같은 저장소의
 * 다른 쓰기가 그 뒤에 줄을 선다. 여기서 조각마다 커밋하며 지운다 — NL2SQL 고아 결과 정리와 같은 방식이다.
 */
@Slf4j
@Component
public class ReportRowsSweepScheduler {

    private static final int SLICE_FIELDS = 1000;
    private static final int MARKS_PER_SWEEP = 500;

    private final ReportDataStorageService dataStorageService;
    private final int graceHours;
    private final long slowSliceNanos;
    private final Duration workBudget;
    private final LongSupplier nanoClock;
    private final Clock clock;

    @Autowired
    public ReportRowsSweepScheduler(
            ReportDataStorageService dataStorageService,
            // 실행부터 저장까지는 한 요청 안이다. 이보다 오래 열려 있는 칸은 저장되지 못한 것으로 본다.
            // draft 는 마지막 쓰기로부터 이만큼 지나면 버려진 것으로 본다.
            @Value("${quvi.report.rows-grace-hours:${quvi.custom-report.rows-grace-hours:24}}") int graceHours) {
        this(dataStorageService, graceHours, SliceSweepCycle.SLOW_SLICE.toNanos(), SliceSweepCycle.WORK_BUDGET,
                System::nanoTime, Clock.systemUTC());
    }

    /**
     * {@code clock} 은 grace 기준 시각, {@code nanoClock} 은 조각·시간 상한을 재는 단조 나노초다.
     * 보고서 행 칸을 다루는 test 가 다른 package 에 있어 public 이다.
     */
    public ReportRowsSweepScheduler(ReportDataStorageService dataStorageService, int graceHours, long slowSliceNanos,
                                    Duration workBudget, LongSupplier nanoClock, Clock clock) {
        this.dataStorageService = dataStorageService;
        this.graceHours = graceHours;
        this.slowSliceNanos = slowSliceNanos;
        this.workBudget = workBudget;
        this.nanoClock = nanoClock;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${quvi.report.rows-sweep-delay-ms:${quvi.custom-report.rows-sweep-delay-ms:60000}}",
            initialDelayString = "${quvi.report.rows-sweep-initial-delay-ms:${quvi.custom-report.rows-sweep-initial-delay-ms:300000}}")
    public void sweep() {
        lapseDrafts();
        List<String> due = dataStorageService.rowsToSweep(
                clock.instant().minus(Duration.ofHours(graceHours)), MARKS_PER_SWEEP);
        if (due.isEmpty()) {
            return;
        }
        // 시간 상한에 걸려 남은 것은 다음 주기가 이어서 거둔다 — 표시가 남아 있어 다시 잡힌다.
        SliceSweepCycle cycle = new SliceSweepCycle(slowSliceNanos, workBudget, nanoClock);
        int reaped = 0;
        int failed = 0;
        Stop stop = Stop.DONE;
        for (String ref : due) {
            try {
                stop = cycle.empty(() -> dataStorageService.sweepRowsSlice(ref, SLICE_FIELDS));
                if (stop != Stop.DONE) {
                    break;
                }
                dataStorageService.finishSweep(ref);
                reaped++;
            } catch (Exception e) {
                failed++;
                log.warn("[report-rows] 거두기 실패(다음 주기 재시도) - ref={}", ref, e);
            }
        }
        if (failed > 0) {
            log.warn("[report-rows] 보고서 행 칸 {}개 거둠, {}개 실패{}", reaped, failed, stop.logSuffix());
        } else {
            log.info("[report-rows] 보고서 행 칸 {}개 거둠{}", reaped, stop.logSuffix());
        }
    }

    private void lapseDrafts() {
        try {
            List<String> drafts = dataStorageService.draftsToSweep(
                    clock.instant().minus(Duration.ofHours(graceHours)), MARKS_PER_SWEEP);
            for (String draftId : drafts) {
                dataStorageService.deleteByDraft(draftId);
            }
            if (!drafts.isEmpty()) {
                log.info("[report-rows] 저장 없이 떠난 draft {}개 거둠", drafts.size());
            }
        } catch (Exception e) {
            log.warn("[report-rows] draft 거두기 실패(다음 주기 재시도)", e);
        }
    }
}
