package com.daquv.quvi.service.anomaly;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;

import com.daquv.quvi.fixture.UniverseConfigRows;
import com.daquv.quvi.entity.Detection;
import com.daquv.quvi.entity.DetectionStatus;
import com.daquv.quvi.repository.DetectionRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.prospector.DetectionCoverageService;

/** Purpose: refactor-safety — 대시보드의 기본 기간과 처리 시각은 주입한 시계의 KST 날짜·시각을 따른다(벽시계에 기대지 않는다). */
class DetectionServiceClockTest {

    private static final ZoneId KST = AnomalyWatchService.KST;
    private static final Long UNIVERSE = 7L;

    private final DetectionRepository detections = mock(DetectionRepository.class);
    private DetectionService service;

    @BeforeEach
    void setUp() {
        SettingService setting = mock(SettingService.class);
        when(setting.universeIdOf("op")).thenReturn(UNIVERSE);
        TextStoreService text = mock(TextStoreService.class);
        AnomalyFloorStore floor = new AnomalyFloorStore(UniverseConfigRows.inMemory(new HashMap<>()));
        // 23:30 UTC 는 KST 로 다음 날 08:30 이다 — 날짜 경계가 KST 로 잡히는지 함께 본다.
        Clock clock = Clock.fixed(ZonedDateTime.of(2026, 11, 9, 23, 30, 0, 0, ZoneId.of("UTC")).toInstant(), KST);
        service = new DetectionService(detections, mock(WorkflowRepository.class), new AnomalyRulesStore(text, floor),
                floor, setting, mock(DetectionCoverageService.class), ExecuteSqlReads.none(), clock);
        when(detections.inRange(any(), any(), any(), any(Pageable.class))).thenReturn(List.of());
    }

    @Test
    void defaultRangeIsTheLastSevenKstDaysEndingToday() {
        service.dashboard("op", null, null, null, null);

        verify(detections).inRange(eq(UNIVERSE), eq(LocalDateTime.of(2026, 11, 4, 0, 0)),
                eq(LocalDateTime.of(2026, 11, 11, 0, 0)), any(Pageable.class));
    }

    @Test
    void reviewStampsTheInjectedClock() {
        Detection detection = Detection.builder().userId("user1").status(DetectionStatus.OPEN).build();
        when(detections.findByDetectionIdAndUniverseId(1L, UNIVERSE)).thenReturn(Optional.of(detection));
        when(detections.save(any(Detection.class))).thenAnswer(i -> i.getArgument(0));

        DetectionService.DetectionRow row = service.review("op", 1L, DetectionStatus.FALSE_POSITIVE);

        assertThat(row.reviewedAt()).isEqualTo(LocalDateTime.of(2026, 11, 10, 8, 30));
    }
}
