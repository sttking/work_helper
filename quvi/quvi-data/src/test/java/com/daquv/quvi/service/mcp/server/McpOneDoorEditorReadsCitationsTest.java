package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.agent.common.tool.ToolDispatcher;
import com.daquv.quvi.agent.factory.ComponentFactory;
import com.daquv.quvi.agent.factory.ToolSurface;
import com.daquv.quvi.agent.nl2sql.tool.GetTableSchemaHandler;
import com.daquv.quvi.agent.tool.ListTableHandler;
import com.daquv.quvi.agent.tool.QueryReadContext;
import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.agent.QuviRuntimeConfigurationProvider;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.inquirypurpose.InquiryPurposeGate;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.util.JsonMappers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — on the one door, a person who also gets the operator tools reads descriptions and exprs with their
 * citation brackets, so text read there and saved through an edit tool keeps its citations; Masking settings stay out of
 * that answer. A person with no such role, and any connection without the operator tools, reads names only, from the
 * first call after the role is gone.
 *
 * Rule: MSF-OD3, SL-I34
 */
class McpOneDoorEditorReadsCitationsTest {

    private static final String USER = "u1";
    private static final Long UNIVERSE = 1L;
    private static final Long MAIN = 7L;
    private static final String MANIFEST = """
            {"semantic_tables":[
              {"name":"TB_A","description":"[[TB_A]] ledger",
               "columns":[{"name":"ICN","column":"ICN","type":"varchar","description":"[[TB_B.ICN]] same value",
                           "mask_level":"HIDE_FROM_USERS","mask_format":"CARD","mask_policy":"P_CARD"}]}],
             "expressions":[],"join_graph":{"edges":[]}}
            """;

    private McpDataPlaneService service;

    @BeforeEach
    void setUp() {
        AuditLogService audit = mock(AuditLogService.class);
        SemanticService semantic = mock(SemanticService.class);
        when(semantic.findSemanticLayerJsonByVersionId(MAIN)).thenReturn(MANIFEST);
        QuviRuntimeConfiguration config = QuviRuntimeConfiguration.builder().userId(USER).build();
        ComponentFactory factory = mock(ComponentFactory.class);
        when(factory.buildDataToolSurface(any(), any(), any())).thenAnswer(inv -> surface(semantic, config, false, audit));
        when(factory.buildDataToolSurface(any(), any(), any(), any(), anyBoolean()))
                .thenAnswer(inv -> surface(semantic, config, inv.getArgument(4), audit));
        QuviRuntimeConfigurationProvider configProvider = mock(QuviRuntimeConfigurationProvider.class);
        when(configProvider.buildToolSurfaceConfiguration(anyString(), any(), any())).thenReturn(config);
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(USER)).thenReturn(UNIVERSE);
        LayerVersion main = mock(LayerVersion.class);
        when(main.getVersionId()).thenReturn(MAIN);
        SlVersionService versions = mock(SlVersionService.class);
        when(versions.findMainVersionForUniverse(UNIVERSE)).thenReturn(Optional.of(main));
        ToolPolicyService policy = mock(ToolPolicyService.class);
        when(policy.forSurface(anyString())).thenReturn(ToolCallGate.ALLOW_ALL);
        service = new McpDataPlaneService(configProvider, factory, settings, versions, policy, JsonMappers.DEFAULT,
                mock(McpDataResponseTool.class), audit, InquiryPurposeGate.OPEN);
    }

    private static ToolSurface<?> surface(SemanticService semantic, QuviRuntimeConfiguration config,
                                          boolean keepsCitations, AuditLogService audit) {
        QueryReadContext context = new QueryReadContext(semantic, mock(SqlServiceFactory.class), config, null,
                keepsCitations);
        return new ToolSurface<>(List.of(), new ToolDispatcher<>(
                List.of(new ListTableHandler(context), new GetTableSchemaHandler(context)), audit,
                ToolCallGate.ALLOW_ALL));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private static void signIn(Set<QuviRole> roles) {
        QuviUserDetails details = new QuviUserDetails(UserFixtures.createUser(USER), roles);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }

    private static McpSession session(McpSurface surface) {
        return new McpSession("s1", surface, USER, UNIVERSE, 0L);
    }

    private String call(McpSession session, String tool, Map<String, Object> arguments) {
        return service.callTool(session, USER, tool, arguments, true, USER).path("content").path(0).path("text").asText();
    }

    private String schema(McpSession session) {
        return call(session, "GetTableSchema", Map.of("tables", List.of("TB_A")));
    }

    @Test
    void whoeverAlsoGetsTheOperatorToolsReadsTheRawText() {
        for (QuviRole role : List.of(QuviRole.SL_EDITOR, QuviRole.AUDITOR)) {
            signIn(Set.of(role));
            McpSession session = session(McpSurface.ONE);

            assertThat(schema(session)).as("GetTableSchema as %s", role)
                    .contains("[[TB_B.ICN]] same value").doesNotContain("P_CARD");
            assertThat(call(session, "ListTables", Map.of())).as("ListTables as %s", role).contains("[[TB_A]] ledger");
        }
    }

    @Test
    void anyoneElseReadsNamesOnly() {
        for (Set<QuviRole> roles : List.of(Set.<QuviRole>of(), Set.of(QuviRole.ACCESS_ADMIN))) {
            signIn(roles);
            McpSession session = session(McpSurface.ONE);

            assertThat(schema(session)).contains("TB_B.ICN same value").doesNotContain("[[");
            assertThat(call(session, "ListTables", Map.of())).contains("TB_A ledger").doesNotContain("[[");
        }
    }

    @Test
    void aConnectionWithoutTheOperatorToolsReadsNamesOnly() {
        signIn(Set.of(QuviRole.SL_EDITOR));

        assertThat(schema(session(McpSurface.DATA))).contains("TB_B.ICN same value").doesNotContain("[[");
    }

    @Test
    void theTextFollowsTheRoleFromTheNextCall() {
        McpSession session = session(McpSurface.ONE);
        signIn(Set.of(QuviRole.SL_EDITOR));
        assertThat(schema(session)).contains("[[TB_B.ICN]]");

        signIn(Set.of());

        assertThat(schema(session)).contains("TB_B.ICN same value").doesNotContain("[[");
    }
}
