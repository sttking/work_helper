package com.daquv.quvi.service.queryguard;

import com.daquv.quvi.entity.QueryGuardRun;
import com.daquv.quvi.entity.QueryGuardRunStatus;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.QueryGuardRunRepository;
import com.daquv.quvi.service.TextStoreService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 사이클 목록은 단계가 SUCCESS 로 끝났어도 DB Source 하나를 멈췄거나 재지 못한 단계를 이름으로 내보낸다.
 * 단계 row 는 그 DB Source 의 metrics 행에만 사유를 남기고 SUCCESS 로 닫히므로, 이것이 없으면 실행 이력은 카드가
 * 「일부만 실측」이라 부르는 밤을 초록 SUCCESS 로 적는다. Pool 재동기 실패는 실측 문제가 아니라 세지 않는다.
 */
@ExtendWith(MockitoExtension.class)
class QueryGuardCycleListPartlyMeasuredTest {

    @Mock
    private QueryGuardRunRepository repository;

    @Mock
    private TextStoreService textStoreService;

    @InjectMocks
    private QueryGuardRunService service;

    private final List<QueryGuardRun> rows = new ArrayList<>();
    private final Map<String, String> metrics = new HashMap<>();
    private long nextId = 1;

    @Test
    void 멈추거나_재지_못한_DB_Source_가_있는_단계만_이름으로_내보낸다() {
        step("halted", "revalidate", "[{\"dbConnectionId\":1,\"measured\":3,\"skipped\":0},"
                + "{\"dbConnectionId\":2,\"measured\":0,\"skipped\":0,\"haltReason\":\"no operator\"}]");
        step("halted", "promote_candidate", "[{\"dbConnectionId\":1,\"promoted\":0,\"measured\":1,\"skipped\":2}]");
        step("halted", "tune_blocked", "[{\"dbConnectionId\":1,\"error\":\"boom\"}]");
        step("halted", "resync_pool", "[{\"dbConnectionId\":1,\"error\":\"resync failed\"}]");
        step("halted", "purge", "{\"verdictsDeleted\":0,\"verdictRetentionDays\":30}");

        Map<String, Object> row = listOnly("halted");

        assertThat(row.get("status")).isEqualTo("SUCCESS");
        assertThat(row.get("stepsCompleted")).isEqualTo(5);
        assertThat(row.get("partlyMeasuredSteps"))
                .isEqualTo(List.of("revalidate", "promote_candidate", "tune_blocked"));
    }

    @Test
    void 모든_DB_Source_를_잰_밤은_비어_있다() {
        step("clean", "revalidate", "[{\"dbConnectionId\":1,\"measured\":3,\"skipped\":0}]");
        step("clean", "promote_candidate", "[{\"dbConnectionId\":1,\"promoted\":1,\"measured\":2,\"skipped\":0}]");
        step("clean", "tune_blocked", "[{\"dbConnectionId\":1,\"tuningAttempts\":0}]");
        step("clean", "resync_pool", "[{\"dbConnectionId\":1,\"poolResynced\":true}]");
        step("clean", "purge", "{\"verdictsDeleted\":0}");

        assertThat(listOnly("clean").get("partlyMeasuredSteps")).isEqualTo(List.of());
    }

    private void step(String runId, String stepName, String metricsJson) {
        QueryGuardRun r = QueryGuardRun.builder()
                .id(nextId++)
                .runId(runId)
                .stepName(stepName)
                .startedAt(LocalDateTime.of(2026, 3, 4, 2, 0))
                .endedAt(LocalDateTime.of(2026, 3, 4, 2, 5))
                .status(QueryGuardRunStatus.SUCCESS)
                .build();
        rows.add(r);
        metrics.put(String.valueOf(r.getId()), metricsJson);
    }

    private Map<String, Object> listOnly(String runId) {
        QueryGuardRun cycle = QueryGuardRun.builder()
                .id(nextId++)
                .runId(runId)
                .stepName("cycle")
                .startedAt(LocalDateTime.of(2026, 3, 4, 2, 0))
                .endedAt(LocalDateTime.of(2026, 3, 4, 2, 30))
                .status(QueryGuardRunStatus.SUCCESS)
                .build();
        rows.add(cycle);
        Pageable page = PageRequest.of(0, 30);
        when(repository.findRunIdsOrderByStartedAtDesc(any())).thenReturn(new PageImpl<>(List.of(runId), page, 1));
        when(repository.findByRunIdIn(List.of(runId))).thenReturn(rows);
        when(textStoreService.readBatch(eq(TextStoreEntityType.QUERY_GUARD_RUN), anyList(), eq("metrics_json")))
                .thenReturn(metrics);
        return service.listCycles(page).getContent().get(0);
    }
}
