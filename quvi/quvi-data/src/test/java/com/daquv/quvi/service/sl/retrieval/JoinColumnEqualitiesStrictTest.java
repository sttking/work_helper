package com.daquv.quvi.service.sl.retrieval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.service.sl.QueryableTables;
import com.daquv.quvi.service.sl.expr.JoinExprAnalyzer;
import com.daquv.quvi.service.sl.SlAnalyzerContext;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;

/**
 * Purpose: invariant — Version 의 Semantic Layer Join 이 같다고 건 컬럼 쌍을 읽지 못하면 오류로 올라가고, 빈 결과로
 * 접혀 cache 되지 않는다. 빈 쌍은 역매핑에서 "근거 없음"이라, 실패가 조합 코드를 말없이 코드로 남기면 안 된다.
 * 빈 쌍은 "같다고 건 join 이 없다" 한 가지뿐이다.
 *
 * Rule: CM-A14
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class JoinColumnEqualitiesStrictTest {

    private static final Long VERSION = 7L;
    private static final String EXPR = "JOIN BR ON BR.BR_CD = ACCT.BR_CD";

    @Mock private SemanticJoinRepository joinRepository;
    @Mock private LayerVersionRepository layerVersionRepository;
    @Mock private SqlServiceFactory sqlServiceFactory;
    @Mock private SlAnalyzerContext slAnalyzerContext;

    private JoinAdjacencyIndexLoader loader() {
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION))
                .thenReturn(List.of(SemanticJoin.builder().versionId(VERSION).expr(EXPR).build()));
        when(layerVersionRepository.findById(anyLong())).thenReturn(Optional.empty());
        when(slAnalyzerContext.resolveDialectForVersion(any())).thenReturn("postgres");
        return new JoinAdjacencyIndexLoader(joinRepository, mock(QueryableTables.class),
                layerVersionRepository,
                new JoinExprAnalyzer(null, sqlServiceFactory, slAnalyzerContext));
    }

    @Test
    @DisplayName("join 조각 분석이 실패하면 던지고, 다음 호출은 다시 읽어 쌍을 돌려준다")
    void analysisFailurePropagatesAndIsNotCached() {
        JoinAdjacencyIndexLoader loader = loader();
        SqlAnalysisService failing = mock(SqlAnalysisService.class);
        when(failing.analyze(anyString(), anyBoolean())).thenThrow(new IllegalStateException("manifest 로드 실패"));
        when(sqlServiceFactory.createSqlAnalysis(any(), any(), any(), any()))
                .thenReturn(failing)
                .thenReturn(new SqlAnalysisService(null, "postgres"));

        assertThatThrownBy(() -> loader.columnEqualities(VERSION)).isInstanceOf(IllegalStateException.class);

        assertThat(loader.columnEqualities(VERSION)).hasSize(1);
    }

    @Test
    @DisplayName("Semantic Layer Join 을 읽지 못하면 던지고, 다음 호출은 다시 읽는다")
    void joinLookupFailurePropagatesAndIsNotCached() {
        JoinAdjacencyIndexLoader loader = loader();
        when(sqlServiceFactory.createSqlAnalysis(any(), any(), any(), any()))
                .thenReturn(new SqlAnalysisService(null, "postgres"));
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION))
                .thenThrow(new IllegalStateException("DB 오류"))
                .thenReturn(List.of(SemanticJoin.builder().versionId(VERSION).expr(EXPR).build()));

        assertThatThrownBy(() -> loader.columnEqualities(VERSION)).isInstanceOf(IllegalStateException.class);

        assertThat(loader.columnEqualities(VERSION)).hasSize(1);
    }

    @Test
    @DisplayName("Semantic Layer Join 이 없으면 빈 쌍이다 — 성공한 빈 읽기")
    void noJoinsIsTheOnlyEmptyCase() {
        JoinAdjacencyIndexLoader loader = loader();
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION)).thenReturn(List.of());

        assertThat(loader.columnEqualities(VERSION)).isEmpty();
    }
}
