package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.ExpressionExprAnalyzer;
import com.daquv.quvi.service.sl.expr.JoinExprAnalyzer;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * Purpose: invariant — 문자열 리터럴·{@code /* *}{@code /} 밖에 {@code --} 한 줄 주석이 있는 expression·join 은
 * 저장되지 않는다. 파서는 {@code --} 를 주석으로 건너뛰어 통과시키지만, 설명은 {@code /* *}{@code /} 에만 살아
 * 설명이 말없이 사라지고, 감싼 문장의 뒤쪽({@code FROM}) 까지 주석이 되어 한정자 없는 컬럼의 참조를 잃는다.
 *
 * Rule: SL-I21
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("한 줄 주석 거부 — 설명은 /* */ 로만 쓴다")
class SlValidationLineCommentRejectionTest {

    private static final Long VERSION_ID = 1L;

    @Mock private SemanticTableRepository tableRepository;
    @Mock private SemanticColumnRepository columnRepository;
    @Mock private JoinExprAnalyzer joinExprAnalyzer;
    @Mock private ExpressionExprAnalyzer expressionExprAnalyzer;
    @Mock private ColumnDescriptionHelper columnDescriptionHelper;
    @Mock private CustomContextCitations customContextCitations;
    @Mock private SemanticContexts semanticContexts;

    @Mock private SlAnalyzerContext slAnalyzerContext;

    @InjectMocks private SlValidationService service;

    @Test
    @DisplayName("-- 로 설명을 단 expression 은 저장이 막히고, 메시지가 /* */ 를 안내한다")
    void expressionWithLineComment_rejected() {
        assertThatThrownBy(() -> service.validateExpressionExpr(VERSION_ID, "SUM(amt) -- 합계"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("--")
                .hasMessageContaining("/* */");
        verifyNoInteractions(expressionExprAnalyzer);
    }

    @Test
    @DisplayName("-- 가 든 join 도 저장이 막힌다")
    void joinWithLineComment_rejected() {
        assertThatThrownBy(() -> service.validateJoinExpr(VERSION_ID,
                "JOIN customers ON orders.cid = customers.id -- 주문 → 고객"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("/* */");
        verifyNoInteractions(joinExprAnalyzer);
    }
}
