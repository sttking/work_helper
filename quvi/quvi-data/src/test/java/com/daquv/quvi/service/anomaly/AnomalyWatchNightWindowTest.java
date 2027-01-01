package com.daquv.quvi.service.anomaly;

import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.entity.AnomalyRuleType;
import com.daquv.quvi.entity.AnomalySeverity;
import com.daquv.quvi.entity.Detection;
import com.daquv.quvi.entity.DetectionStatus;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.repository.DetectionRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.mcpevent.McpEventEvaluator;
import com.daquv.quvi.service.notification.NotificationGate;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-11-14 코드 리뷰: 자정을 넘는 시간대의 탐지가 이틀 뒤 점검에서 그 밤의 새벽 turn 만 세어, 이유가
 * "4건"에서 "1건"으로 줄어 다시 쓰였다(등급은 HIGH 그대로).
 */
class AnomalyWatchNightWindowTest {

    private static final Long UNIVERSE = 990_042L;
    private static final ZoneId KST = AnomalyWatchService.KST;
    private static final LocalDateTime TODAY_NOON = LocalDateTime.of(2026, 11, 10, 12, 0);

    private final List<Workflow> history = new ArrayList<>();
    private final List<Detection> created = new ArrayList<>();

    private void turn(String id, LocalDateTime kst) {
        history.add(Workflow.builder().workflowId(id).userId("kim").universeId(UNIVERSE)
                .workflowStart(kst.atZone(KST).withZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime())
                .workflowStatus(WorkflowStatus.completed).build());
    }

    private AnomalyWatchService service(AnomalyRules rules, Detection stored) {
        WorkflowRepository workflows = mock(WorkflowRepository.class);
        when(workflows.findUserTurns(anyLong(), any(), any(), any(), any(Pageable.class))).thenAnswer(call -> {
            LocalDateTime since = call.getArgument(1);
            LocalDateTime until = call.getArgument(2);
            return history.stream().filter(w -> !w.getWorkflowStart().isBefore(since)
                    && w.getWorkflowStart().isBefore(until)).toList();
        });
        DetectionRepository alerts = mock(DetectionRepository.class);
        when(alerts.findByDedupKeys(anyLong(), any())).thenAnswer(call ->
                ((List<?>) call.getArgument(1)).contains(stored.getDedupKey()) ? List.of(stored) : List.of());
        when(alerts.saveAndFlush(any(Detection.class))).thenAnswer(call -> {
            created.add(call.getArgument(0));
            return call.getArgument(0);
        });
        AnomalyRulesStore rulesStore = mock(AnomalyRulesStore.class);
        when(rulesStore.loadEffective(UNIVERSE)).thenReturn(rules);
        Clock clock = Clock.fixed(ZonedDateTime.of(TODAY_NOON, KST).toInstant(), KST);
        return new AnomalyWatchService(workflows, alerts, rulesStore, mock(TextStoreService.class),
                mock(NotificationGate.class), mock(McpEventEvaluator.class), clock, 20_000, 0, new PublicBaseUrl("http://localhost"));
    }

    @Test
    void 그저께_밤의_탐지는_저녁_turn_이_어제_0시_앞에_있어도_수가_줄지_않는다() {
        LocalDateTime dayBefore = TODAY_NOON.minusDays(2);
        turn("w-1", dayBefore.withHour(22).withMinute(30));
        turn("w-2", dayBefore.withHour(23).withMinute(0));
        turn("w-3", dayBefore.withHour(23).withMinute(30));
        turn("w-4", dayBefore.plusDays(1).withHour(1).withMinute(0));
        Detection stored = Detection.builder().universeId(UNIVERSE).userId("kim")
                .ruleType(AnomalyRuleType.OFF_HOURS).severity(AnomalySeverity.HIGH).status(DetectionStatus.OPEN)
                .occurredAt(dayBefore.withHour(22).withMinute(30)).detectedAt(dayBefore.plusDays(1).withHour(7))
                .reason("비정상 시간대(22~06시) 질의 4건").workflowId("w-1")
                .dedupKey("OFF_HOURS|kim|" + dayBefore.toLocalDate()).build();
        AnomalyRules rules = new AnomalyRules();
        rules.setEnabled(true);
        rules.getExcessive().setDailyLimit(1);
        rules.getRepeat().setEnabled(false);
        rules.getPattern().setEnabled(false);

        int made = service(rules, stored).scan(UNIVERSE);

        assertThat(stored.getReason()).isEqualTo("비정상 시간대(22~06시) 질의 4건");
        assertThat(stored.getSeverity()).isEqualTo(AnomalySeverity.HIGH);
        assertThat(made).as("어제 하루의 과도한 조회만 — 앞당겨 읽은 그저께 저녁으로 그저께 하루를 세지 않는다").isEqualTo(1);
        assertThat(created).extracting(Detection::getDedupKey)
                .containsExactly("EXCESSIVE|kim|" + dayBefore.plusDays(1).toLocalDate());
    }
}
