package com.daquv.quvi.config.filter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.audit.AuditTargetNamer;
import com.daquv.quvi.service.audit.ConversationReadTargets;

/**
 * Purpose: incident — 공통 입구에서 Audit Log 줄의 재료(요청 요약)를 만들다 실패해도 지나간 요청은 오류로 돌아가지 않는다. 줄은
 * 요약 없이 남는다. 본문 가리기의 stack overflow 가 처리된 요청을 500 으로 바꾼 적이 있다.
 *
 * Rule: AU-I6
 */
class AuditLogFilterNeverFailsTheRequestTest {

    @Test
    void aSummaryThatCannotBeBuiltLeavesTheLineAndTheRequestStands() {
        List<String> summaries = new ArrayList<>();
        AuditLogService audit = mock(AuditLogService.class);
        doAnswer(i -> summaries.add(i.getArgument(4)))
                .when(audit).record(anyString(), any(), anyBoolean(), any(), any());
        AuditLogFilter filter = new AuditLogFilter(audit, mock(AuditTargetNamer.class),
                mock(ConversationReadTargets.class));
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/universes/1/delete") {
            @Override
            public Map<String, String[]> getParameterMap() {
                throw new StackOverflowError("masking recursion");
            }
        };
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThatCode(() -> filter.doFilter(request, response, new MockFilterChain())).doesNotThrowAnyException();

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(summaries).containsExactly(AuditLogFilter.SUMMARY_UNAVAILABLE);
    }
}
