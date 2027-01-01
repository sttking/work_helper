package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineRunState;
import com.daquv.quvi.entity.Pipeline;
import com.daquv.quvi.entity.PipelineRun;
import com.daquv.quvi.repository.PipelineRepository;
import com.daquv.quvi.repository.PipelineRunRepository;
import com.daquv.quvi.service.mcpevent.McpEventEvaluator;
import com.daquv.quvi.service.notification.NotificationContent;
import com.daquv.quvi.service.notification.NotificationGate;
import com.daquv.quvi.service.notification.NotificationOutcome;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pipeline 의 알림(DP-I19) — 실패한 실행, 정한 수만큼 이어진 실패, 신선도 초과를 Notification 의 문 하나로, Pipeline 의 Operator 를
 * 부른 사람으로 넘긴다. 문의 답은 문이 최근 알림에 남긴다. 다시 부르지 않고, 알림이 실행을 바꾸지 않는다 — 여기서는 아무것도 던지지
 * 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PipelineNotifier {

    static final String SOURCE_PREFIX = "Pipeline ";
    static final String ACTOR = "pipeline";
    static final List<String> COLUMNS = List.of("Pipeline", "실행", "상태", "시작", "끝", "사유", "오류 ID");
    private static final DateTimeFormatter AT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final Set<PipelineRunState> ENDED = Set.of(PipelineRunState.SUCCEEDED, PipelineRunState.FAILED,
            PipelineRunState.UNKNOWN);

    private final PipelineRepository pipelines;
    private final PipelineRunRepository runs;
    private final NotificationGate gate;
    private final McpEventEvaluator evaluator;

    /** 실행 하나가 끝난 뒤 — 실패면 실패를, 이어진 실패가 정한 수에 닿았으면 그것을 알린다. */
    public void afterRun(Pipeline p, PipelineRun run) {
        try {
            if (p == null || p.getNotifyRecipient() == null || run.getState() != PipelineRunState.FAILED) return;
            if (Boolean.TRUE.equals(p.getNotifyOnFailure())) {
                send(p, run, "실패", "Pipeline " + p.getName() + " 의 실행 " + run.getPipelineRunId() + " 이(가) 실패했습니다.");
            }
            Integer n = p.getNotifyAfterFailures();
            if (n != null && n > 0 && failuresInARow(p.getPipelineId(), n + 1) == n) {
                send(p, run, n + "번 이어진 실패", "Pipeline " + p.getName() + " 의 실행이 " + n + "번 이어서 실패했습니다.");
            }
        } catch (RuntimeException e) {
            log.warn("[pipeline] 알림을 넘기지 못함 (pipelineId={}, runId={})", p == null ? null : p.getPipelineId(),
                    run.getPipelineRunId(), e);
        }
    }

    /**
     * 마지막 SUCCEEDED 뒤로 신선도 기준이 지났으면 한 번 알린다 — 다음 SUCCEEDED 가 표시를 비워야 다시 알린다.
     *
     * @return 알렸는가
     */
    public boolean checkStale(Pipeline p, LocalDateTime now) {
        try {
            if (p.getFreshnessMinutes() == null || p.getStaleNotifiedAt() != null) return false;
            if (!Boolean.TRUE.equals(p.getNotifyOnStale()) || p.getNotifyRecipient() == null) return false;
            PipelineRun last = runs.findFirstByPipelineIdAndStateOrderByPipelineRunIdDesc(p.getPipelineId(),
                    PipelineRunState.SUCCEEDED).orElse(null);
            LocalDateTime since = last != null ? last.getEndedAt() : p.getSavedAt();
            if (since == null || Duration.between(since, now).toMinutes() <= p.getFreshnessMinutes()) return false;
            if (pipelines.markStaleNotified(p.getPipelineId(), now) != 1) return false;
            send(p, last, "신선도 초과", "Pipeline " + p.getName() + " 의 데이터가 마지막 성공 뒤 " + p.getFreshnessMinutes()
                    + "분을 넘었습니다.");
            return true;
        } catch (RuntimeException e) {
            log.warn("[pipeline] 신선도 알림을 넘기지 못함 (pipelineId={})", p.getPipelineId(), e);
            return false;
        }
    }

    /** 끝난 실행을 최근 것부터 보아 이어진 FAILED 의 수 — {@code limit} 까지만 센다. */
    int failuresInARow(Long pipelineId, int limit) {
        int n = 0;
        for (PipelineRun r : runs.findEnded(pipelineId, ENDED, PageRequest.of(0, limit))) {
            if (r.getState() != PipelineRunState.FAILED) break;
            n++;
        }
        return n;
    }

    private void send(Pipeline p, PipelineRun run, String event, String text) {
        String caller = p.operator();
        NotificationContent content = contentOf(p, run, event, text);
        try {
            NotificationOutcome outcome = evaluator.asPerson(caller, Map.of(),
                    () -> gate.send(p.getNotifyUniverseId(), caller, p.getNotifyRecipient(), content));
            log.info("[pipeline] 알림 pipelineId={} event={} → {}{}", p.getPipelineId(), event, outcome.status(),
                    outcome.reason() == null ? "" : " (" + outcome.reason().code() + ")");
        } catch (McpEventEvaluator.AccountGone e) {
            log.info("[pipeline] Operator 계정이 없어 알림을 넘기지 못함 (pipelineId={}): {}", p.getPipelineId(),
                    e.getMessage());
        }
    }

    static NotificationContent contentOf(Pipeline p, PipelineRun run, String event, String text) {
        List<Object[]> rows = new ArrayList<>();
        rows.add(new Object[]{p.getName(), run == null ? null : String.valueOf(run.getPipelineRunId()),
                run == null ? null : run.getState().name(), at(run == null ? null : run.getStartedAt()),
                at(run == null ? null : run.getEndedAt()), run == null ? null : run.getFailureReason(),
                run == null ? null : run.getErrorId()});
        String source = SOURCE_PREFIX + p.getName();
        String reference = "pipeline " + p.getPipelineId() + (run == null ? "" : " run " + run.getPipelineRunId());
        return new NotificationContent(source, "[QUVI] " + source + " — " + event, text,
                new NotificationContent.Evidence(reference + " " + event, COLUMNS,
                        List.of(false, false, false, false, false, false, false), rows, 1, reference),
                new NotificationContent.Event(source, null, run == null || run.getEndedAt() == null ? null
                        : run.getEndedAt().atZone(ZoneId.systemDefault()).toInstant())).withActor(ACTOR);
    }

    private static String at(LocalDateTime t) {
        return t == null ? null : t.format(AT);
    }
}
