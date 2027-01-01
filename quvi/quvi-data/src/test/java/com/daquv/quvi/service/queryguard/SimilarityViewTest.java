package com.daquv.quvi.service.queryguard;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.QueryGuardExecutionRepository;
import com.daquv.quvi.repository.QueryGuardSqlRepository;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteService;
import com.daquv.quvi.service.queryguard.gate.similarity.Neighbor;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityService;
import com.daquv.quvi.service.sql.PhysicalSqlGateways;
import com.daquv.quvi.service.sql.SqlExecutor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: refactor-safety — 유사도 검색 화면 둘(프로브·Bench)이 같은 이웃 수 범위, 같은 이웃 한 줄 모양,
 * 같은 "없는 DB Source" 거절을 돌려준다.
 */
class SimilarityViewTest {

    private static final long MISSING_CONN = 404L;

    @Test
    @DisplayName("이웃 수는 비면 기본값, 범위 밖이면 1~50 으로 접힌다")
    void clampsK() {
        assertThat(SimilarityView.clampK(null)).isEqualTo(10);
        assertThat(SimilarityView.clampK(0)).isEqualTo(1);
        assertThat(SimilarityView.clampK(-3)).isEqualTo(1);
        assertThat(SimilarityView.clampK(7)).isEqualTo(7);
        assertThat(SimilarityView.clampK(50)).isEqualTo(50);
        assertThat(SimilarityView.clampK(51)).isEqualTo(50);
    }

    @Test
    @DisplayName("이웃 한 줄은 sqlId·safeSql·score 순서의 세 키다")
    void neighborRowShape() {
        List<Map<String, Object>> rows = SimilarityView.neighbors(List.of(
                new Neighbor(3L, "SELECT 1 FROM a", 0.9),
                new Neighbor(-1L, "SELECT 2 FROM b", 0.4)));

        assertThat(rows).hasSize(2);
        assertThat(rows.get(0)).containsExactly(
                Map.entry("sqlId", 3L), Map.entry("safeSql", "SELECT 1 FROM a"), Map.entry("score", 0.9));
        assertThat(rows.get(1).get("sqlId")).isEqualTo(-1L);
    }

    @Test
    @DisplayName("없는 DB Source 는 두 화면 모두 NOT_FOUND 로 거절한다")
    void missingDbSourceIsRefusedTheSameWayOnBothScreens() {
        DbSourceRepository repository = mock(DbSourceRepository.class);
        when(repository.findById(MISSING_CONN)).thenReturn(Optional.empty());
        QueryGuardSimilarityProbeService probe = new QueryGuardSimilarityProbeService(
                mock(SimilarityService.class), mock(QueryGuardSqlLifecycleService.class),
                mock(QueryGuardSettingsResolver.class), repository, mock(SqlExecutor.class),
                PhysicalSqlGateways.passthrough(), mock(QueryGuardExecuteService.class),
                mock(QueryGuardTrialRunRegistry.class), mock(QueryGuardMeasurementOperator.class));

        DbSourceService dbSourceService = mock(DbSourceService.class);
        when(dbSourceService.findById(MISSING_CONN)).thenReturn(Optional.empty());
        QueryGuardSimilarityBenchService bench = new QueryGuardSimilarityBenchService(dbSourceService,
                mock(QueryGuardSqlLifecycleService.class), mock(QueryGuardSqlRepository.class),
                mock(QueryGuardExecutionRepository.class), mock(TextStoreService.class),
                new QueryGuardBenchLoadRegistry(), mock(SimilarityService.class));

        assertThatThrownBy(() -> probe.search(MISSING_CONN, "SELECT 1", null, null))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.NOT_FOUND));
        assertThatThrownBy(() -> bench.probe("u-1", MISSING_CONN, "SELECT 1", null))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.NOT_FOUND));
    }
}
