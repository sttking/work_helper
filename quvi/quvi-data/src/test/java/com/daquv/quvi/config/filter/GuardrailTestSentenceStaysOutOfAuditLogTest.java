package com.daquv.quvi.config.filter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.audit.AuditTargetNamer;
import com.daquv.quvi.service.audit.ConversationReadTargets;

/**
 * Purpose: invariant — Guardrail 시험 화면에 친 문장은 어디에도 남지 않는다. 공통 입구도 그 요청을 Audit Log 줄로 남기지 않아
 * 원문이 요청 요약에 실리지 않는다. 옆의 Guardrail 정책 쓰기는 그대로 남는다.
 *
 * Rule: GR-I2
 */
class GuardrailTestSentenceStaysOutOfAuditLogTest {

    private static final String TYPED = "{\"text\":\"주민번호 900101-1234567 확인\",\"direction\":\"INBOUND\"}";

    private final List<String> summaries = new ArrayList<>();

    private final AuditLogFilter filter = new AuditLogFilter(recordingAudit(), mock(AuditTargetNamer.class),
            mock(ConversationReadTargets.class));

    @Test
    void theTestSentenceLeavesNoLine() throws Exception {
        filter.doFilter(post("/mcp-gateway/guardrail/test", TYPED), new MockHttpServletResponse(),
                new MockFilterChain());

        assertThat(summaries).isEmpty();
    }

    @Test
    void aPolicyWriteBesideItIsStillRecorded() throws Exception {
        filter.doFilter(post("/mcp-gateway/guardrail/rules/r1", "{\"pattern\":\"x\"}"), new MockHttpServletResponse(),
                new MockFilterChain());

        assertThat(summaries).hasSize(1);
    }

    private AuditLogService recordingAudit() {
        AuditLogService audit = mock(AuditLogService.class);
        doAnswer(i -> summaries.add(i.getArgument(4)))
                .when(audit).record(anyString(), any(), anyBoolean(), any(), any());
        doAnswer(i -> summaries.add(i.getArgument(5)))
                .when(audit).recordAs(anyString(), anyString(), any(), anyBoolean(), any(), any());
        return audit;
    }

    private static MockHttpServletRequest post(String path, String json) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/v3" + path);
        request.setContextPath("/v3");
        request.setContentType("application/json");
        request.setContent(json.getBytes(StandardCharsets.UTF_8));
        return request;
    }
}
