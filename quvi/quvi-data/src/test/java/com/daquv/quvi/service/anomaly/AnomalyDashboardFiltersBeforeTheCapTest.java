package com.daquv.quvi.service.anomaly;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;

import com.daquv.quvi.fixture.UniverseConfigRows;
import com.daquv.quvi.entity.DetectionStatus;

import com.daquv.quvi.entity.AnomalyRuleType;
import com.daquv.quvi.entity.Detection;
import com.daquv.quvi.repository.DetectionRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.prospector.DetectionCoverageService;

/**
 * Purpose: invariant — 대시보드가 사용자·규칙 유형으로 거르면 그 조건을 조회 안에서 건다. 쪽(상한)을 자른 뒤에 걸면 기간이 길 때 오래된
 * 일치가 조용히 빠지고, 요약(탐지 수·대상 사용자)도 잘린 목록에서 센다. 질의 수(합계·시간대·사용자별)도 turn 행을 읽어 세지 않고 DB 가
 * 사용자 거름을 건 채 센다 — 읽어 세면 상한 너머 가장 최근 turn 이 조용히 빠진다. 요약의 Detection 수도 표에 실린 행이 아니라 DB 의
 * 묶음 수로 세어, 표의 상한을 넘는 기간에서도 전체를 말한다.
 */
class AnomalyDashboardFiltersBeforeTheCapTest {

    private static final Long UNIVERSE = 7L;
    private static final LocalDate DAY = LocalDate.of(2026, 11, 10);

    private final DetectionRepository alerts = mock(DetectionRepository.class);
    private final WorkflowRepository workflows = mock(WorkflowRepository.class);
    private DetectionService service;

    @BeforeEach
    void setUp() {
        SettingService setting = mock(SettingService.class);
        when(setting.universeIdOf(anyString())).thenReturn(UNIVERSE);
        TextStoreService text = mock(TextStoreService.class);
        AnomalyFloorStore floor = new AnomalyFloorStore(UniverseConfigRows.inMemory(new HashMap<>()));
        service = new DetectionService(alerts, workflows, new AnomalyRulesStore(text, floor), floor,
                setting, mock(DetectionCoverageService.class), ExecuteSqlReads.none());
        when(alerts.inRange(any(), any(), any(), any(Pageable.class))).thenReturn(List.of());
        when(alerts.inRangeByUser(any(), any(), any(), anyString(), any(Pageable.class))).thenReturn(List.of());
        when(alerts.inRangeByType(any(), any(), any(), any(), any(Pageable.class))).thenReturn(List.of());
        when(alerts.inRangeByUserAndType(any(), any(), any(), anyString(), any(), any(Pageable.class))).thenReturn(List.of());
    }

    @Test
    void aUserFilterIsAppliedInTheQuery() {
        service.dashboard("op", DAY.minusDays(30), DAY, "kim", null);

        verify(alerts).inRangeByUser(eq(UNIVERSE), any(LocalDateTime.class), any(LocalDateTime.class), eq("kim"), any(Pageable.class));
        verify(alerts, never()).inRange(any(), any(), any(), any(Pageable.class));
    }

    @Test
    void aRuleTypeFilterIsAppliedInTheQuery() {
        service.dashboard("op", DAY.minusDays(30), DAY, null, AnomalyRuleType.EXCESSIVE);

        verify(alerts).inRangeByType(eq(UNIVERSE), any(LocalDateTime.class), any(LocalDateTime.class),
                eq(AnomalyRuleType.EXCESSIVE), any(Pageable.class));
        verify(alerts, never()).inRange(any(), any(), any(), any(Pageable.class));
    }

    @Test
    void bothFiltersTogetherAreAppliedInTheQuery() {
        service.dashboard("op", DAY.minusDays(30), DAY, "kim", AnomalyRuleType.OFF_HOURS);

        verify(alerts).inRangeByUserAndType(eq(UNIVERSE), any(LocalDateTime.class), any(LocalDateTime.class), eq("kim"),
                eq(AnomalyRuleType.OFF_HOURS), any(Pageable.class));
    }

    @Test
    void withoutFiltersTheWholePageIsRead() {
        assertThat(service.dashboard("op", DAY.minusDays(30), DAY, null, null)).isNotNull();

        verify(alerts).inRange(eq(UNIVERSE), any(LocalDateTime.class), any(LocalDateTime.class), any(Pageable.class));
    }

    @Test
    void theQueryCountComesFromTheDatabaseWithTheUserFilterAndHasNoCap() {
        // KST 2026-11-10(화) 14시.
        when(workflows.countUserTurnsByHour(eq(UNIVERSE), any(), any(), any(), eq("kim")))
                .thenReturn(List.<Object[]>of(new Object[] {2026, 11, 10, 14, 60_000L}));
        when(workflows.countUserTurnsByUser(eq(UNIVERSE), any(), any(), any(), eq("kim")))
                .thenReturn(List.<Object[]>of(new Object[] {"kim", 60_000L}));

        DetectionService.Dashboard d = service.dashboard("op", DAY.minusDays(91), DAY, "kim", null);

        assertThat(d.summary().totalQueries()).isEqualTo(60_000L);
        assertThat(d.perUser()).containsExactly(new DetectionService.UserCount("kim", 60_000L, false));
        assertThat(d.heatmap()[1][14]).isEqualTo(60_000);
    }

    @Test
    void theSummaryCountsEveryDetectionEvenWhenTheTableIsCut() {
        when(alerts.countInRange(eq(UNIVERSE), any(), any())).thenReturn(List.<Object[]>of(
                new Object[] {"kim", AnomalyRuleType.EXCESSIVE, DetectionStatus.OPEN, 900L},
                new Object[] {"kim", AnomalyRuleType.EXCESSIVE, DetectionStatus.FALSE_POSITIVE, 100L},
                new Object[] {"lee", AnomalyRuleType.OFF_HOURS, DetectionStatus.CONFIRMED, 1_500L}));

        DetectionService.Dashboard d = service.dashboard("op", DAY.minusDays(30), DAY, null, null);

        assertThat(d.detectionTotal()).isEqualTo(2_500L);
        assertThat(d.summary().detected()).isEqualTo(2_400L);
        assertThat(d.summary().open()).isEqualTo(900L);
        assertThat(d.summary().falsePositive()).isEqualTo(100L);
        assertThat(d.summary().targetUsers()).isEqualTo(2L);
    }
}
