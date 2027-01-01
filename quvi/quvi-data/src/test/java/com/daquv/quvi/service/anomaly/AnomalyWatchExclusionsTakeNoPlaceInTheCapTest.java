package com.daquv.quvi.service.anomaly;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.entity.AnomalyRuleType;
import com.daquv.quvi.entity.Detection;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.repository.DetectionRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.mcpevent.McpEventEvaluator;
import com.daquv.quvi.service.notification.NotificationGate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Purpose: invariant — 제외 대상의 turn 은 규칙 점검의 turn 상한을 차지하지 않는다. 많이 묻는 제외 계정(서비스 계정 등)이 창을
 * 채워도 그 뒤에 들어온 사람의 질의는 점검에 보여 탐지가 선다 — 읽은 뒤에 거르면 상한이 제외 계정의 turn 으로 차서 사람의 가장 새로운
 * turn 이 조용히 빠진다.
 */
class AnomalyWatchExclusionsTakeNoPlaceInTheCapTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 990_044L;
    private static final int MAX_TURNS = 100;

    @Autowired private AnomalyRulesStore rulesStore;
    @Autowired private AnomalyFloorStore floorStore;
    @Autowired private WorkflowRepository workflowRepository;
    @Autowired private DetectionRepository detectionRepository;
    @Autowired private TextStoreService textStore;
    @Autowired private NotificationGate gate;
    @Autowired private McpEventEvaluator evaluator;
    @Autowired private PublicBaseUrl publicBaseUrl;

    private void turn(String id, String user, LocalDateTime start) {
        workflowRepository.save(Workflow.builder().workflowId(id).userId(user).universeId(UNIVERSE)
                .workflowStart(start).workflowStatus(WorkflowStatus.completed).build());
    }

    @Test
    void anExcludedAccountFillingTheCap_doesNotHideALaterHumanTurnFromTheRules() {
        AnomalyFloor open = new AnomalyFloor();
        open.setReviewRequired(false);
        open.setRequiredRules(EnumSet.noneOf(AnomalyRuleType.class));
        floorStore.save(open);
        AnomalyRules rules = new AnomalyRules();
        rules.setEnabled(true);
        rules.getExcessive().setDailyLimit(3);
        rules.getOffHours().setEnabled(false);
        rules.getRepeat().setEnabled(false);
        rules.getPattern().setEnabled(false);
        AnomalyRules.Exclusion svc = new AnomalyRules.Exclusion();
        svc.setUserId("svc-batch");
        svc.setReason("서비스 계정");
        rules.setExclusions(List.of(svc));
        rulesStore.save(UNIVERSE, rules);

        LocalDateTime now = LocalDateTime.now();
        // 조회는 오래된 순이다 — 제외 계정의 turn 이 먼저 시작해 상한만큼 있다.
        for (int i = 0; i < MAX_TURNS; i++) turn("excl-svc-" + i, "svc-batch", now.minusSeconds(MAX_TURNS + 10 - i));
        for (int i = 0; i < 4; i++) turn("excl-kim-" + i, "kim", now.minusSeconds(4 - i));

        AnomalyWatchService service = new AnomalyWatchService(workflowRepository, detectionRepository, rulesStore,
                textStore, gate, evaluator, Clock.system(AnomalyWatchService.KST), MAX_TURNS, 0, publicBaseUrl);

        assertThat(service.scan(UNIVERSE)).isEqualTo(1);
        assertThat(detectionRepository.findAll()).filteredOn(d -> UNIVERSE.equals(d.getUniverseId()))
                .extracting(Detection::getUserId, Detection::getRuleType)
                .containsExactly(tuple("kim", AnomalyRuleType.EXCESSIVE));
    }
}
