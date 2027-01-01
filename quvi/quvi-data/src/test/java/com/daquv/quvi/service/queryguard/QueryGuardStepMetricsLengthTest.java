package com.daquv.quvi.service.queryguard;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.QueryGuardRun;
import com.daquv.quvi.entity.QueryGuardRunStatus;
import com.daquv.quvi.repository.QueryGuardRunRepository;
import com.daquv.quvi.repository.QueryGuardSchedulerLockRepository;
import com.daquv.quvi.service.TextStoreService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import static com.daquv.quvi.fixture.JsonMaps.listAt;

/**
 * Purpose: incident — #2551. 단계 metrics 가 DbSource 마다 한 줄씩 늘어 4000 자를 넘으면 단계 종료 UPDATE 가
 * 실패해 step row 가 RUNNING 으로 남았다. 길이와 무관하게 단계가 끝나고, 화면이 읽는 metrics 가 잘리지 않는다.
 */
@ExtendWith(MockitoExtension.class)
class QueryGuardStepMetricsLengthTest {

    private static final String RUN_ID = "run-1";
    private static final long STEP_ID = 7L;

    @Mock private QueryGuardRunRepository repository;
    @Mock private TextStoreService textStoreService;
    @Mock private QueryGuardSchedulerLockRepository schedulerLockRepository;
    @Mock private InstanceIdProvider instanceIdProvider;
    @Mock private QueryGuardLiveCycleRegistry liveCycleRegistry;

    @InjectMocks private QueryGuardRunService service;

    private final Map<String, String> textStore = new HashMap<>();
    private QueryGuardRun step;

    @BeforeEach
    void setUp() {
        step = QueryGuardRun.builder()
                .id(STEP_ID).runId(RUN_ID).stepName("revalidate")
                .startedAt(LocalDateTime.now()).status(QueryGuardRunStatus.RUNNING)
                .build();
        when(repository.findById(STEP_ID)).thenReturn(Optional.of(step));
        lenient().when(repository.findByRunIdOrderByStartedAtAsc(RUN_ID)).thenReturn(List.of(step));
        // text_store 를 메모리 map 으로 — 쓴 것을 읽어 돌려준다.
        doAnswer(inv -> textStore.put(key(inv.getArgument(1), inv.getArgument(2)), inv.getArgument(3)))
                .when(textStoreService).write(eq(TextStoreEntityType.QUERY_GUARD_RUN), anyString(), anyString(), anyString());
        lenient().doAnswer(inv -> {
            List<String> ids = inv.getArgument(1);
            Map<String, String> out = new LinkedHashMap<>();
            for (String id : ids) {
                String v = textStore.get(key(id, inv.getArgument(2)));
                if (v != null) out.put(id, v);
            }
            return out;
        }).when(textStoreService).readBatch(eq(TextStoreEntityType.QUERY_GUARD_RUN), anyList(), anyString());
        lenient().when(repository.save(any(QueryGuardRun.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void metricsLongerThanTheOldColumnEndTheStepAndComeBackWhole() {
        String metrics = longMetrics(200);
        assertThat(metrics.length()).isGreaterThan(4000);

        service.endStep(STEP_ID, QueryGuardRunStatus.SUCCESS, null, metrics);

        assertThat(step.getStatus()).isEqualTo(QueryGuardRunStatus.SUCCESS);
        assertThat(step.getEndedAt()).isNotNull();
        List<Map<String, Object>> rows = service.getStepsForRun(RUN_ID);
        assertThat(rows).singleElement().satisfies(r -> {
            assertThat(r.get("id")).isEqualTo(STEP_ID);
            assertThat(r.get("metricsJson")).isEqualTo(metrics);
        });
    }

    @Test
    void cycleSummaryCarriesTheStepMetrics() {
        String metrics = longMetrics(200);
        QueryGuardRun cycle = QueryGuardRun.builder()
                .id(1L).runId(RUN_ID).stepName("cycle")
                .startedAt(LocalDateTime.now()).status(QueryGuardRunStatus.RUNNING)
                .build();
        when(repository.findByRunIdOrderByStartedAtAsc(RUN_ID)).thenReturn(List.of(cycle, step));

        service.endStep(STEP_ID, QueryGuardRunStatus.SUCCESS, null, metrics);

        List<Map<String, Object>> steps = listAt(service.buildSummaryForRun(RUN_ID), "steps");
        assertThat(steps).filteredOn(s -> "revalidate".equals(s.get("name")))
                .singleElement()
                .satisfies(s -> assertThat(s.get("metricsJson")).isEqualTo(metrics));
    }

    private static String key(String entityId, String field) {
        return entityId + "/" + field;
    }

    private static String longMetrics(int connections) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 1; i <= connections; i++) {
            if (i > 1) sb.append(',');
            sb.append("{\"dbConnectionId\":").append(i)
                    .append(",\"revalidated\":12,\"measured\":30,\"skipped\":0,\"stopped\":false}");
        }
        return sb.append(']').toString();
    }
}
