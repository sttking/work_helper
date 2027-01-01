package com.daquv.quvi.service.anomaly;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.ZoneId;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import com.daquv.quvi.fixture.UniverseConfigRows;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.DetectionRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.prospector.DetectionCoverageService;

/** Purpose: incident — 저장된 규칙을 읽지 못한 채 규칙 저장이 오면 기본값으로 덮어쓰지 않고 거절한다(저장된 기준값·제외 대상 보존). */
class DetectionServiceSaveRulesTest {

    private static final Long UNIVERSE = 7L;

    private final TextStoreService text = mock(TextStoreService.class);
    private DetectionService service;

    @BeforeEach
    void setUp() {
        SettingService setting = mock(SettingService.class);
        when(setting.universeIdOf("op")).thenReturn(UNIVERSE);
        AnomalyFloorStore floor = new AnomalyFloorStore(UniverseConfigRows.inMemory(new HashMap<>()));
        service = new DetectionService(mock(DetectionRepository.class), mock(WorkflowRepository.class),
                new AnomalyRulesStore(text, floor), floor, setting, mock(DetectionCoverageService.class), ExecuteSqlReads.none(),
                Clock.systemUTC().withZone(ZoneId.of("Asia/Seoul")));
    }

    @Test
    void refusesToSaveOverARulesValueThatCouldNotBeRead() {
        when(text.read(TextStoreEntityType.ANOMALY_WATCH, "7", AnomalyRulesStore.FIELD)).thenReturn("{not json");

        assertThatThrownBy(() -> service.saveRules("op", new AnomalyRules())).isInstanceOf(BusinessException.class);

        verify(text, never()).write(any(), anyString(), anyString(), anyString());
    }

    @Test
    void refusesWhenTheReadItselfFails() {
        when(text.read(TextStoreEntityType.ANOMALY_WATCH, "7", AnomalyRulesStore.FIELD))
                .thenThrow(new IllegalStateException("db down"));

        assertThatThrownBy(() -> service.saveRules("op", new AnomalyRules())).isInstanceOf(BusinessException.class);

        verify(text, never()).write(any(), anyString(), anyString(), anyString());
    }

    @Test
    void savesWhenNothingHasBeenStoredYet() {
        when(text.read(TextStoreEntityType.ANOMALY_WATCH, "7", AnomalyRulesStore.FIELD)).thenReturn(null);

        assertThat(service.saveRules("op", new AnomalyRules())).isNotNull();

        verify(text).write(any(), anyString(), anyString(), anyString());
    }

    // incident — 제외 대상이 200개를 넘어도 저장이 성공한 듯 뒤의 계정이 말없이 빠졌고, null 갈래는 500 이었다.
    @Test
    void refusesMoreExclusionsThanTheCapInsteadOfDroppingTheRest() {
        when(text.read(TextStoreEntityType.ANOMALY_WATCH, "7", AnomalyRulesStore.FIELD)).thenReturn(null);
        AnomalyRules rules = new AnomalyRules();
        for (int i = 0; i <= AnomalyRules.MAX_EXCLUSIONS; i++) rules.getExclusions().add(exclusion("svc" + i, "r"));

        assertThatThrownBy(() -> service.saveRules("op", rules)).isInstanceOf(BusinessException.class)
                .hasMessageContaining("최대 200개");

        verify(text, never()).write(any(), anyString(), anyString(), anyString());
    }

    @Test
    void countsDistinctAccountsSoDuplicatesAndBlanksDoNotTripTheCap() {
        when(text.read(TextStoreEntityType.ANOMALY_WATCH, "7", AnomalyRulesStore.FIELD)).thenReturn(null);
        AnomalyRules rules = new AnomalyRules();
        for (int i = 0; i < AnomalyRules.MAX_EXCLUSIONS; i++) rules.getExclusions().add(exclusion("svc" + i, "r"));
        rules.getExclusions().add(exclusion("SVC0", "dup"));
        rules.getExclusions().add(exclusion("  ", "blank"));

        assertThat(service.saveRules("op", rules)).isNotNull();
    }

    @Test
    void refusesAReasonLongerThanTheCapInsteadOfCuttingIt() {
        when(text.read(TextStoreEntityType.ANOMALY_WATCH, "7", AnomalyRulesStore.FIELD)).thenReturn(null);
        AnomalyRules rules = new AnomalyRules();
        rules.getExclusions().add(exclusion("svc", "x".repeat(AnomalyRules.MAX_EXCLUSION_REASON + 1)));

        assertThatThrownBy(() -> service.saveRules("op", rules)).isInstanceOf(BusinessException.class);

        verify(text, never()).write(any(), anyString(), anyString(), anyString());
    }

    @Test
    void treatsNullSectionsAndNullListAsDefaults() {
        when(text.read(TextStoreEntityType.ANOMALY_WATCH, "7", AnomalyRulesStore.FIELD)).thenReturn(null);
        AnomalyRules rules = new AnomalyRules();
        rules.setExclusions(null);
        rules.setExcessive(null);
        rules.setOffHours(null);
        rules.setRepeat(null);
        rules.setPattern(null);
        rules.setReview(null);

        AnomalyRules saved = service.saveRules("op", rules);

        assertThat(saved.getExclusions()).isEmpty();
        assertThat(saved.getExcessive().getDailyLimit()).isEqualTo(150);
    }

    private static AnomalyRules.Exclusion exclusion(String userId, String reason) {
        AnomalyRules.Exclusion e = new AnomalyRules.Exclusion();
        e.setUserId(userId);
        e.setReason(reason);
        return e;
    }
}
