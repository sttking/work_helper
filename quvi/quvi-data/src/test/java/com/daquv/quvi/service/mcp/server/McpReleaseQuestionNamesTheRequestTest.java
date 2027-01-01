package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import com.daquv.quvi.chat.service.ChatUiPolicyService;
import com.daquv.quvi.dto.approval.ApprovalRequestView;
import com.daquv.quvi.i18n.UiLanguage;
import com.daquv.quvi.service.approval.ApprovalRequestService;

/**
 * Purpose: invariant — the question before a Masking Release request is withdrawn or its Permit revoked says which
 * request it is, in the person's language, so a person sees when an agent picked another one: their own by when they
 * asked and its days, another person's by who asked and its days. It never carries the reason.
 *
 * Rule: MSF-SC6, MSF-SC10
 */
class McpReleaseQuestionNamesTheRequestTest {

    private static final String USER = "user1";
    private static final long ID = 12L;
    private static final Map<String, Object> ARGS = Map.of("id", ID);
    private static final McpPersonDecision.Words KO = new McpPersonDecision.Words(UiLanguage.KO);
    private static final McpPersonDecision.Words EN = new McpPersonDecision.Words(UiLanguage.EN);

    private final ApprovalRequestService requests = mock(ApprovalRequestService.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<ChatUiPolicyService> floors = mock(ObjectProvider.class);

    private static ApprovalRequestView request(String state, String requesterId, String requesterName) {
        return new ApprovalRequestView(ID, "MASKING_RELEASE", state, state, "BUILT_IN", "wf-1", 0, 7, "month-end close",
                null, requesterId, requesterName, LocalDateTime.of(2026, 12, 1, 9, 30), null, null, null, null);
    }

    @Test
    void withdrawingNamesThePersonsOwnRequestByWhenTheyAskedAndItsDays() {
        when(requests.checkCancel(ID, USER)).thenReturn(request("PENDING", USER, "Kim"));
        McpScreenTool cancel = new McpReleaseRequestTools.CancelTool(requests, floors);

        assertThat(cancel.question(USER, ARGS, KO).message()).contains("2026-12-01 09:30", "7일").doesNotContain("month-end");
        assertThat(cancel.question(USER, ARGS, EN).message()).contains("2026-12-01 09:30", "7 days").doesNotContain("month-end");
    }

    @Test
    void revokingNamesWhoseRequestThePermitCameFromAndItsDays() {
        when(requests.checkRevoke(ID, USER, null)).thenReturn(request("APPROVED", "user2", "Lee"));
        McpScreenTool revoke = new McpReleaseRequestTools.RevokeTool(requests, floors);

        assertThat(revoke.question(USER, ARGS, KO).message()).contains("Lee", "7일").doesNotContain("month-end");
        assertThat(revoke.question(USER, ARGS, EN).message()).contains("Lee", "7 days").doesNotContain("month-end");
    }
}
