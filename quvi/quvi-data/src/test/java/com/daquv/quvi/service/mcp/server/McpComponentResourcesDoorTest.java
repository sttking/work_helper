package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.controller.McpServerController;
import com.daquv.quvi.controller.McpServerControllerBuilder;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Purpose: invariant — where the setting for component addresses is on, the door's {@code resources/*} carry them and read
 *          one as the person; where it is off, {@code resources/list}, {@code resources/templates/list} and
 *          {@code resources/read} answer byte for byte what the Skills extension's own answer is, and an address is an
 *          unknown resource.
 *
 * Rule: MSF-DC6
 */
class McpComponentResourcesDoorTest {

    private static final String USER = "u1";
    private static final long UNIVERSE = 3L;
    private static final long VERSION = 11L;
    private static final String MANIFEST = """
            {"semantic_tables":[{"name":"Orders","description":"Customer orders",
               "columns":[{"name":"id","type":"bigint"}]}],
             "expressions":[{"name":"big_orders","expr":"Orders.id > 100"}],"join_graph":{"edges":[]}}
            """;
    private static final McpCustomContext.SkillFile SKILL = new McpCustomContext.SkillFile(
            "close", "Closing", "skill://close/SKILL.md", "# Close", "sha256:abc", 7L);

    private McpServerStreamStore streams;
    private McpSessionStore sessions;
    private McpSession session;
    private McpServerController off;
    private McpServerController on;

    @BeforeEach
    void setUp() {
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(anyString())).thenReturn(UNIVERSE);
        McpDataPlaneService plane = mock(McpDataPlaneService.class);
        when(plane.versionReadBy(any(), anyString())).thenReturn(VERSION);
        SemanticService semantic = mock(SemanticService.class);
        when(semantic.findSemanticLayerJsonByVersionId(VERSION)).thenReturn(MANIFEST);
        ToolPolicyService policy = mock(ToolPolicyService.class);
        when(policy.forSurface(McpSurface.DATA.getServerName())).thenReturn(ToolCallGate.ALLOW_ALL);
        AuditLogService audit = mock(AuditLogService.class);
        McpComponentResources resources = new McpComponentResources(plane, semantic, settings, policy, audit);

        streams = new McpServerStreamStore(false, 60_000L, 3_600_000L, 0L);
        sessions = new McpSessionStore(streams, 3600L);
        McpCustomContext customContext = mock(McpCustomContext.class);
        when(customContext.resolve(any(), any(), any())).thenReturn(new McpCustomContext.Resolved("", List.of(SKILL)));
        off = McpServerControllerBuilder.controller().sessionStore(sessions).streamStore(streams)
                .customContext(customContext).auditLogService(audit).build();
        on = McpServerControllerBuilder.controller().sessionStore(sessions).streamStore(streams)
                .customContext(customContext).auditLogService(audit).componentResources(resources).build();
        QuviUserDetails details = new QuviUserDetails(UserFixtures.createUser(USER), Set.of());
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        session = sessions.create(McpSurface.ONE, USER, UNIVERSE, true);
    }

    @AfterEach
    void tearDown() {
        streams.shutdown();
        SecurityContextHolder.clearContext();
        RequestAttributeContext.clear();
    }

    private JsonNode rpc(McpServerController controller, String method, String uri) {
        ObjectNode body = JsonMappers.DEFAULT.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", method);
        ObjectNode params = body.putObject("params");
        if (uri != null) {
            params.put("uri", uri);
        }
        MockHttpServletRequest request = new MockHttpServletRequest("POST", McpServer.ENDPOINT_DATA);
        request.addHeader(McpServer.SESSION_HEADER, session.getSessionId());
        return (JsonNode) controller.door(body, request).getBody();
    }

    private static JsonNode skillsOwnAnswer(String method, String uri) {
        ObjectNode params = JsonMappers.DEFAULT.createObjectNode();
        if (uri != null) {
            params.put("uri", uri);
        }
        McpSkillsResponder.Answer answer = McpSkillsResponder.respond(McpSurface.ONE, method, params, List.of(SKILL));
        return answer.result() != null ? answer.result() : JsonMappers.DEFAULT.createObjectNode()
                .put("code", answer.errorCode()).put("message", answer.errorMessage());
    }

    @Test
    void offAnswersWhatTheSkillsExtensionAnswersAndAnAddressIsUnknown() {
        for (String method : List.of("resources/list", "resources/templates/list")) {
            assertThat(rpc(off, method, null).path("result").toString()).as(method)
                    .isEqualTo(skillsOwnAnswer(method, null).toString());
        }

        JsonNode read = rpc(off, "resources/read", "quvi-data://3/tables/Orders");
        assertThat(read.path("error").path("code").asInt()).isEqualTo(McpServer.ERR_INVALID_PARAMS);
        assertThat(read.path("error").path("message").asText()).isEqualTo("unknown resource: quvi-data://3/tables/Orders");
    }

    @Test
    void onAddsTheComponentsToTheListAndTemplatesAndReadsAnAddress() throws Exception {
        JsonNode listed = rpc(on, "resources/list", null).path("result").path("resources");
        assertThat(listed).extracting(r -> r.path("uri").asText()).contains("skill://close/SKILL.md",
                "quvi-data://3/tables/Orders", "quvi-data://3/expressions/big_orders");

        assertThat(rpc(on, "resources/templates/list", null).path("result").path("resourceTemplates")).hasSize(4);

        JsonNode read = rpc(on, "resources/read", "quvi-data://3/tables/Orders").path("result").path("contents").path(0);
        assertThat(JsonMappers.DEFAULT.readTree(read.path("text").asText()).path("columns").path(0).path("uri").asText())
                .isEqualTo("quvi-data://3/tables/Orders/columns/id");

        JsonNode skill = rpc(on, "resources/read", "skill://close/SKILL.md").path("result").path("contents").path(0);
        assertThat(skill.path("text").asText()).isEqualTo("# Close");
        assertThat(rpc(on, "resources/read", "quvi-data://3/tables/Nope").path("error").path("code").asInt())
                .isEqualTo(McpServer.ERR_RESOURCE_NOT_FOUND);
    }
}
