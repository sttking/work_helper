package com.daquv.quvi.service.anomaly;

import com.daquv.quvi.fixture.UniverseConfigRows;
import com.daquv.quvi.entity.AnomalyRuleType;
import com.daquv.quvi.entity.AnomalySeverity;
import com.daquv.quvi.entity.Detection;
import com.daquv.quvi.entity.DetectionStatus;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.DetectionRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Universe 의 규칙은 배포 하한 아래로 내려가지 못하고(저장 때 거절, 읽을 때도 다시 걸린다), 하한이 덮어 보인 값을
 * 그대로 저장해도 Universe 가 저장해 둔 값(제외 대상 포함)은 지워지지 않는다. 자기 조회에 걸린 탐지는 자기가 처리하지 못하고 자기
 * 계정을 제외 대상에 올리지도 못한다. 하한은 깨져도 풀리는 쪽으로 실패하지 않는다.
 *
 * Rule: AW-I2, AW-I8, AW-I9, AW-I12
 */
class AnomalyFloorTest {

    private static final Long UNIVERSE = 7L;

    private final Map<String, String> db = new HashMap<>();
    private final Map<Long, UniverseConfig> configRows = new HashMap<>();
    private AnomalyRulesStore rulesStore;
    private AnomalyFloorStore floorStore;
    private DetectionService service;
    private DetectionRepository alerts;

    @BeforeEach
    void setUp() {
        TextStoreService text = mock(TextStoreService.class);
        when(text.read(any(TextStoreEntityType.class), anyString(), anyString()))
                .thenAnswer(i -> db.get(i.getArgument(1) + "/" + i.getArgument(2)));
        doAnswer(i -> db.put(i.getArgument(1) + "/" + i.getArgument(2), i.getArgument(3)))
                .when(text).write(any(TextStoreEntityType.class), anyString(), anyString(), anyString());
        floorStore = new AnomalyFloorStore(UniverseConfigRows.inMemory(configRows));
        rulesStore = new AnomalyRulesStore(text, floorStore);
        alerts = mock(DetectionRepository.class);
        SettingService setting = mock(SettingService.class);
        when(setting.universeIdOf(anyString())).thenReturn(UNIVERSE);
        service = new DetectionService(alerts, mock(WorkflowRepository.class), rulesStore, floorStore, setting,
                mock(com.daquv.quvi.service.prospector.DetectionCoverageService.class), ExecuteSqlReads.none());
    }

    @Test
    void defaultFloor_keepsEveryRuleAndTheReviewOn() {
        AnomalyRules off = new AnomalyRules();
        off.getExcessive().setEnabled(false);
        off.getReview().setEnabled(false);

        assertThatThrownBy(() -> service.saveRules("ua", off)).isInstanceOf(BusinessException.class);
    }

    @Test
    void storedRulesBelowAFloorRaisedLater_areLiftedWhenRead() {
        AnomalyFloor open = new AnomalyFloor();
        open.setReviewRequired(false);
        open.setRequiredRules(EnumSet.noneOf(AnomalyRuleType.class));
        floorStore.save(open);
        AnomalyRules rules = new AnomalyRules();
        rules.getExcessive().setEnabled(false);
        rules.getExcessive().setDailyLimit(900);
        rulesStore.save(UNIVERSE, rules);

        AnomalyFloor tight = new AnomalyFloor();
        tight.setRequiredRules(EnumSet.of(AnomalyRuleType.EXCESSIVE));
        tight.setMaxDailyLimit(300);
        floorStore.save(tight);

        AnomalyRules effective = rulesStore.loadEffective(UNIVERSE);
        assertThat(effective.getExcessive().isEnabled()).isTrue();
        assertThat(effective.getExcessive().getDailyLimit()).isEqualTo(300);
    }

    @Test
    void thresholdAboveTheCap_isRefused() {
        AnomalyFloor tight = new AnomalyFloor();
        tight.setMaxDailyLimit(200);
        floorStore.save(tight);
        AnomalyRules rules = new AnomalyRules();
        rules.getExcessive().setDailyLimit(500);

        assertThatThrownBy(() -> service.saveRules("ua", rules)).isInstanceOf(BusinessException.class);
        rules.getExcessive().setDailyLimit(200);
        assertThat(service.saveRules("ua", rules).getExcessive().getDailyLimit()).isEqualTo(200);
    }

    @Test
    void repeatAndTableCaps_neverPullTheEffectiveThresholdBelowTwo() {
        AnomalyFloor tight = new AnomalyFloor();
        tight.setMaxMinRepeats(1);
        tight.setMaxMinTables(1);
        floorStore.save(tight);
        rulesStore.save(UNIVERSE, new AnomalyRules());

        AnomalyRules effective = rulesStore.loadEffective(UNIVERSE);
        assertThat(effective.getRepeat().getMinRepeats()).isEqualTo(2);
        assertThat(effective.getPattern().getMinTables()).isEqualTo(2);

        AnomalyRules rules = new AnomalyRules();
        rules.getRepeat().setMinRepeats(2);
        rules.getPattern().setMinTables(2);
        assertThat(service.saveRules("ua", rules).getRepeat().getMinRepeats()).isEqualTo(2);
    }

    @Test
    void aRequiredOffHoursRule_cannotBeLeftOnWithAnEmptyInterval() {
        AnomalyRules empty = new AnomalyRules();
        empty.getOffHours().setStartHour(3);
        empty.getOffHours().setEndHour(3);

        assertThatThrownBy(() -> service.saveRules("ua", empty)).isInstanceOf(BusinessException.class);

        AnomalyFloor open = new AnomalyFloor();
        open.setRequiredRules(EnumSet.noneOf(AnomalyRuleType.class));
        floorStore.save(open);
        rulesStore.save(UNIVERSE, empty);
        floorStore.save(new AnomalyFloor());

        AnomalyRules effective = rulesStore.loadEffective(UNIVERSE);
        assertThat(AnomalyDetector.within(23, effective.getOffHours())).isTrue();
    }

    @Test
    void offHoursAndPatternThresholds_cannotBeMovedPastTheirFloorToNeverFire() {
        AnomalyFloor tight = new AnomalyFloor();
        tight.setMaxMinQueries(5);
        tight.setMinWindowMinutes(10);
        floorStore.save(tight);

        AnomalyRules huge = new AnomalyRules();
        huge.getOffHours().setMinQueries(100000);
        assertThatThrownBy(() -> service.saveRules("ua", huge)).isInstanceOf(BusinessException.class);
        AnomalyRules narrow = new AnomalyRules();
        narrow.getPattern().setWindowMinutes(1);
        assertThatThrownBy(() -> service.saveRules("ua", narrow)).isInstanceOf(BusinessException.class);

        AnomalyRules stored = new AnomalyRules();
        stored.getOffHours().setMinQueries(100000);
        stored.getPattern().setWindowMinutes(1);
        rulesStore.save(UNIVERSE, stored);
        AnomalyRules effective = rulesStore.loadEffective(UNIVERSE);
        assertThat(effective.getOffHours().getMinQueries()).isEqualTo(5);
        assertThat(effective.getPattern().getWindowMinutes()).isEqualTo(10);
    }

    @Test
    void brokenFloor_standsAsTheStrictDefault() {
        configRows.put(UniverseConfig.DEPLOYMENT_ROW_ID, UniverseConfig.builder()
                .universeId(UniverseConfig.DEPLOYMENT_ROW_ID).anomalyFloor("{not json").build());

        AnomalyFloor floor = floorStore.load();
        assertThat(floor.isReviewRequired()).isTrue();
        assertThat(floor.getRequiredRules()).containsExactlyInAnyOrder(AnomalyRuleType.values());
    }

    @Test
    void exclusions_areStampedByTheServer_andRefusedWhenTheFloorForbidsThem() {
        AnomalyRules rules = new AnomalyRules();
        AnomalyRules.Exclusion e = new AnomalyRules.Exclusion();
        e.setUserId(" svc-batch ");
        e.setReason("야간 배치 계정");
        e.setAddedBy("forged");
        rules.getExclusions().add(e);

        AnomalyRules saved = service.saveRules("ua", rules);
        assertThat(saved.getExclusions()).hasSize(1);
        assertThat(saved.getExclusions().get(0).getUserId()).isEqualTo("svc-batch");
        assertThat(saved.getExclusions().get(0).getAddedBy()).isEqualTo("ua");

        AnomalyFloor none = new AnomalyFloor();
        none.setAllowExclusions(false);
        floorStore.save(none);
        assertThatThrownBy(() -> service.saveRules("ua", rules)).isInstanceOf(BusinessException.class);
        assertThat(rulesStore.loadEffective(UNIVERSE).getExclusions()).isEmpty();
    }

    @Test
    void savingTheFloorAppliedView_whileExclusionsAreForbidden_keepsTheStoredExclusionsForWhenTheyAreAllowedAgain() {
        AnomalyRules rules = new AnomalyRules();
        AnomalyRules.Exclusion e = new AnomalyRules.Exclusion();
        e.setUserId("svc-batch");
        e.setReason("야간 배치 계정");
        rules.getExclusions().add(e);
        service.saveRules("ub", rules);

        AnomalyFloor none = new AnomalyFloor();
        none.setAllowExclusions(false);
        floorStore.save(none);
        AnomalyRules shown = rulesStore.loadEffective(UNIVERSE);
        assertThat(shown.getExclusions()).isEmpty();
        shown.setRecipient("ops");
        assertThat(service.saveRules("ua", shown).getExclusions()).isEmpty();

        floorStore.save(new AnomalyFloor());
        assertThat(rulesStore.loadEffective(UNIVERSE).getExclusions()).singleElement().satisfies(kept -> {
            assertThat(kept.getUserId()).isEqualTo("svc-batch");
            assertThat(kept.getAddedBy()).isEqualTo("ub");
        });
        assertThat(rulesStore.loadEffective(UNIVERSE).getRecipient()).isEqualTo("ops");
    }

    @Test
    void savingTheFloorAppliedView_keepsTheUniversesOwnValuesTheFloorOverrode_butTakesTheOnesTheOperatorChanged() {
        AnomalyFloor open = new AnomalyFloor();
        open.setReviewRequired(false);
        open.setRequiredRules(EnumSet.noneOf(AnomalyRuleType.class));
        floorStore.save(open);
        AnomalyRules rules = new AnomalyRules();
        rules.getRepeat().setEnabled(false);
        rules.getExcessive().setDailyLimit(900);
        rules.getOffHours().setMinQueries(50);
        rules.getPattern().setWindowMinutes(1);
        service.saveRules("ua", rules);

        AnomalyFloor tight = new AnomalyFloor();
        tight.setMaxDailyLimit(300);
        tight.setMaxMinQueries(5);
        tight.setMinWindowMinutes(10);
        floorStore.save(tight);
        AnomalyRules shown = rulesStore.loadEffective(UNIVERSE);
        assertThat(shown.getRepeat().isEnabled()).isTrue();
        shown.getOffHours().setMinQueries(3);
        AnomalyRules effective = service.saveRules("ua", shown);
        assertThat(effective.getExcessive().getDailyLimit()).isEqualTo(300);
        assertThat(effective.getOffHours().getMinQueries()).isEqualTo(3);

        floorStore.save(open);
        AnomalyRules loosened = rulesStore.loadEffective(UNIVERSE);
        assertThat(loosened.getRepeat().isEnabled()).isFalse();
        assertThat(loosened.getExcessive().getDailyLimit()).isEqualTo(900);
        assertThat(loosened.getOffHours().getMinQueries()).isEqualTo(3);
        assertThat(loosened.getPattern().getWindowMinutes()).isEqualTo(1);
    }

    @Test
    void aWatchThatIsOff_raisesNoBadge_evenWithOpenDetectionsLeftFromWhenItWasOn() {
        when(alerts.countByUniverseIdAndStatusAndUserIdNot(UNIVERSE, DetectionStatus.OPEN, "ua")).thenReturn(3L);

        assertThat(service.openCount("ua")).isEqualTo(new DetectionService.OpenCount(false, 0));

        AnomalyRules on = new AnomalyRules();
        on.setEnabled(true);
        rulesStore.save(UNIVERSE, on);

        assertThat(service.openCount("ua")).isEqualTo(new DetectionService.OpenCount(true, 3));
    }

    @Test
    void aDetectionOnYourOwnQueries_cannotBeReviewedByYou() {
        Detection own = Detection.builder().detectionId(1L).universeId(UNIVERSE).userId("ua")
                .ruleType(AnomalyRuleType.EXCESSIVE).severity(AnomalySeverity.HIGH).status(DetectionStatus.OPEN)
                .occurredAt(LocalDateTime.now()).detectedAt(LocalDateTime.now()).reason("r").dedupKey("k").build();
        when(alerts.findByDetectionIdAndUniverseId(1L, UNIVERSE)).thenReturn(Optional.of(own));

        assertThatThrownBy(() -> service.review("ua", 1L, DetectionStatus.FALSE_POSITIVE))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Detection");
        assertThat(own.getStatus()).isEqualTo(DetectionStatus.OPEN);
    }

    @Test
    void yourOwnAccount_cannotBeExcludedByYou_butStaysExcludedWhenAnotherOperatorAddedIt() {
        AnomalyRules rules = new AnomalyRules();
        AnomalyRules.Exclusion self = new AnomalyRules.Exclusion();
        self.setUserId("ua");
        self.setAddedBy("ub");
        rules.getExclusions().add(self);

        assertThatThrownBy(() -> service.saveRules("ua", rules)).isInstanceOf(BusinessException.class);
        assertThat(rulesStore.loadEffective(UNIVERSE).getExclusions()).isEmpty();

        assertThat(service.saveRules("ub", rules).getExclusions().get(0).getAddedBy()).isEqualTo("ub");
        assertThat(service.saveRules("ua", rules).getExclusions())
                .singleElement().satisfies(e -> assertThat(e.getAddedBy()).isEqualTo("ub"));
    }
}
