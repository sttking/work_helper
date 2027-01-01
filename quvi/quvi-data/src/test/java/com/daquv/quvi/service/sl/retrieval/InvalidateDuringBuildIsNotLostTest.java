package com.daquv.quvi.service.sl.retrieval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.context.ApplicationEventPublisher;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.QueryableTables;
import com.daquv.quvi.service.sl.expr.JoinExprAnalyzer;
import com.daquv.quvi.service.sl.EvalCaseSqlAnalyzer;
import com.daquv.quvi.service.universe.UniverseService;

/**
 * Purpose: invariant — build 가 입력을 읽은 뒤 도착한 무효화는 사라지지 않는다. 그 build 의 결과는 cache 에 남지 않고
 * 다음 read 가 다시 build 한다. 무효화가 지울 entry 가 아직 없던 구간이라, 결과를 그대로 넣으면 바뀌기 전 Expression·join·
 * Eval Case 로 만든 값이 다음 편집까지 나간다.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class InvalidateDuringBuildIsNotLostTest {

    private static final Long VERSION_ID = 42L;

    @Mock private SemanticExpressionRepository expressionRepository;
    @Mock private EvalCaseRepository evalCaseRepository;
    @Mock private TextStoreService textStoreService;
    @Mock private EvalCaseSqlAnalyzer evalCaseSqlAnalyzer;
    @Mock private LayerVersionRepository layerVersionRepository;
    @Mock private UniverseService universeService;
    @Mock private ApplicationEventPublisher eventPublisher;
    @Mock private SemanticJoinRepository joinRepository;
    @Mock private QueryableTables queryableTables;
    @Mock private JoinExprAnalyzer joinExprAnalyzer;

    @InjectMocks private ExpressionEvalCaseLabelLoader labelLoader;
    @InjectMocks private JoinAdjacencyIndexLoader joinLoader;

    private final AtomicInteger builds = new AtomicInteger();

    @Test
    @DisplayName("라벨 build 중 invalidate 되면 그 결과는 cache 에 남지 않고 다음 read 가 다시 build 한다")
    void labelBuildInvalidatedMidwayIsRebuiltOnNextRead() {
        givenLabelVersion();
        midLabelBuild(() -> labelLoader.invalidate(VERSION_ID));

        labelLoader.loadExpectedByEvalCaseId(VERSION_ID);
        labelLoader.loadExpectedByEvalCaseId(VERSION_ID);
        labelLoader.loadExpectedByEvalCaseId(VERSION_ID);

        assertThat(builds).hasValue(2);
    }

    @Test
    @DisplayName("라벨 build 중 invalidateAll 도 같다")
    void labelBuildSweptByInvalidateAllIsRebuiltOnNextRead() {
        givenLabelVersion();
        midLabelBuild(labelLoader::invalidateAll);

        labelLoader.loadExpectedByEvalCaseId(VERSION_ID);
        labelLoader.loadExpectedByEvalCaseId(VERSION_ID);

        assertThat(builds).hasValue(2);
    }

    @Test
    @DisplayName("cold version 의 라벨 build 중 저장된 Eval Case 는 다음 read 의 build 가 읽는다")
    void evalCaseSavedDuringColdLabelBuildIsNotLost() {
        // cold version 의 Eval Case 저장은 "다음 build 가 읽는다" 에 기댄다 — 이미 돌던 build 는 그 행을 읽기 전이다.
        givenLabelVersion();
        midLabelBuild(() -> labelLoader.recomputeEvalCaseId(VERSION_ID, 7L, "q", "SELECT 1"));

        labelLoader.loadExpectedByEvalCaseId(VERSION_ID);
        labelLoader.loadExpectedByEvalCaseId(VERSION_ID);

        assertThat(builds).hasValue(2);
    }

    @Test
    @DisplayName("join 인접 build 중 invalidate 되면 그 결과는 cache 에 남지 않는다")
    void joinAdjacencyInvalidatedMidwayIsRebuiltOnNextRead() {
        midJoinRead(() -> joinLoader.invalidate(VERSION_ID));

        joinLoader.load(VERSION_ID);
        joinLoader.load(VERSION_ID);
        joinLoader.load(VERSION_ID);

        assertThat(builds).hasValue(2);
    }

    @Test
    @DisplayName("join 컬럼 등식 build 중 invalidate 되면 그 결과는 cache 에 남지 않는다")
    void columnEqualitiesInvalidatedMidwayAreRebuiltOnNextRead() {
        midJoinRead(() -> joinLoader.invalidate(VERSION_ID));

        joinLoader.columnEqualities(VERSION_ID);
        joinLoader.columnEqualities(VERSION_ID);
        joinLoader.columnEqualities(VERSION_ID);

        assertThat(builds).hasValue(2);
    }

    private void givenLabelVersion() {
        LayerVersion lv = mock(LayerVersion.class);
        when(lv.getVersionId()).thenReturn(VERSION_ID);
        when(layerVersionRepository.findById(VERSION_ID)).thenReturn(Optional.of(lv));
        when(universeService.dialectHintForUniverse(any())).thenReturn("postgres");
    }

    // 첫 build 가 Eval Case 를 읽은 직후에만 무효화를 끼운다.
    private void midLabelBuild(Runnable invalidation) {
        when(evalCaseRepository.findByVersionIdOrderByIdAsc(VERSION_ID)).thenAnswer(inv -> {
            if (builds.incrementAndGet() == 1) invalidation.run();
            return List.of();
        });
    }

    private void midJoinRead(Runnable invalidation) {
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenAnswer(inv -> {
            if (builds.incrementAndGet() == 1) invalidation.run();
            return List.of();
        });
    }
}
