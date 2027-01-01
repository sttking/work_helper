package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.dto.pipeline.PipelineRunTrigger;
import com.daquv.quvi.entity.Pipeline;
import com.daquv.quvi.repository.PipelineRepository;
import com.daquv.quvi.service.report.ReportRefreshSchedule;
import com.daquv.quvi.service.scheduler.WorkHeldHere;
import com.daquv.quvi.util.ProductZone;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * 켜진 Pipeline 의 일정 시점을 돈다(DP-I5). 저장·켬 이전의 시점은 돌지 않고, 밀린 시점이 여럿이어도 한 번이다. 모든 instance 가
 * tick 하지만 시점을 차지하는 UPDATE 는 하나만 이긴다. 같은 tick 이 신선도를 재고 기다리는 실행에 자리를 나눈다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PipelineScheduler implements WorkHeldHere {

    private final PipelineRepository pipelines;
    private final PipelineRunner runner;
    private final InstanceIdProvider instance;
    private final PipelineNotifier notifier;

    @Value("${quvi.pipeline.running-stale-after-ms:21600000}")
    private long staleAfterMs = 21_600_000L;

    @Scheduled(fixedDelayString = "${quvi.pipeline.tick-interval-ms:60000}",
            initialDelayString = "${quvi.pipeline.tick-interval-ms:60000}")
    public void tick() {
        try {
            runTick(LocalDateTime.now());
        } catch (Exception e) {
            // tick 은 죽으면 안 된다 — 멈춘 일정은 어디에도 보이지 않는다.
            log.error("[pipeline] tick 실패", e);
        }
    }

    void runTick(LocalDateTime now) {
        closeStale(now);
        for (Pipeline p : pipelines.findByEnabled(Boolean.TRUE)) {
            try {
                notifier.checkStale(p, now);
                if (p.getUpstreamPipelineId() != null) continue;
                LocalDateTime point = duePoint(p.getScheduleCron(), sinceOf(p), now, ZoneId.systemDefault());
                if (point == null) continue;
                if (pipelines.claimFire(p.getPipelineId(), p.getRevision(), point) != 1) continue;
                if (runner.start(p.getPipelineId(), PipelineRunner.RunSpec.of(PipelineRunTrigger.SCHEDULE, null))
                        .isEmpty()) {
                    runner.skip(p.getPipelineId(), PipelineRunTrigger.SCHEDULE, null);
                }
            } catch (RuntimeException e) {
                log.warn("[pipeline] Pipeline {} 일정 판정 실패", p.getPipelineId(), e);
            }
        }
        runner.dispatch();
    }

    // 자리를 기다리는 실행도 센다 — 이 instance 가 주인인 채 다시 뜨면 closeStale 이 UNKNOWN 으로 닫는다.
    @Override
    public long heldHere() {
        return pipelines.countRunningOwnedBy(instance.get(), instance.bootId());
    }

    // 저장·켬 전의 시점은 돌지 않는다.
    static LocalDateTime sinceOf(Pipeline p) {
        return Stream.of(p.getSavedAt(), p.getEnabledAt(),
                        p.getLastFireAt()).filter(Objects::nonNull)
                .max(LocalDateTime::compareTo).orElse(null);
    }

    /**
     * (since, now] 안의 가장 늦은 cron 시점(서버 시계) — 없으면 null. cron 은 KST 로 읽는다.
     */
    static LocalDateTime duePoint(String cron, LocalDateTime since, LocalDateTime now, ZoneId serverZone) {
        if (cron == null || cron.isBlank() || since == null) return null;
        LocalDateTime sinceK = ProductZone.fromServerClock(since, serverZone);
        LocalDateTime nowK = ProductZone.fromServerClock(now, serverZone);
        LocalDateTime next = ReportRefreshSchedule.nextFire(cron, sinceK);
        if (next == null || nowK.isBefore(next)) return null;
        LocalDateTime latest = next;
        for (int i = 0; i < 100_000; i++) {
            LocalDateTime after = ReportRefreshSchedule.nextFire(cron, latest);
            if (after == null || nowK.isBefore(after)) break;
            latest = after;
        }
        return ProductZone.toServerClock(latest, serverZone);
    }

    /** now 뒤의 다음 cron 시점(서버 시계) — 화면의 다음 실행 시각(DP-C2). */
    static LocalDateTime nextPoint(String cron, LocalDateTime now, ZoneId serverZone) {
        LocalDateTime next = ReportRefreshSchedule.nextFire(cron, ProductZone.fromServerClock(now, serverZone));
        return next == null ? null : ProductZone.toServerClock(next, serverZone);
    }

    private void closeStale(LocalDateTime now) {
        for (Pipeline p : pipelines.findRunning()) {
            boolean restarted = instance.get().equals(p.getRunningOwnerInstanceId())
                    && !instance.bootId().equals(p.getRunningOwnerBootId());
            boolean stale = p.getRunningSince() != null && p.getRunningSince().plusNanos(staleAfterMs * 1_000_000L)
                    .isBefore(now);
            if (restarted || stale) {
                runner.closeUnknown(p, restarted ? "실행하던 instance 가 다시 시작했습니다." : "실행이 제한 시간을 넘도록 끝나지 않았습니다.");
            }
        }
    }
}
