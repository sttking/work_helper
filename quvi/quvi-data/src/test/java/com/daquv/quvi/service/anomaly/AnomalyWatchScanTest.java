package com.daquv.quvi.service.anomaly;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.AnomalySeverity;
import com.daquv.quvi.entity.Detection;
import com.daquv.quvi.entity.DetectionStatus;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.repository.DetectionRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.mcpevent.McpEventEvaluator;
import com.daquv.quvi.service.notification.NotificationGate;
import org.junit.jupiter.api.Test;
import org.mockito.AdditionalAnswers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — 같은 질의 이력을 점검이 몇 번 다시 훑어도 탐지는 하나만 생기고, 운영자가 처리한 상태를 점검이 되돌리지
 * 않는다. 사람이 던진 질의만 센다(봇·테스트 실행과 Conversation Trigger 가 연 turn 은 세지 않는다). 꺼져 있던 동안의 turn 은
 * 다시 켜도 세지 않는다.
 *
 * Rule: AW-I1, AW-I4, AW-I11
 */
class AnomalyWatchScanTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 990_040L;

    @Autowired private AnomalyWatchService service;
    @Autowired private AnomalyRulesStore rulesStore;
    @Autowired private AnomalyFloorStore floorStore;
    @Autowired private WorkflowRepository workflowRepository;
    @Autowired private DetectionRepository detectionRepository;
    @Autowired private TextStoreService textStore;
    @Autowired private NotificationGate gate;
    @Autowired private McpEventEvaluator evaluator;
    @Autowired private PublicBaseUrl publicBaseUrl;

    private void turn(String id, String type) {
        turnAt(id, type, LocalDateTime.now());
    }

    private void turnAt(String id, String type, LocalDateTime start) {
        workflowRepository.save(Workflow.builder().workflowId(id).userId("kim").universeId(UNIVERSE)
                .workflowType(type).workflowStart(start).workflowStatus(WorkflowStatus.completed).build());
    }

    private void limit(int dailyLimit) {
        // 이 test 는 규칙 하나만 켜서 센다 — 기본 하한은 넷 모두 끌 수 없게 하므로 하한을 푼다.
        AnomalyFloor open = new AnomalyFloor();
        open.setReviewRequired(false);
        open.setRequiredRules(java.util.EnumSet.noneOf(com.daquv.quvi.entity.AnomalyRuleType.class));
        floorStore.save(open);
        AnomalyRules rules = new AnomalyRules();
        rules.setEnabled(true);
        rules.getExcessive().setDailyLimit(dailyLimit);
        rules.getOffHours().setEnabled(false);
        rules.getRepeat().setEnabled(false);
        rules.getPattern().setEnabled(false);
        rulesStore.save(UNIVERSE, rules);
    }

    @Test
    void aLaterScanRaisesTheSeverityAndCountOfTheSameDetection_withoutTouchingItsState() {
        limit(3);
        for (int i = 0; i < 4; i++) turn("anom-g-" + i, null);
        assertThat(service.scan(UNIVERSE)).isEqualTo(1);
        Detection first = detectionRepository.findAll().stream().filter(a -> UNIVERSE.equals(a.getUniverseId()))
                .findFirst().orElseThrow();
        assertThat(first.getSeverity()).isEqualTo(AnomalySeverity.MEDIUM);

        for (int i = 4; i < 7; i++) turn("anom-g-" + i, null);
        assertThat(service.scan(UNIVERSE)).as("새 탐지는 생기지 않는다").isZero();

        Detection after = detectionRepository.findById(first.getDetectionId()).orElseThrow();
        assertThat(after.getSeverity()).as("하루 7건 ≥ 기준 3 × 2").isEqualTo(AnomalySeverity.HIGH);
        assertThat(after.getReason()).contains("7건");
        assertThat(after.getStatus()).isEqualTo(first.getStatus());
    }

    @Test
    void aRefreshFromAStaleRead_doesNotOverwriteWhatAReviewerChangedMeanwhile() {
        limit(3);
        for (int i = 0; i < 4; i++) turn("anom-s-" + i, null);
        assertThat(service.scan(UNIVERSE)).isEqualTo(1);
        Detection stored = detectionRepository.findAll().stream().filter(a -> UNIVERSE.equals(a.getUniverseId()))
                .findFirst().orElseThrow();

        // 점검이 읽은 뒤 운영자가 오탐으로 처리한 상황 — 점검 손에는 OPEN 인 옛 사본이 있고 DB 에는 처리된 행이 있다.
        Detection staleCopy = Detection.builder().detectionId(stored.getDetectionId()).universeId(UNIVERSE)
                .userId(stored.getUserId()).ruleType(stored.getRuleType()).severity(stored.getSeverity())
                .status(DetectionStatus.OPEN).occurredAt(stored.getOccurredAt()).detectedAt(stored.getDetectedAt())
                .reason(stored.getReason()).workflowId(stored.getWorkflowId()).dedupKey(stored.getDedupKey()).build();
        stored.setStatus(DetectionStatus.FALSE_POSITIVE);
        stored.setReviewedBy("reviewer");
        stored.setReviewedAt(LocalDateTime.now());
        detectionRepository.saveAndFlush(stored);
        DetectionRepository staleReads = mock(DetectionRepository.class, AdditionalAnswers.delegatesTo(detectionRepository));
        doAnswer(call -> List.of(staleCopy)).when(staleReads).findByDedupKeys(anyLong(), any());
        AnomalyWatchService staleService = new AnomalyWatchService(workflowRepository, staleReads, rulesStore, textStore,
                gate, evaluator, Clock.system(AnomalyWatchService.KST), 20_000, 0, publicBaseUrl);

        for (int i = 4; i < 7; i++) turn("anom-s-" + i, null);
        assertThat(staleService.scan(UNIVERSE)).isZero();

        Detection after = detectionRepository.findById(stored.getDetectionId()).orElseThrow();
        assertThat(after.getSeverity()).as("수와 등급은 따라간다").isEqualTo(AnomalySeverity.HIGH);
        assertThat(after.getStatus()).as("운영자의 처리는 남는다").isEqualTo(DetectionStatus.FALSE_POSITIVE);
        assertThat(after.getReviewedBy()).isEqualTo("reviewer");
    }

    @Test
    void rescanning_doesNotDuplicate_andKeepsAReviewedState() {
        limit(3);
        for (int i = 0; i < 4; i++) turn("anom-h-" + i, null);

        assertThat(service.scan(UNIVERSE)).isEqualTo(1);
        assertThat(service.scan(UNIVERSE)).isZero();

        var alert = detectionRepository.inRange(UNIVERSE, LocalDateTime.now().minusDays(2), LocalDateTime.now().plusDays(2),
                PageRequest.of(0, 10));
        assertThat(alert).hasSize(1);
        alert.get(0).setStatus(DetectionStatus.FALSE_POSITIVE);
        detectionRepository.saveAndFlush(alert.get(0));

        assertThat(service.scan(UNIVERSE)).isZero();
        assertThat(detectionRepository.inRange(UNIVERSE, LocalDateTime.now().minusDays(2),
                LocalDateTime.now().plusDays(2), PageRequest.of(0, 10)))
                .extracting(Detection::getStatus).containsExactly(DetectionStatus.FALSE_POSITIVE);
    }

    @Test
    void aUniverseThatHasNotTurnedTheWatchOn_isNotScanned() {
        limit(3);
        AnomalyRules off = rulesStore.load(UNIVERSE);
        off.setEnabled(false);
        rulesStore.save(UNIVERSE, off);
        for (int i = 0; i < 4; i++) turn("anom-o-" + i, null);

        assertThat(service.scan(UNIVERSE)).isZero();
    }

    @Test
    void turnsMadeWhileTheWatchWasOff_areNotCountedAfterItIsTurnedOn() {
        limit(3);
        AnomalyRules off = rulesStore.load(UNIVERSE);
        off.setEnabled(false);
        rulesStore.save(UNIVERSE, off);
        for (int i = 0; i < 4; i++) turnAt("anom-e-old-" + i, null, LocalDateTime.now().minusMinutes(30));

        AnomalyRules on = rulesStore.load(UNIVERSE);
        on.setEnabled(true);
        on.stampEnabledAt(rulesStore.load(UNIVERSE), LocalDateTime.now(AnomalyWatchService.KST).minusMinutes(10));
        rulesStore.save(UNIVERSE, on);
        for (int i = 0; i < 2; i++) turn("anom-e-new-" + i, null);
        assertThat(service.scan(UNIVERSE)).as("켠 뒤의 2건만 센다").isZero();

        for (int i = 2; i < 4; i++) turn("anom-e-new-" + i, null);
        assertThat(service.scan(UNIVERSE)).as("켠 뒤의 4건 ≥ 기준 3").isEqualTo(1);
    }

    @Test
    void theMomentTheWatchWasTurnedOn_isStampedByTheServer_andKeptWhileItStaysOn() {
        LocalDateTime turnedOn = LocalDateTime.of(2026, 11, 1, 9, 0);
        LocalDateTime later = turnedOn.plusDays(3);
        AnomalyRules wasOff = new AnomalyRules();
        AnomalyRules request = new AnomalyRules();
        request.setEnabled(true);
        request.setEnabledAt(LocalDateTime.of(2020, 1, 1, 0, 0));

        request.stampEnabledAt(wasOff, turnedOn);
        assertThat(request.getEnabledAt()).as("화면이 보낸 값은 버린다").isEqualTo(turnedOn);

        AnomalyRules again = new AnomalyRules();
        again.setEnabled(true);
        again.stampEnabledAt(request, later);
        assertThat(again.getEnabledAt()).as("켜진 채 저장하면 켠 시각이 그대로다").isEqualTo(turnedOn);

        AnomalyRules unreadable = new AnomalyRules();
        unreadable.setUnreadable(true);
        again.stampEnabledAt(unreadable, later);
        assertThat(again.getEnabledAt()).as("켜져 있었는지 모르면 자르지 않는다").isNull();
    }

    @Test
    void botAndEvalRuns_areNotCountedAsQueries() {
        limit(3);
        List.of("QUVI_BOT", "BOT_TEST", "EVAL", "REPORT").forEach(type -> turn("anom-b-" + type, type));

        assertThat(service.scan(UNIVERSE)).isZero();
    }

    @Test
    void anEntryTypeThatIsNotAPersonsQuery_isNotCounted_evenWhenNoListNamesIt() {
        limit(3);
        for (int i = 0; i < 4; i++) turn("anom-u-" + i, "SOME_NEW_AUTOMATION");
        for (int i = 0; i < 4; i++) turn("anom-u-test-" + i, "TEST");
        assertThat(service.scan(UNIVERSE)).as("WorkflowType 이 사람의 질의로 정한 유형만 센다").isZero();

        turn("anom-u-nl2sql", WorkflowType.NL2SQL);
        turn("anom-u-mcp", WorkflowType.MCP);
        turn("anom-u-null", null);
        turn("anom-u-nl2sql-2", WorkflowType.NL2SQL);
        assertThat(service.scan(UNIVERSE)).as("NL2SQL·MCP·종류가 빈 옛 행 4건 ≥ 기준 3").isEqualTo(1);
    }

    @Test
    void turnsAConversationTriggerOpened_areNotCountedAsQueries() {
        limit(3);
        for (int i = 0; i < 4; i++) turn("anom-t-" + i, i % 2 == 0 ? WorkflowType.TRIGGER : WorkflowType.BOT_TRIGGER);

        assertThat(service.scan(UNIVERSE)).isZero();
    }
}
