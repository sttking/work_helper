package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.JoinExprAnalyzer;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;

/**
 * Purpose: incident — 2026-10-29 (#2551), Join expr 분석 엔진이 예상 밖으로 실패하면 다시 던진 BusinessException 에
 * 원인 예외가 빠져 어느 로그에도 stack trace 가 남지 않았다.
 */
class JoinExprAnalyzerFailureCauseTest {

    @Test
    @DisplayName("분석 엔진 실패는 INTERNAL_ERROR 로 올라가고 원인 예외를 cause 로 지닌다")
    void engineFailureKeepsCause() {
        SqlAnalysisService failing = mock(SqlAnalysisService.class);
        IllegalStateException engineFailure = new IllegalStateException("manifest 로드 실패");
        when(failing.analyze(anyString(), anyBoolean())).thenThrow(engineFailure);
        JoinExprAnalyzer analyzer = new JoinExprAnalyzer(null, null, null);

        assertThatThrownBy(() -> analyzer.analyze(1L, "JOIN BR ON BR.BR_CD = ACCT.BR_CD", failing))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("exceptionMessage", ExceptionMessage.INTERNAL_ERROR)
                .hasMessageContaining("manifest 로드 실패")
                .hasCause(engineFailure);
    }
}
