package com.daquv.quvi.service.anomaly;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;
import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.entity.Detection;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.repository.DetectionRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.mcpevent.McpEventEvaluator;
import com.daquv.quvi.service.notification.NotificationGate;
import com.daquv.quvi.util.InListChunks;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.data.domain.Pageable;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: property — 한 번의 점검이 이미 만든 탐지의 키를 물을 때 IN 인자가 {@link InListChunks#SIZE} 를 넘지 않는다.
 * Oracle 은 1000개를 넘는 IN 에서 실패하고, 점검은 같은 탐지를 매번 다시 계산하므로 그 Universe 는 다시는 탐지를 만들지 못한다.
 */
@Isolated
class AnomalyWatchLargeScanTest {

    private static final Long UNIVERSE = 990_041L;
    private static final ZoneId KST = AnomalyWatchService.KST;

    @Test
    void 점검의_turn_상한에_닿으면_빠지는_공백을_경고로_남긴다() {
        Clock clock = Clock.fixed(ZonedDateTime.of(2026, 11, 10, 12, 0, 0, 0, KST).toInstant(), KST);
        LocalDateTime start = LocalDateTime.now(clock).withHour(10);
        List<Workflow> page = new ArrayList<>();
        // 상한은 생성자가 100 아래로 내리지 않는다 — 한 쪽이 정확히 상한만큼 돌아온 경우를 만든다.
        IntStream.range(0, 100).forEach(t -> page.add(Workflow.builder()
                .workflowId("w-" + t).userId("user-1").universeId(UNIVERSE)
                .workflowStart(start.atZone(KST).withZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime())
                .workflowStatus(WorkflowStatus.completed).build()));
        WorkflowRepository workflows = mock(WorkflowRepository.class);
        when(workflows.findUserTurns(anyLong(), any(), any(), any(), any(Pageable.class))).thenReturn(page);
        AnomalyRules rules = new AnomalyRules();
        rules.setEnabled(true);
        rules.getExcessive().setEnabled(false);
        rules.getOffHours().setEnabled(false);
        rules.getRepeat().setEnabled(false);
        rules.getPattern().setEnabled(false);
        AnomalyRulesStore rulesStore = mock(AnomalyRulesStore.class);
        when(rulesStore.loadEffective(UNIVERSE)).thenReturn(rules);
        Logger logger = (Logger) LoggerFactory.getLogger(AnomalyWatchService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            // 상한 100 에 100건이 돌아왔다 — 더 있을 수 있다.
            new AnomalyWatchService(workflows, mock(DetectionRepository.class), rulesStore,
                    mock(TextStoreService.class), mock(NotificationGate.class), mock(McpEventEvaluator.class), clock,
                    100, 0, new PublicBaseUrl("http://localhost")).scan(UNIVERSE);
            assertThat(appender.list).anyMatch(e -> e.getLevel() == Level.WARN);

            appender.list.clear();
            // 상한 101 에 100건이면 다 읽었다.
            new AnomalyWatchService(workflows, mock(DetectionRepository.class), rulesStore,
                    mock(TextStoreService.class), mock(NotificationGate.class), mock(McpEventEvaluator.class), clock,
                    101, 0, new PublicBaseUrl("http://localhost")).scan(UNIVERSE);
            assertThat(appender.list).noneMatch(e -> e.getLevel() == Level.WARN);
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void 키가_1000개를_넘는_점검도_IN_한도_안에서_물어_탐지를_만든다() {
        int users = 1_100;
        Clock clock = Clock.fixed(ZonedDateTime.of(2026, 11, 10, 12, 0, 0, 0, KST).toInstant(), KST);
        LocalDateTime start = LocalDateTime.now(clock).withHour(10);
        List<Workflow> turns = new ArrayList<>();
        IntStream.range(0, users).forEach(u -> IntStream.range(0, 2).forEach(t -> turns.add(Workflow.builder()
                .workflowId("w-" + u + "-" + t).userId("user-" + u).universeId(UNIVERSE)
                .workflowStart(start.atZone(KST).withZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime())
                .workflowStatus(WorkflowStatus.completed).build())));

        WorkflowRepository workflows = mock(WorkflowRepository.class);
        when(workflows.findUserTurns(anyLong(), any(), any(), any(), any(Pageable.class))).thenReturn(turns);
        List<Integer> askedSizes = new ArrayList<>();
        DetectionRepository alerts = mock(DetectionRepository.class);
        when(alerts.findByDedupKeys(anyLong(), any())).thenAnswer(call -> {
            askedSizes.add(((Collection<?>) call.getArgument(1)).size());
            return List.of();
        });
        when(alerts.saveAndFlush(any(Detection.class))).thenAnswer(call -> call.getArgument(0));
        AnomalyRules rules = new AnomalyRules();
        rules.setEnabled(true);
        rules.getExcessive().setDailyLimit(1);
        rules.getOffHours().setEnabled(false);
        rules.getRepeat().setEnabled(false);
        rules.getPattern().setEnabled(false);
        AnomalyRulesStore rulesStore = mock(AnomalyRulesStore.class);
        when(rulesStore.loadEffective(UNIVERSE)).thenReturn(rules);

        AnomalyWatchService service = new AnomalyWatchService(workflows, alerts, rulesStore,
                mock(TextStoreService.class), mock(NotificationGate.class), mock(McpEventEvaluator.class), clock,
                20_000, 0, new PublicBaseUrl("http://localhost"));

        assertThat(service.scan(UNIVERSE)).isEqualTo(users);
        assertThat(askedSizes.stream().mapToInt(Integer::intValue).sum()).isEqualTo(users);
        assertThat(askedSizes).allSatisfy(size -> assertThat(size).isLessThanOrEqualTo(InListChunks.SIZE));
    }
}
