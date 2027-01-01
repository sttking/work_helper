package com.daquv.quvi.service.audit;

import com.daquv.quvi.config.filter.AuditLogFilter;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-10-26 보고서 저장(save-with-bookmark)이 저장은 끝나고도 500 으로 돌아왔다. 본문의 긴 HTML
 * 문자열에서 비밀값 표식 치환이 StackOverflowError 를 냈다 — 사람은 실패로 보고 다시 눌러 같은 보고서가 여럿 생겼다.
 */
class AuditLogLongBodyTest {

    @Test
    void 긴_문자열_값이_든_본문도_요약을_남기고_비밀값은_가린다() throws Exception {
        AuditLogService auditLogService = mock(AuditLogService.class);
        AuditTargetNamer targetNamer = mock(AuditTargetNamer.class);
        when(targetNamer.nameOf(anyString(), any())).thenReturn(Optional.empty());
        String html = "<div class=\\\"kpi\\\">\\n" + "대형압연 재공 ".repeat(2000);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/report/save-with-bookmark");
        request.setContentType("application/json");
        request.setContent(("{\"apiKey\":\"sk-1\",\"htmlCss\":\"" + html + "\"}").getBytes(StandardCharsets.UTF_8));

        new AuditLogFilter(auditLogService, targetNamer, mock(ConversationReadTargets.class)).doFilter(request, new MockHttpServletResponse(),
                (req, res) -> req.getInputStream().readAllBytes());

        ArgumentCaptor<String> summary = ArgumentCaptor.forClass(String.class);
        verify(auditLogService).record(anyString(), anyString(), anyBoolean(), isNull(), summary.capture());
        assertThat(summary.getValue())
                .doesNotContain("sk-1")
                .contains("\"apiKey\":\"" + AuditLogService.MASKED + "\"");
    }
}
