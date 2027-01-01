package com.daquv.quvi.service.anomaly;

import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.entity.AnomalyRuleType;
import com.daquv.quvi.entity.Detection;
import com.daquv.quvi.entity.TextStoreEntityType;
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
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: property — 10분마다 창 전체를 다시 훑어도 끝난 turn 의 질문과 SQL 본문은 한 번만 읽는다. 다음 점검은 새 turn 과 아직 끝나지
 * 않은 turn 의 본문만 읽고, 기억해 둔 turn 의 질문 지문과 테이블로 탐지를 그대로 세운다.
 */
class AnomalyWatchReadsSettledTurnsOnceTest {

    private static final Long UNIVERSE = 990_043L;
    private static final ZoneId KST = AnomalyWatchService.KST;
    private static final LocalDateTime NOON = LocalDateTime.of(2026, 11, 10, 12, 0);
    private static final String QUESTION = "지난달 매출 보여줘";

    private final List<Workflow> history = new ArrayList<>();
    private final Map<String, String> questions = new HashMap<>();
    private final Map<String, String> sqls = new HashMap<>();
    private final List<String> readIds = new ArrayList<>();
    private final List<Detection> created = new ArrayList<>();

    private Workflow turn(String id, int minute, WorkflowStatus status, String sql) {
        Workflow w = Workflow.builder().workflowId(id).userId("kim").universeId(UNIVERSE)
                .workflowStart(NOON.withHour(11).withMinute(minute).atZone(KST)
                        .withZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime())
                .workflowStatus(status).build();
        history.add(w);
        questions.put(id, QUESTION);
        if (sql != null) sqls.put(id, sql);
        return w;
    }

    private AnomalyWatchService service() {
        WorkflowRepository workflows = mock(WorkflowRepository.class);
        when(workflows.findUserTurns(anyLong(), any(), any(), any(), any(Pageable.class)))
                .thenAnswer(call -> List.copyOf(history));
        TextStoreService textStore = mock(TextStoreService.class);
        when(textStore.readBatch(any(TextStoreEntityType.class), anyList(), anyString())).thenAnswer(call -> {
            List<String> ids = call.getArgument(1);
            readIds.addAll(ids);
            Map<String, String> source = call.getArgument(0) == TextStoreEntityType.WORKFLOW ? questions : sqls;
            Map<String, String> out = new HashMap<>();
            ids.stream().filter(source::containsKey).forEach(id -> out.put(id, source.get(id)));
            return out;
        });
        DetectionRepository alerts = mock(DetectionRepository.class);
        when(alerts.findByDedupKeys(anyLong(), any())).thenReturn(List.of());
        when(alerts.saveAndFlush(any(Detection.class))).thenAnswer(call -> {
            created.add(call.getArgument(0));
            return call.getArgument(0);
        });
        AnomalyRules rules = new AnomalyRules();
        rules.setEnabled(true);
        rules.getExcessive().setEnabled(false);
        rules.getOffHours().setEnabled(false);
        rules.getRepeat().setMinRepeats(4);
        rules.getPattern().setMinTables(4);
        rules.getPattern().setWindowMinutes(10);
        AnomalyRulesStore rulesStore = mock(AnomalyRulesStore.class);
        when(rulesStore.loadEffective(UNIVERSE)).thenReturn(rules);
        Clock clock = Clock.fixed(ZonedDateTime.of(NOON, KST).toInstant(), KST);
        return new AnomalyWatchService(workflows, alerts, rulesStore, textStore, mock(NotificationGate.class),
                mock(McpEventEvaluator.class), clock, 20_000, 0, new PublicBaseUrl("http://localhost"));
    }

    @Test
    void 다음_점검은_끝난_turn_의_본문을_다시_읽지_않고도_탐지를_세운다() {
        turn("w-1", 50, WorkflowStatus.completed, "SELECT * FROM a");
        turn("w-2", 52, WorkflowStatus.completed, "SELECT * FROM b");
        Workflow running = turn("w-3", 54, WorkflowStatus.active, null);
        AnomalyWatchService service = service();

        assertThat(service.scan(UNIVERSE)).isZero();
        // 질문과 SQL 두 칸을 각각 읽는다.
        assertThat(readIds).containsExactlyInAnyOrder("w-1", "w-2", "w-3", "w-1", "w-2", "w-3");

        readIds.clear();
        // 도는 중이던 turn 이 SQL 을 적고 끝났고, 새 turn 이 왔다.
        sqls.put("w-3", "SELECT * FROM c");
        running.complete();
        turn("w-4", 56, WorkflowStatus.completed, "SELECT * FROM d");

        assertThat(service.scan(UNIVERSE)).isEqualTo(2);
        assertThat(readIds).containsExactlyInAnyOrder("w-3", "w-4", "w-3", "w-4");
        assertThat(created).extracting(Detection::getRuleType)
                .containsExactlyInAnyOrder(AnomalyRuleType.REPEAT, AnomalyRuleType.PATTERN);

        readIds.clear();
        service.scan(UNIVERSE);
        assertThat(readIds).isEmpty();
    }
}
