package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.ExpressionExprAnalyzer;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * Purpose: incident — 2026-10-29 (#2551): 분석기 내부 오류를 cause 없이 BusinessException 으로 바꿔 던져,
 * 받는 쪽 로그 어디에도 원래 예외의 stack trace 가 남지 않았다.
 */
class ExpressionExprAnalyzerKeepsCauseTest {

    @Test
    @DisplayName("분석기 내부 오류는 원래 예외를 cause 로 실은 BusinessException 이 된다")
    void engineFailureKeepsCause() {
        IllegalStateException engineBug = new IllegalStateException("parser bug");
        SqlAnalysisService failing = new SqlAnalysisService(null, "postgres") {
            @Override
            public AnalyzeSqlResult analyze(String sql, boolean rewrite) {
                throw engineBug;
            }
        };
        ExpressionExprAnalyzer analyzer = new ExpressionExprAnalyzer(
                mock(SemanticService.class), mock(SqlServiceFactory.class), mock(SlAnalyzerContext.class));

        assertThatThrownBy(() -> analyzer.analyze(1L, "SUM(amount)", failing))
                .isInstanceOf(BusinessException.class)
                .hasCause(engineBug);
    }
}
