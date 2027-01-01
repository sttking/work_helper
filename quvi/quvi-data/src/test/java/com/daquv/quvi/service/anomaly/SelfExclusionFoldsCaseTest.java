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
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.UniverseConfigRows;
import com.daquv.quvi.repository.DetectionRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.prospector.DetectionCoverageService;

/**
 * Purpose: invariant — 운영자는 자기 계정을 대소문자만 바꾼 id 로도 제외 대상에 올리지 못하고, 제외 대상은 규칙 점검의 조회·Detection
 * 읽기·읽기 현황에 같은 대소문자 규칙으로 걸린다. 한쪽만 접으면 대소문자를 무시하는 DBMS 에서 자기 질의가 규칙 점검에서 조용히 빠진다.
 *
 * Rule: AW-I9
 */
class SelfExclusionFoldsCaseTest {

    private static final Long UNIVERSE = 7L;

    private final TextStoreService text = mock(TextStoreService.class);
    private DetectionService service;

    @BeforeEach
    void setUp() {
        SettingService setting = mock(SettingService.class);
        when(setting.universeIdOf("user1")).thenReturn(UNIVERSE);
        AnomalyFloorStore floor = new AnomalyFloorStore(UniverseConfigRows.inMemory(new HashMap<>()));
        service = new DetectionService(mock(DetectionRepository.class), mock(WorkflowRepository.class),
                new AnomalyRulesStore(text, floor), floor, setting, mock(DetectionCoverageService.class), ExecuteSqlReads.none(),
                Clock.systemUTC().withZone(ZoneId.of("Asia/Seoul")));
        when(text.read(TextStoreEntityType.ANOMALY_WATCH, "7", AnomalyRulesStore.FIELD)).thenReturn(null);
    }

    private static AnomalyRules excluding(String userId) {
        AnomalyRules rules = new AnomalyRules();
        AnomalyRules.Exclusion e = new AnomalyRules.Exclusion();
        e.setUserId(userId);
        e.setReason("load test");
        rules.getExclusions().add(e);
        return rules;
    }

    @Test
    void addingOnesOwnAccountInAnotherCaseIsRefused() {
        assertThatThrownBy(() -> service.saveRules("user1", excluding("USER1"))).isInstanceOf(BusinessException.class);

        verify(text, never()).write(any(), anyString(), anyString(), anyString());
    }

    @Test
    void anExclusionAppliesToEveryCaseOfTheAccount_inTheQueryAndInTheDetectionRead() {
        AnomalyRules rules = excluding("Svc-Batch");

        assertThat(rules.excludedUserKeys()).containsExactly("SVC-BATCH");
        assertThat(rules.excludes("svc-batch")).isTrue();
        LocalDateTime end = LocalDateTime.of(2026, 11, 3, 10, 0);
        List<Workflow> due = DetectionReadPlan.due(List.of(
                Workflow.builder().workflowId("s").userId("svc-batch").workflowEnd(end).build(),
                Workflow.builder().workflowId("k").userId("kim").workflowEnd(end).build()), Set.of(), rules);
        assertThat(due).extracting(Workflow::getWorkflowId).containsExactly("k");
    }
}
