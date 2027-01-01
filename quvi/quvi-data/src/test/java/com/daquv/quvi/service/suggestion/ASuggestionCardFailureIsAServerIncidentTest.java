package com.daquv.quvi.service.suggestion;

import com.daquv.quvi.agent.tool.ToolState;
import com.daquv.quvi.agent.factory.ComponentFactory;
import com.daquv.quvi.agent.tool.ReviewSuggestionHandler;
import com.daquv.quvi.agent.tool.dto.ReviewSuggestionArgs;
import com.daquv.quvi.dto.common.ErrorResponse;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.agent.QuviRuntimeConfigurationProvider;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.eval.EvalCrudService;
import com.daquv.quvi.service.user.UserRoleService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.PlatformTransactionManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — <b>판정 카드를 세우다 난 예상 밖 실패(배선·DB·NPE)는 서버 사건으로 올라가, 본문에는 정해진 문구와
 * 오류 ID 만 싣고 원문과 스택은 원인으로 남는다.</b> 입력 오류(400)로 바뀌어 원문이 화면에 실리지 않는다. 도구가 돌려준
 * 거절은 사람이 고칠 문장이라 그대로 4xx 다.
 *
 * Rule: SS-I9
 */
class ASuggestionCardFailureIsAServerIncidentTest {

    private static final Long UNIVERSE = 1L;
    private static final Long BRANCH = 7L;
    private static final String ID = "wf-1:SQL_AGENT:0";
    private static final String RAW = "could not execute statement; SQL [select secret_col from quvi_internal]";

    // 카드를 세우는 동안 던져질 것 — 실제 execute 를 거치게 handle 만 바꾼다.
    private RuntimeException thrown;
    private SuggestionApplyService service;

    @BeforeEach
    void setUp() {
        ReviewSuggestionHandler handler = new ReviewSuggestionHandler(null, null, null, null, null, null) {
            @Override
            protected String handle(ToolState state, String toolName, ReviewSuggestionArgs args) {
                throw thrown;
            }
        };
        ComponentFactory factory = mock(ComponentFactory.class);
        when(factory.reviewSuggestionHandler()).thenReturn(handler);
        @SuppressWarnings("unchecked")
        ObjectProvider<ComponentFactory> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(factory);

        service = new SuggestionApplyService(mock(SuggestionReviewService.class), mock(SlVersionQueryService.class),
                mock(QuviRuntimeConfigurationProvider.class), provider, mock(EvalCrudService.class),
                mock(GoldSqlRunCheck.class), mock(EvalCaseRepository.class), mock(TextStoreService.class),
                mock(VersionWriteGuard.class), mock(UserRoleService.class),
                mock(PlatformTransactionManager.class));
    }

    @Test
    void anUnexpectedFailureAnswersTheFixedWordingAndKeepsItsCause() {
        IllegalStateException failure = new IllegalStateException(RAW);
        thrown = failure;

        BusinessException e = assertThrows(BusinessException.class, () -> service.card(UNIVERSE, ID, BRANCH, "op"));

        assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.INTERNAL_ERROR);
        assertThat(e.getCause()).isSameAs(failure);
        ResponseEntity<ErrorResponse<Void>> response = new GlobalExceptionHandler().handleBusinessException(e);
        assertThat(response.getStatusCode().is5xxServerError()).isTrue();
        assertThat(response.getBody().getMessage()).doesNotContain("secret_col");
    }

    @Test
    void aRefusalTheToolAnsweredKeepsItsSentence() {
        String refusal = "이 Universe 에 그런 Suggestion 이 없습니다.";
        thrown = new BusinessException(ExceptionMessage.NOT_FOUND, refusal);

        BusinessException e = assertThrows(BusinessException.class, () -> service.card(UNIVERSE, ID, BRANCH, "op"));

        ResponseEntity<ErrorResponse<Void>> response = new GlobalExceptionHandler().handleBusinessException(e);
        assertThat(response.getStatusCode().is4xxClientError()).isTrue();
        assertThat(response.getBody().getMessage()).isEqualTo(refusal);
    }
}
