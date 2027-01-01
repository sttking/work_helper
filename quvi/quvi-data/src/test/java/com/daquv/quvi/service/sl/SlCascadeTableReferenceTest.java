package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.ExpressionExprAnalyzer;
import com.daquv.quvi.service.sl.expr.JoinExprAnalyzer;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.TextStoreService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static com.daquv.quvi.service.sl.SlTestFixtures.VERSION_ID;
import static com.daquv.quvi.service.sl.SlTestFixtures.createExpression;
import static com.daquv.quvi.service.sl.SlTestFixtures.createJoinFull;
import static com.daquv.quvi.service.sl.SlTestFixtures.createTable;
import static com.daquv.quvi.service.sql.analyze.AnalysisFixtures.analyzed;
import static com.daquv.quvi.service.sql.analyze.AnalysisFixtures.col;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-10-07 배포처 테스트 서버에서 `TB_ADW_DPY100M` 의 이름을 바꾸려 하자 rename
 *          미리보기가 그 테이블을 본문에 쓴 expression 13개 중 3개, join 5개 중 1개만 내놓았다.
 *          빠진 것은 모두 `TB_ADW_DPY100M.PDGR_CD IN (...)`·`ON A.ICN = TB_ADW_DPY100M.ICN` 처럼
 *          테이블이 컬럼 한정자로만 나오는 본문이라, 확인했다면 옛 이름이 그대로 남았다.
 *          분석기는 그 한정자를 columns 에만 남기고 tables 에 올리지 않는다.
 *
 * Rule: SL-I37, SL-I38, SL-I43
 */
@ExtendWith(MockitoExtension.class)
class SlCascadeTableReferenceTest {

    @Mock private SemanticTableRepository tableRepository;
    @Mock private SemanticColumnRepository columnRepository;
    @Mock private SemanticExpressionRepository expressionRepository;
    @Mock private SemanticJoinRepository joinRepository;
    @Mock private EvalCaseRepository evalCaseRepository;
    @Mock private LayerVersionRepository layerVersionRepository;
    @Mock private TextStoreService textStoreService;
    @Mock private CustomContextCitations customContextCitations;
    @Mock private JoinExprAnalyzer joinExprAnalyzer;
    @Mock private ExpressionExprAnalyzer expressionExprAnalyzer;
    @Mock private EvalCaseSqlAnalyzer evalCaseSqlAnalyzer;
    @Mock private SqlIdentifierRewriter sqlIdentifierRewriter;

    @Mock private SlAnalyzerContext slAnalyzerContext;

    @InjectMocks
    private SlCascadeService service;

    private final SemanticTable contract = createTable(1L, "TB_ADW_DPY100M", "TB_ADW_DPY100M");

    private final SemanticExpression qualifierOnly =
            createExpression(10L, null, "TB_ADW_DPY100M.PDGR_CD IN ('02', '03')");
    private final SemanticExpression inFrom =
            createExpression(11L, null, "SELECT DISTINCT TB_ADW_DPY100M.EDPS_CSN FROM TB_ADW_DPY100M");
    private final SemanticExpression otherTable =
            createExpression(12L, null, "TB_ADW_MIC103S.DEP_SMTN_DCD = '01'");

    private final SemanticJoin onOnly = createJoinFull(20L, VERSION_ID,
            "INNER JOIN TB_ADW_AGA810L ON TB_ADW_AGA810L.ICN = TB_ADW_DPY100M.ICN", null);
    private final SemanticJoin joined = createJoinFull(21L, VERSION_ID,
            "INNER JOIN TB_ADW_DPY100M ON TB_ADW_DPY100M.ICN = TB_ADW_ARG001M.ICN", null);

    @BeforeEach
    void analyzerSeesWhatItReallyEmits() {
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID))
                .thenReturn(List.of(qualifierOnly, inFrom, otherTable));
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION_ID))
                .thenReturn(List.of(onOnly, joined));

        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), eq(qualifierOnly.getExpr()), any()))
                .thenReturn(analyzed().columns(col("TB_ADW_DPY100M", "PDGR_CD")).build());
        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), eq(inFrom.getExpr()), any()))
                .thenReturn(analyzed().tables("TB_ADW_DPY100M")
                        .columns(col("TB_ADW_DPY100M", "EDPS_CSN")).build());
        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), eq(otherTable.getExpr()), any()))
                .thenReturn(analyzed().columns(col("TB_ADW_MIC103S", "DEP_SMTN_DCD")).build());

        when(joinExprAnalyzer.analyze(eq(VERSION_ID), eq(onOnly.getExpr()), any()))
                .thenReturn(analyzed().tables("TB_ADW_AGA810L")
                        .columns(col("TB_ADW_AGA810L", "ICN"), col("TB_ADW_DPY100M", "ICN")).build());
        when(joinExprAnalyzer.analyze(eq(VERSION_ID), eq(joined.getExpr()), any()))
                .thenReturn(analyzed().tables("TB_ADW_DPY100M")
                        .columns(col("TB_ADW_DPY100M", "ICN"), col("TB_ADW_ARG001M", "ICN")).build());
    }

    @Test
    @DisplayName("model rename 은 테이블을 컬럼 한정자로만 쓴 expression·join 도 다시 쓸 목록에 넣는다")
    void renameImpact_includesQualifierOnlyReferences() {
        SlCascadeService.RenameCascadeImpact impact = service.computeRenameImpact(
                VERSION_ID, SlCascadeService.RenameKind.TABLE, contract, null, "TB_ADW_DPY100M");

        assertThat(impact.dependentExpressions()).containsExactlyInAnyOrder(qualifierOnly, inFrom);
        assertThat(impact.dependentJoins()).containsExactlyInAnyOrder(onOnly, joined);
    }

    @Test
    @DisplayName("model 삭제도 테이블을 컬럼 한정자로만 쓴 expression·join 을 함께 걷는다")
    void deleteImpact_includesQualifierOnlyReferences() {
        when(columnRepository.findByVersionIdAndTableIdOrderByNameAsc(anyLong(), anyLong()))
                .thenReturn(List.of());

        SlCascadeService.InactiveCascadeImpact impact = service.computeImpactForTable(VERSION_ID, contract);

        assertThat(impact.dependentExpressions()).containsExactlyInAnyOrder(qualifierOnly, inFrom);
        assertThat(impact.dependentJoins()).containsExactlyInAnyOrder(onOnly, joined);
    }
}
