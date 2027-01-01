package com.daquv.quvi.service.eval;

import com.daquv.quvi.fixture.BeanProviders;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.federation.federationsql.FederationSqlRunner;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.EvalCaseSqlAnalyzer;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.eval.canon.ColumnNotationLookup;
import com.daquv.quvi.service.eval.derive.ColumnAdditivityLookup;
import com.daquv.quvi.service.eval.spill.GradingSpill;
import com.daquv.quvi.service.universe.UniverseService;

import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

/**
 * 단위 테스트가 {@link EvalComparisonService} 와 그 심판({@link EvalComparisonJudge})을 세우는 자리 — 테스트가 고르지 않은 협력자는 null 이 아니라 배포가 실제로
 * 가질 수 있는 꺼진 모양이다: Semantic Layer 에 가산성·Notation 선언이 없고, spill 경로가 없고, gold 가 source 를 걸치지
 * 않고, Query Guard 가 없다. null 을 넘기면 테스트가 프로덕션이 타지 않는 분기를 탄다.
 */
final class EvalComparisonServiceFixtures {

    private EvalComparisonServiceFixtures() {
    }

    /** 구동 없이 심판만 — pred 는 {@link PredResponse} 로 직접 넣는다. 고르지 않은 협력자는 {@link Builder} 와 같은 꺼진 모양이다. */
    static EvalComparisonJudge judgeOver(SqlExecutor sqlExecutor, ReverseCodeMappingApplier reverseCodeMappingApplier,
                                         SemanticSqlGateway semanticSqlGateway, SlVersionService slVersionService,
                                         UniverseService universeService) {
        return newJudge(sqlExecutor, reverseCodeMappingApplier, mock(EvalCaseSqlAnalyzer.class), semanticSqlGateway,
                slVersionService, universeService, new GradingSpill(null, 0, null), singleSourceGold(), null);
    }

    private static EvalComparisonJudge newJudge(SqlExecutor sqlExecutor,
                                                ReverseCodeMappingApplier reverseCodeMappingApplier,
                                                EvalCaseSqlAnalyzer evalCaseSqlAnalyzer,
                                                SemanticSqlGateway semanticSqlGateway, SlVersionService slVersionService,
                                                UniverseService universeService, GradingSpill gradingSpill,
                                                FederationSqlRunner goldFederation,
                                                QueryGuardGateService queryGuardGate) {
        SemanticTableRepository noTables = mock(SemanticTableRepository.class);
        SemanticColumnRepository noColumns = mock(SemanticColumnRepository.class);
        return new EvalComparisonJudge(sqlExecutor, reverseCodeMappingApplier, evalCaseSqlAnalyzer,
                semanticSqlGateway, slVersionService, universeService,
                new ColumnAdditivityLookup(noTables, noColumns), new ColumnNotationLookup(noTables, noColumns),
                gradingSpill, goldFederation, mock(SemanticService.class),
                queryGuardGate == null ? BeanProviders.absent() : BeanProviders.of(queryGuardGate));
    }

    private static FederationSqlRunner singleSourceGold() {
        FederationSqlRunner runner = mock(FederationSqlRunner.class);
        lenient().when(runner.prepare(any(), any())).thenReturn(Optional.empty());
        return runner;
    }

    static Builder over(SqlExecutor sqlExecutor, TextStoreService textStoreService,
                        ReverseCodeMappingApplier reverseCodeMappingApplier, SemanticSqlGateway semanticSqlGateway,
                        SlVersionService slVersionService, UniverseService universeService) {
        return new Builder(sqlExecutor, textStoreService, reverseCodeMappingApplier, semanticSqlGateway,
                slVersionService, universeService);
    }

    static final class Builder {

        private final SqlExecutor sqlExecutor;
        private final TextStoreService textStoreService;
        private final ReverseCodeMappingApplier reverseCodeMappingApplier;
        private final SemanticSqlGateway semanticSqlGateway;
        private final SlVersionService slVersionService;
        private final UniverseService universeService;
        // createShared 가 분석기를 내지 않는다 — 분석기 생성이 실패한 배포처럼 gold 후처리가 no-op 으로 내려간다.
        private EvalCaseSqlAnalyzer evalCaseSqlAnalyzer = mock(EvalCaseSqlAnalyzer.class);
        private GradingSpill gradingSpill = new GradingSpill(null, 0, null);
        private FederationSqlRunner goldFederation = singleSourceGold();
        private QueryGuardGateService queryGuardGate;
        // turn 0 을 선언하지 않은 케이스 — 기대 종류와 Gold 실행 좌표가 비어 있다.
        private EvalCaseRepository evalCases = mock(EvalCaseRepository.class);

        private Builder(SqlExecutor sqlExecutor, TextStoreService textStoreService,
                        ReverseCodeMappingApplier reverseCodeMappingApplier, SemanticSqlGateway semanticSqlGateway,
                        SlVersionService slVersionService, UniverseService universeService) {
            this.sqlExecutor = sqlExecutor;
            this.textStoreService = textStoreService;
            this.reverseCodeMappingApplier = reverseCodeMappingApplier;
            this.semanticSqlGateway = semanticSqlGateway;
            this.slVersionService = slVersionService;
            this.universeService = universeService;
        }

        Builder evalCaseSqlAnalyzer(EvalCaseSqlAnalyzer evalCaseSqlAnalyzer) {
            this.evalCaseSqlAnalyzer = evalCaseSqlAnalyzer;
            return this;
        }

        Builder gradingSpill(GradingSpill gradingSpill) {
            this.gradingSpill = gradingSpill;
            return this;
        }

        Builder goldFederation(FederationSqlRunner goldFederation) {
            this.goldFederation = goldFederation;
            return this;
        }

        Builder queryGuardGate(QueryGuardGateService queryGuardGate) {
            this.queryGuardGate = queryGuardGate;
            return this;
        }

        Builder evalCases(EvalCaseRepository evalCases) {
            this.evalCases = evalCases;
            return this;
        }

        EvalComparisonService build() {
            return new EvalComparisonService(buildJudge(), textStoreService, evalCases);
        }

        EvalComparisonJudge buildJudge() {
            return newJudge(sqlExecutor, reverseCodeMappingApplier, evalCaseSqlAnalyzer,
                    semanticSqlGateway, slVersionService, universeService, gradingSpill, goldFederation, queryGuardGate);
        }
    }
}
