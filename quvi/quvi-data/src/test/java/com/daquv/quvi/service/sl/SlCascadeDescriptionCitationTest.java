package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.ExprComments;
import com.daquv.quvi.service.sl.expr.ExpressionExprAnalyzer;
import com.daquv.quvi.service.sl.expr.JoinExprAnalyzer;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.SemanticColumn;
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
import java.util.Optional;

import static com.daquv.quvi.service.sl.SlTestFixtures.VERSION_ID;
import static com.daquv.quvi.service.sl.SlTestFixtures.createColumn;
import static com.daquv.quvi.service.sl.SlTestFixtures.createExpression;
import static com.daquv.quvi.service.sl.SlTestFixtures.createJoinFull;
import static com.daquv.quvi.service.sl.SlTestFixtures.createTable;
import static com.daquv.quvi.service.sql.analyze.AnalysisFixtures.analyzed;
import static com.daquv.quvi.service.sql.analyze.AnalysisFixtures.col;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 테이블·컬럼 이름을 바꾸면 그 이름을 [[...]] 로 인용한 설명(테이블·컬럼·expression·join)도
 *          새 이름으로 함께 고쳐진다. 테이블·컬럼을 지우면 그것을 인용한 다른 설명은 영향 목록에 오르지만 고쳐지지
 *          않고 남는다. cascade 가 함께 지울 expression 을 이름으로 인용한 설명도 그렇다 — 함께 사라지는 자기 설명과, cascade 가 함께 지울 expression·join 의 주석은 목록에 오르지 않는다.
 *
 * Rule: SL-I38, SL-I42
 */
@ExtendWith(MockitoExtension.class)
class SlCascadeDescriptionCitationTest {

    @Mock private SemanticTableRepository tableRepository;
    @Mock private SemanticColumnRepository columnRepository;
    @Mock private SemanticExpressionRepository expressionRepository;
    @Mock private SemanticJoinRepository joinRepository;
    @Mock private EvalCaseRepository evalCaseRepository;
    @Mock private LayerVersionRepository layerVersionRepository;
    @Mock private TextStoreService textStoreService;
    @Mock private CustomContextCitations customContextCitations;
    @Mock private ColumnDescriptionHelper columnDescriptionHelper;
    @Mock private JoinExprAnalyzer joinExprAnalyzer;
    @Mock private ExpressionExprAnalyzer expressionExprAnalyzer;
    @Mock private EvalCaseSqlAnalyzer evalCaseSqlAnalyzer;
    @Mock private SqlIdentifierRewriter sqlIdentifierRewriter;

    @Mock private SlAnalyzerContext slAnalyzerContext;

    @InjectMocks
    private SlCascadeService service;

    private final SemanticTable contract = createTable(1L, "TB_A", "TB_A");
    private final SemanticTable customer = createTable(2L, "TB_B", "TB_B");
    private final SemanticColumn contractIcn = createColumn(11L, 1L, "ICN", "ICN");
    private final SemanticColumn customerIcn = createColumn(21L, 2L, "ICN", "ICN");
    private final SemanticExpression unrelated =
            createExpression(30L, "고객번호_있음", "/* [[TB_B.ICN]] 만 본다 */ TB_B.ICN IS NOT NULL");
    private final SemanticJoin join = createJoinFull(40L, VERSION_ID, "INNER JOIN TB_B ON TB_B.ICN = TB_A.ICN",
            "[[TB_A]] 계약에 [[TB_B]] 고객을 [[TB_A.ICN]] 으로 잇는다");

    @BeforeEach
    void catalog() {
        contract.update(null, "자기 설명 — [[TB_A.ICN]] 이 계약번호", null, null, null);
        customer.update(null, "[[TB_A]] 의 고객. TB_A 원문 명칭은 인용이 아니다", null, null, null);
        contractIcn.setDescription("계약번호");
        customerIcn.setDescription("[[TB_A.ICN]] 과 같은 값, [[TB_B.ICN]] 자기 이름");

        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(contract, customer));
        when(columnRepository.findByVersionIdAndTableIdInOrderByNameAsc(eq(VERSION_ID), anyList()))
                .thenReturn(List.of(contractIcn, customerIcn));
        when(expressionRepository.findByVersionIdOrderByExpressionIdAsc(VERSION_ID)).thenReturn(List.of(unrelated));
        when(joinRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(join));
        // 주석을 고쳐 쓰는 쪽은 방금 저장한 행을 다시 읽는다 — 같은 persistence context 라 같은 인스턴스다.
        lenient().when(joinRepository.findById(new SemanticJoin.PK(40L, VERSION_ID))).thenReturn(Optional.of(join));
        lenient().when(expressionRepository.findById(new SemanticExpression.PK(30L, VERSION_ID)))
                .thenReturn(Optional.of(unrelated));
        // 본문(expr) 쪽 판정은 이 테스트의 관심이 아니다 — 아무것도 참조하지 않는 것으로 둔다
        lenient().when(expressionExprAnalyzer.analyze(eq(VERSION_ID), any(), any())).thenReturn(analyzed().build());
        lenient().when(joinExprAnalyzer.analyze(eq(VERSION_ID), any(), any())).thenReturn(analyzed().build());
    }

    @Test
    @DisplayName("테이블 이름을 바꾸면 그 이름을 인용한 설명이 모두(자기 설명 포함) 새 이름으로 고쳐진다")
    void tableRename_rewritesCitingDescriptions() {
        SlCascadeService.RenameCascadeImpact impact = service.computeRenameImpact(
                VERSION_ID, SlCascadeService.RenameKind.TABLE, contract, null, "TB_A");

        assertThat(impact.citingDescriptions().semanticTables()).containsExactly(contract, customer);
        assertThat(impact.citingDescriptions().semanticColumns()).containsExactly(customerIcn);
        assertThat(impact.citingDescriptions().expressions()).isEmpty();
        assertThat(impact.citingDescriptions().joins()).containsExactly(join);

        service.executeRenameCascade(impact, "Deposit");

        assertThat(contract.getDescription()).isEqualTo("자기 설명 — [[Deposit.ICN]] 이 계약번호");
        assertThat(customer.getDescription()).isEqualTo("[[Deposit]] 의 고객. TB_A 원문 명칭은 인용이 아니다");
        // join 의 설명은 expr 맨 앞 주석이다 — 인용만 고쳐 쓰고 SQL 은 그대로다.
        assertThat(ExprComments.extract(join.getExpr()))
                .isEqualTo("[[Deposit]] 계약에 [[TB_B]] 고객을 [[Deposit.ICN]] 으로 잇는다");
        assertThat(ExprComments.strip(join.getExpr())).isEqualTo("INNER JOIN TB_B ON TB_B.ICN = TB_A.ICN");
        verify(columnDescriptionHelper).write(VERSION_ID, 21L, "[[Deposit.ICN]] 과 같은 값, [[TB_B.ICN]] 자기 이름");
    }

    @Test
    @DisplayName("컬럼 이름을 바꾸면 그 테이블의 컬럼 인용만 고쳐지고 다른 테이블의 같은 이름 컬럼 인용은 그대로다")
    void columnRename_leavesSameNameColumnOfOtherTable() {
        SlCascadeService.RenameCascadeImpact impact = service.computeRenameImpact(
                VERSION_ID, SlCascadeService.RenameKind.COLUMN, contract, contractIcn, "ICN");

        assertThat(impact.citingDescriptions().expressions()).isEmpty();

        service.executeRenameCascade(impact, "CONTRACT_NO");

        verify(columnDescriptionHelper).write(VERSION_ID, 21L, "[[TB_A.CONTRACT_NO]] 과 같은 값, [[TB_B.ICN]] 자기 이름");
        assertThat(ExprComments.extract(join.getExpr()))
                .isEqualTo("[[TB_A]] 계약에 [[TB_B]] 고객을 [[TB_A.CONTRACT_NO]] 으로 잇는다");
    }

    @Test
    @DisplayName("테이블을 지우면 그것을 인용한 다른 설명은 영향 목록에 오르되 고쳐지지 않고, 자기·자기 컬럼 설명은 오르지 않는다")
    void tableDelete_listsCitingDescriptionsAndKeepsThem() {
        when(columnRepository.findByVersionIdAndTableIdOrderByNameAsc(VERSION_ID, 1L)).thenReturn(List.of(contractIcn));

        SlCascadeService.InactiveCascadeImpact impact = service.computeImpactForTable(VERSION_ID, contract);

        assertThat(impact.citingDescriptions().semanticTables()).containsExactly(customer);
        assertThat(impact.citingDescriptions().semanticColumns()).containsExactly(customerIcn);
        assertThat(impact.citingDescriptions().joins()).containsExactly(join);
        assertThat(impact.isEmpty()).isFalse();

        service.executeInactiveCascade(impact);

        assertThat(customer.getDescription()).isEqualTo("[[TB_A]] 의 고객. TB_A 원문 명칭은 인용이 아니다");
        assertThat(ExprComments.extract(join.getExpr()))
                .isEqualTo("[[TB_A]] 계약에 [[TB_B]] 고객을 [[TB_A.ICN]] 으로 잇는다");
        verify(columnDescriptionHelper, never()).write(any(), any(), any());
        verify(joinRepository, never()).deleteAllInBatch(any());
    }

    @Test
    @DisplayName("테이블을 지울 때 cascade 가 함께 지울 join 은 그 주석이 테이블을 인용해도 남는 설명에 오르지 않는다")
    void tableDelete_dependentJoinIsNotListedAsKept() {
        when(columnRepository.findByVersionIdAndTableIdOrderByNameAsc(VERSION_ID, 1L)).thenReturn(List.of(contractIcn));
        when(joinExprAnalyzer.analyze(eq(VERSION_ID), eq(join.getExpr()), any()))
                .thenReturn(analyzed().tables("TB_B", "TB_A").columns(col("TB_B", "ICN"), col("TB_A", "ICN")).build());

        SlCascadeService.InactiveCascadeImpact impact = service.computeImpactForTable(VERSION_ID, contract);

        assertThat(impact.dependentJoins()).containsExactly(join);
        assertThat(impact.citingDescriptions().joins()).isEmpty();
        assertThat(impact.citingDescriptions().semanticTables()).containsExactly(customer);
    }

    @Test
    @DisplayName("컬럼을 지울 때 cascade 가 함께 지울 expression 은 그 주석이 컬럼을 인용해도 남는 설명에 오르지 않는다")
    void columnDelete_dependentExpressionIsNotListedAsKept() {
        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), eq(unrelated.getExpr()), any()))
                .thenReturn(analyzed().tables("TB_B").columns(col("TB_B", "ICN")).build());

        SlCascadeService.InactiveCascadeImpact impact =
                service.computeImpactForColumns(VERSION_ID, customer, List.of(customerIcn));

        assertThat(impact.dependentExpressions()).containsExactly(unrelated);
        assertThat(impact.citingDescriptions().expressions()).isEmpty();
    }

    @Test
    @DisplayName("컬럼을 지울 때 cascade 가 함께 지울 expression 을 이름으로 인용한 설명과 custom context 본문도 남는 설명에 오른다")
    void columnDelete_listsDescriptionsCitingDependentExpression() {
        when(expressionExprAnalyzer.analyze(eq(VERSION_ID), eq(unrelated.getExpr()), any()))
                .thenReturn(analyzed().tables("TB_B").columns(col("TB_B", "ICN")).build());
        contract.update(null, "[[고객번호_있음]] 인 계약만 본다", null, null, null);
        CustomContextCitations.Item skill = new CustomContextCitations.Item(50L, "고객_계약", AgentCustomContextKind.SKILL, true,
                "고객 계약을 물을 때", "[[고객번호_있음]] 조건을 먼저 건다.");
        when(customContextCitations.universeItems(VERSION_ID)).thenReturn(List.of(skill));

        SlCascadeService.InactiveCascadeImpact impact =
                service.computeImpactForColumns(VERSION_ID, customer, List.of(customerIcn));

        assertThat(impact.dependentExpressions()).containsExactly(unrelated);
        assertThat(impact.citingDescriptions().semanticTables()).containsExactly(contract);
        assertThat(impact.citingDescriptions().contexts()).containsExactly(skill);

        service.executeInactiveCascade(impact);

        assertThat(contract.getDescription()).isEqualTo("[[고객번호_있음]] 인 계약만 본다");
        verify(customContextCitations, never()).save(any(), any());
    }
}
