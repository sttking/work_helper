package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.controller.McpServerController;
import com.daquv.quvi.controller.McpServerControllerBuilder;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.GuardrailEventRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.audit.AuditLogFile;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.guardrail.GuardrailPolicyService;
import com.daquv.quvi.service.guardrail.GuardrailPolicyService.Document;
import com.daquv.quvi.service.guardrail.GuardrailPolicyService.Mode;
import com.daquv.quvi.service.guardrail.GuardrailScope;
import com.daquv.quvi.service.guardrail.GuardrailService;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthSigningKey;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Purpose: boundary — on the data surface's JSON-RPC seam, {@code ExportAuditLog} is listed to an Audit Log reader as a
 * tool a model may call, its call returns one {@code resource_link} and makes no file, and {@code resources/read} of that
 * address opens only for the person it was issued to: another reader's token gets "resource not found" and no file is
 * made, while the issuer gets the file as one blob. The call and the read are each one Read line under the person.
 *
 * <p>The controller, router, tool, signed address and reader are real; the file behind the address is faked at its
 * entrance.
 *
 * Rule: AU-C15
 */
class ExportAuditLogResourceBoundaryTest {

    private static final String USER = "user1";
    private static final String OTHER = "user2";
    private static final byte[] FILE = "﻿auditLogId,loggedAt\r\n1,2026-12-01T09:00:00\r\n"
            .getBytes(StandardCharsets.UTF_8);

    private record AuditLine(String actor, String action, boolean allowed) {
    }

    private final List<AuditLine> audit = new ArrayList<>();
    private final AuditLogFile file = mock(AuditLogFile.class);
    private McpServerStreamStore streams;
    private McpSessionStore sessions;
    private McpServerController controller;

    @BeforeEach
    void setUp() {
        AuditLogService auditLog = mock(AuditLogService.class);
        doAnswer(i -> audit.add(new AuditLine(i.getArgument(0), i.getArgument(1), i.getArgument(3))))
                .when(auditLog).recordAs(any(), anyString(), any(), anyBoolean(), any(), any());
        SettingService settings = mock(SettingService.class);
        GuardrailPolicyService guardrailPolicy = mock(GuardrailPolicyService.class);
        when(guardrailPolicy.current(any())).thenReturn(new Document(Mode.MONITOR, Map.of()));
        GuardrailService guardrail = new GuardrailService(guardrailPolicy, new GuardrailScope(settings, null),
                mock(GuardrailEventRepository.class), auditLog, JsonMappers.DEFAULT);
        ToolPolicyService policy = mock(ToolPolicyService.class);
        when(policy.forSurface(McpSurface.DATA.getServerName())).thenReturn(ToolCallGate.ALLOW_ALL);
        when(file.make(any(), anyString())).thenAnswer(i -> new AuditLogFile.Made("audit_log.csv",
                "text/csv; charset=UTF-8", out -> out.write(FILE)));

        McpStatelessHandles handles = new McpStatelessHandles(
                new McpOAuthSigningKey(Base64.getEncoder().encodeToString(new byte[32]), null));
        McpAuditLogExportToolService tool = new McpAuditLogExportToolService(file, handles, policy, auditLog);
        McpExportFiles files = new McpExportFiles(List.of(tool), handles, policy, auditLog);

        McpDataPlaneService plane = mock(McpDataPlaneService.class);
        JsonNode none = JsonMappers.DEFAULT.createObjectNode().set("tools", JsonMappers.DEFAULT.createArrayNode());
        when(plane.listTools(any(), anyString())).thenReturn(none);
        McpDataEndpointToolService endpoints = mock(McpDataEndpointToolService.class);
        when(endpoints.listTools(anyString())).thenReturn(none);
        McpNotificationToolService notifications = mock(McpNotificationToolService.class);
        when(notifications.listTools(anyString())).thenReturn(none);
        McpVocToolService vocs = mock(McpVocToolService.class);
        when(vocs.listTools(anyString())).thenReturn(none);
        McpDataToolRouter router = new McpDataToolRouter(plane, endpoints, notifications, vocs, guardrail, auditLog,
                settings);
        router.setAuditLogExport(tool);

        streams = new McpServerStreamStore(false, 60_000L, 3_600_000L, 0L);
        sessions = new McpSessionStore(streams, 3600L);
        McpCustomContext customContext = mock(McpCustomContext.class);
        when(customContext.resolve(any(), any(), any())).thenReturn(new McpCustomContext.Resolved("", List.of()));
        controller = McpServerControllerBuilder.controller().sessionStore(sessions).streamStore(streams)
                .dataTools(router).customContext(customContext).auditLogService(auditLog).exportFiles(files).build();
    }

    @AfterEach
    void tearDown() {
        streams.shutdown();
        SecurityContextHolder.clearContext();
    }

    @Test
    void theToolIsListedToAReaderForTheModel_andNotToAPersonWithNoReadingRole() {
        signIn(USER, Set.of(QuviRole.AUDITOR));
        JsonNode listed = rpc("tools/list", JsonMappers.DEFAULT.createObjectNode()).path("result").path("tools");
        assertThat(listed.findValuesAsText("name")).containsExactly(McpAuditLogCatalog.TOOL_EXPORT_AUDIT_LOG);
        assertThat(listed.path(0).path("_meta").path("ui").isMissingNode())
                .as("not app-only: a person's agent and an outside system call it").isTrue();

        signIn(USER, Set.of());
        assertThat(rpc("tools/list", JsonMappers.DEFAULT.createObjectNode()).path("result").path("tools")).isEmpty();
    }

    @Test
    void anAddressOpensOnlyForThePersonItWasIssuedTo() {
        signIn(USER, Set.of(QuviRole.AUDITOR));
        JsonNode answer = call(Map.of("from", "2026-12-01", "to", "2026-12-17"));
        JsonNode link = answer.path("result").path("content").path(0);
        assertThat(link.path("type").asText()).isEqualTo("resource_link");
        assertThat(link.path("name").asText()).isEqualTo("audit_log.csv");
        String uri = link.path("uri").asText();
        verify(file, never()).make(any(), anyString());

        signIn(OTHER, Set.of(QuviRole.AUDITOR));
        JsonNode refused = read(uri);
        assertThat(refused.path("error").path("code").asInt()).isEqualTo(McpServer.ERR_RESOURCE_NOT_FOUND);
        verify(file, never()).make(any(), anyString());

        signIn(USER, Set.of(QuviRole.AUDITOR));
        JsonNode content = read(uri).path("result").path("contents").path(0);
        assertThat(Base64.getDecoder().decode(content.path("blob").asText())).isEqualTo(FILE);
        assertThat(content.path("_meta").path(McpExportFiles.META_FILE_NAME).asText()).isEqualTo("audit_log.csv");

        assertThat(audit).extracting(AuditLine::actor, AuditLine::action, AuditLine::allowed).containsExactly(
                tuple(USER, "tool.ExportAuditLog", true),
                tuple(OTHER, "resource.read", false),
                tuple(USER, "tool.ExportAuditLog", true));
    }

    @Test
    void anUnknownViewIsRefusedAndNoAddressIsHandedOut() {
        signIn(USER, Set.of(QuviRole.AUDITOR));

        JsonNode answer = call(Map.of("view", "blocked"));

        assertThat(answer.path("result").path("isError").asBoolean()).isTrue();
        assertThat(answer.path("result").path("content").path(0).path("text").asText()).contains("view");
        assertThat(audit).extracting(AuditLine::allowed).containsExactly(false);
    }

    private static void signIn(String userId, Set<QuviRole> roles) {
        QuviUserDetails details = new QuviUserDetails(UserFixtures.createUser(userId), roles);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }

    private JsonNode rpc(String method, ObjectNode params) {
        ObjectNode body = JsonMappers.DEFAULT.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", method);
        body.set("params", params);
        McpSession session = sessions.create(McpSurface.ONE, AuthContext.getCurrentUserIdOrNull(), 7L, true);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", McpServer.ENDPOINT_DATA);
        request.addHeader(McpServer.SESSION_HEADER, session.getSessionId());
        return (JsonNode) controller.door(body, request).getBody();
    }

    private JsonNode call(Map<String, Object> arguments) {
        ObjectNode params = JsonMappers.DEFAULT.createObjectNode().put("name",
                McpAuditLogCatalog.TOOL_EXPORT_AUDIT_LOG);
        params.set("arguments", JsonMappers.DEFAULT.valueToTree(arguments));
        return rpc("tools/call", params);
    }

    private JsonNode read(String uri) {
        return rpc("resources/read", JsonMappers.DEFAULT.createObjectNode().put("uri", uri));
    }
}
