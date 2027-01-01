package com.daquv.quvi.config.filter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.HandlerMapping;

import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.audit.AuditTargetNamer;
import com.daquv.quvi.service.audit.ConversationReadTargets;
import com.daquv.quvi.service.auth.DeploymentLicense;
import com.daquv.quvi.service.mcp.server.McpServer;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — the secret card's token door lives under {@code /mcp/}, whose JSON-RPC traffic the common Audit Log
 * entrance leaves to the MCP surface and the License gate answers with a JSON-RPC 200; the door is a REST write like the
 * console card's, so neither rule covers it. A [Cancel] and a press the card's own code never saw are recorded as a
 * request, a press it did take is left to the card's lines, and what a person typed in a press is in no summary.
 *
 * Rule: AU-I2, AU-I3, SEC-I8, DEP-D23
 */
class McpSecretCardDoorFiltersTest {

    private static final String TYPED = "typed-pw-9f2c";
    private static final String BODY = "{\"card\":\"abc\",\"secrets\":{\"keyFile\":\"" + TYPED + "\"}}";

    private final List<String> lines = new ArrayList<>();
    private final List<String> summaries = new ArrayList<>();
    private final AuditLogFilter audit = new AuditLogFilter(recordingAudit(), mock(AuditTargetNamer.class),
            mock(ConversationReadTargets.class));

    private AuditLogService recordingAudit() {
        AuditLogService service = mock(AuditLogService.class);
        doAnswer(i -> {
            lines.add(i.getArgument(0));
            summaries.add(i.getArgument(4));
            return null;
        }).when(service).record(anyString(), any(), anyBoolean(), any(), any());
        return service;
    }

    private static MockHttpServletRequest post(String path, String body) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/v3" + path);
        request.setContextPath("/v3");
        request.setServletPath(path);
        request.setContentType("application/json");
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        return request;
    }

    private void run(MockHttpServletRequest request, String handler, boolean handedOver, int status) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        audit.doFilter(request, response, (req, res) -> {
            if (handler != null) {
                req.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, handler);
            }
            if (handedOver) {
                req.setAttribute(AuditLogFilter.HANDED_OVER_ATTRIBUTE, Boolean.TRUE);
            }
            ((MockHttpServletResponse) res).setStatus(status);
        });
    }

    @Test
    void aCancelAtTheDoorIsARecordedWrite() throws Exception {
        run(post(McpServer.ENDPOINT_SECRET_CARD_CANCEL, "{\"card\":\"abc\"}"),
                McpServer.ENDPOINT_SECRET_CARDS + "/cancel", false, 200);

        assertThat(lines).containsExactly("POST " + McpServer.ENDPOINT_SECRET_CARD_CANCEL);
    }

    @Test
    void aPressTheCardsCodeTookIsLeftToItsLines_andOneItNeverSawIsRecordedBlocked() throws Exception {
        run(post(McpServer.ENDPOINT_SECRET_CARD_APPLY, BODY), McpServer.ENDPOINT_SECRET_CARD_APPLY, true, 200);
        assertThat(lines).isEmpty();

        run(post(McpServer.ENDPOINT_SECRET_CARD_APPLY, BODY), null, false, 401);
        assertThat(lines).containsExactly("POST " + McpServer.ENDPOINT_SECRET_CARD_APPLY);
    }

    @Test
    void whatThePersonTypedIsInNoSummary() throws Exception {
        run(post(McpServer.ENDPOINT_SECRET_CARD_APPLY, BODY), null, false, 401);
        run(post(McpServer.ENDPOINT_SECRET_CARD_APPLY, BODY), McpServer.ENDPOINT_SECRET_CARD_APPLY, false, 400);

        assertThat(summaries).hasSize(2).allSatisfy(summary -> assertThat(summary).isNull());
    }

    @Test
    void theJsonRpcDoorIsStillLeftToTheMcpSurface() throws Exception {
        run(post(McpServer.ENDPOINT_DATA, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}"), null, false, 200);

        assertThat(lines).isEmpty();
    }

    @Test
    void aRefusedLicenseAnswersTheDoorAsAnHttpRefusal_notAsJsonRpc() throws Exception {
        DeploymentLicense license = mock(DeploymentLicense.class);
        when(license.refusal()).thenReturn("License expired");
        LicenseGateFilter gate = new LicenseGateFilter(license, new ObjectMapper());
        MockHttpServletRequest request = post(McpServer.ENDPOINT_SECRET_CARD_APPLY, BODY);
        MockHttpServletResponse response = new MockHttpServletResponse();

        gate.doFilter(request, response, (req, res) -> {
            throw new IOException("the gate let the request in");
        });

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).doesNotContain(TYPED);
    }
}
