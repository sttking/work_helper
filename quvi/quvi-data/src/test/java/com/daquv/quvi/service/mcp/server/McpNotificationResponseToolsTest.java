package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.chat.dto.NotificationResponseView;
import com.daquv.quvi.chat.service.NotificationResponseService;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — what a person does on a Notification's response link, they have an agent do: the evidence is
 * read without asking, a report is written only after the person approves the question that names what is written,
 * and what the service would refuse for the link or the input is refused before anyone is asked.
 *
 * Rule: MSF-SC17
 */
class McpNotificationResponseToolsTest {

    private static final String USER = "user1";
    private static final String TOKEN = "payload.signature";

    private final NotificationResponseService service = mock(NotificationResponseService.class);
    private final List<String> audit = new ArrayList<>();
    private McpScreenToolService screenTools;

    @BeforeEach
    void setUp() {
        ObjectMapper mapper = JsonMappers.DEFAULT;
        ObjectProvider<NotificationResponseService> responses = provider(service);
        AuditLogService auditLog = mock(AuditLogService.class);
        doAnswer(i -> audit.add(i.getArgument(1) + " " + i.getArgument(3) + " " + i.getArgument(5)))
                .when(auditLog).recordAs(any(), anyString(), any(), anyBoolean(), any(), any());
        ToolPolicyService policy = mock(ToolPolicyService.class);
        when(policy.forSurface(McpSurface.DATA.getServerName())).thenReturn(ToolCallGate.ALLOW_ALL);
        screenTools = new McpScreenToolService(List.of(new McpNotificationResponseTools.ReadTool(responses, mapper),
                new McpNotificationResponseTools.ReportTool(responses, mapper)), policy, auditLog);
        UserFixtures.setAuthentication(UserFixtures.createUser(USER));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T bean) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(bean);
        return provider;
    }

    private JsonNode firstCall(String tool, Map<String, Object> args) {
        try (McpPersonReach.Scope ignored = McpPersonReach.open(McpPersonReach.FORM)) {
            return screenTools.callTool(USER, tool, args, USER);
        }
    }

    private static JsonNode envelope(JsonNode result) {
        assertThat(result.path("isError").asBoolean()).as(result.toString()).isFalse();
        try {
            return JsonMappers.DEFAULT.readTree(result.path("content").path(0).path("text").asText());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void readingTheEvidenceAsksNobodyAndReturnsWhatTheResponseScreenShows() {
        when(service.view(TOKEN)).thenReturn(new NotificationResponseView("user2", "2026-12-18 09:00", "2026-12-25 09:00",
                List.of("region", "sales"), List.<Object[]>of(new Object[] {"Seoul", 10}), 1L, false, List.of(),
                List.of(), false, false, List.of(), List.of()));

        JsonNode read = envelope(firstCall(McpNotificationResponseTools.READ, Map.of("token", TOKEN)));

        assertThat(read.path("data").path("recipient").asText()).isEqualTo("user2");
        assertThat(read.path("data").path("columns").get(0).asText()).isEqualTo("region");
    }

    @Test
    void rowsReadAgainReachTheAgentMarkedByAFieldTheDescriptionExplains() {
        when(service.view(TOKEN)).thenReturn(new NotificationResponseView("user2", "2026-12-18 09:00", "2026-12-25 09:00",
                List.of("region", "sales"), List.<Object[]>of(new Object[] {"Seoul", 10}), 5L, true,
                List.<Object[]>of(new Object[] {"Seoul", 12}), List.of("r:0:abcd"), true, true, List.of(), List.of()));

        JsonNode data = envelope(firstCall(McpNotificationResponseTools.READ, Map.of("token", TOKEN))).path("data");

        String description = new McpNotificationResponseTools.ReadTool(provider(service), JsonMappers.DEFAULT).description();
        for (String field : List.of("moreReread", "moreTruncated")) {
            assertThat(data.path(field).asBoolean()).as(field).isTrue();
            assertThat(description).contains("`" + field + "`");
        }
    }

    @Test
    void whatTheServiceWouldRefuseIsRefusedBeforeAnyoneIsAsked() {
        doThrow(new BusinessException(ExceptionMessage.NOT_FOUND, "link expired")).when(service).checkReport(any());

        JsonNode refused = firstCall(McpNotificationResponseTools.REPORT, Map.of("token", TOKEN, "reason", "x", "detail", "y"));

        assertThat(refused.path("isError").asBoolean()).isTrue();
        assertThat(refused.toString()).doesNotContain("confirmRequired");
        verify(service, never()).report(any());
    }

    @Test
    void aReportAsksWithTheReason_andRegistersOnlyOnTheApproval() {
        Map<String, Object> args = Map.of("token", TOKEN, "reason", "Wrong total", "rows", List.of(0));

        JsonNode asked = envelope(firstCall(McpNotificationResponseTools.REPORT, args));

        assertThat(asked.path("data").path("question").toString()).contains("Wrong total");
        verify(service).checkReport(any());
        verify(service, never()).report(any());

        screenTools.runApproved(USER, McpNotificationResponseTools.REPORT, args);
        verify(service).report(any());
    }

    @Test
    void theTwoToolsAreForTheModelAndTheReportIsAWrite() {
        assertThat(McpScreenToolCatalog.forModel()).contains(McpNotificationResponseTools.READ,
                McpNotificationResponseTools.REPORT);
        assertThat(McpScreenToolCatalog.writes()).contains(McpNotificationResponseTools.REPORT)
                .doesNotContain(McpNotificationResponseTools.READ);
        assertThat(McpScreenToolCatalog.reads()).contains(McpNotificationResponseTools.READ);
    }
}
