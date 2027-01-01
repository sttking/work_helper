package com.daquv.quvi.controller;

import com.daquv.quvi.config.bootstrap.SeedOwnership;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScopes;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.agent.ContextScopeService;
import com.daquv.quvi.service.agent.NodeConfigEditService;
import com.daquv.quvi.service.agent.NodeContextViewService;
import com.daquv.quvi.service.agent.NodeEditorService;
import com.daquv.quvi.service.agent.NodeAgentGroup;
import com.daquv.quvi.service.prompt.PromptManagementService;
import com.daquv.quvi.service.responseformat.ResponseFormatManagementService;
import com.daquv.quvi.service.tool.NativeToolDefaults;
import com.daquv.quvi.service.tool.ToolManagementService;
import com.daquv.quvi.service.tooltuning.ToolTuningService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.sl.SavedTextCitationWarnings;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purpose: invariant — everyone the Agent screen opens to (Semantic Layer Editor and Auditor included) gets its
 * reads from quvi-data — the node list its Decision Training tab reads a node's on/off from, and the prompts, tools,
 * response formats and custom context beside it — while its writes stay with Universe Admin and System Admin, and a
 * person with no role reads nothing.
 *
 * Rule: AR-C5
 */
class AgentReadsAnswerCurationReadersTest {

    private static final long UNIVERSE = 1L;
    private static final List<String> READS = List.of(
            "/agent-nodes", "/agent-nodes/SQL_AGENT", "/agent-nodes/SQL_AGENT/context",
            "/context/prompts", "/context/tools", "/context/tool-tuning", "/context/response-formats",
            "/context/custom-context", "/context/custom-context/nodes");

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        NodeEditorService nodeEditorService = mock(NodeEditorService.class);
        when(nodeEditorService.groups(anyLong(), isNull()))
                .thenReturn(List.of(new NodeAgentGroup(AgentType.NL2SQL, "NL2SQL", List.of())));
        SettingService settingService = mock(SettingService.class);
        when(settingService.requireUniverseIdOf(any())).thenReturn(UNIVERSE);
        AgentNodeConfigController nodes = new AgentNodeConfigController(mock(NodeConfigEditService.class),
                nodeEditorService, mock(NodeContextViewService.class), settingService,
                mock(UniverseScopeGuard.class), mock(ContextVersionResolver.class));

        PromptManagementService promptService = mock(PromptManagementService.class);
        when(promptService.getPrompts(any(), any(), any())).thenReturn(Page.empty());
        ContextEditController context = new ContextEditController(promptService,
                mock(ToolManagementService.class), mock(ResponseFormatManagementService.class),
                mock(AgentCustomContextService.class), mock(ContextScopeService.class),
                mock(ContextVersionResolver.class), new SeedOwnership(), mock(NativeToolDefaults.class),
                mock(UniverseScopeGuard.class), mock(ToolTuningService.class), mock(SemanticContexts.class),
                mock(CustomContextScopes.class), mock(SavedTextCitationWarnings.class));

        mockMvc = MockMvcBuilders.standaloneSetup(nodes, context)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aSemanticLayerEditorReadsTheNodeListAndEveryCatalog() throws Exception {
        signIn(QuviRole.SL_EDITOR);

        mockMvc.perform(get("/agent-nodes")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1));
        for (String path : READS) {
            mockMvc.perform(get(path)).andExpect(status().isOk());
        }
    }

    @Test
    void anAuditorReadsTheNodeListAndEveryCatalog() throws Exception {
        signIn(QuviRole.AUDITOR);

        for (String path : READS) {
            mockMvc.perform(get(path)).andExpect(status().isOk());
        }
    }

    @Test
    void writesStayWithTheOperators() throws Exception {
        for (QuviRole reader : List.of(QuviRole.SL_EDITOR, QuviRole.AUDITOR)) {
            signIn(reader);
            mockMvc.perform(post("/agent-nodes/SQL_AGENT").contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post("/context/tools/1").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"description\":\"d\"}"))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void aPersonWithNoRoleReadsNothing() throws Exception {
        UserFixtures.setAuthentication(UserFixtures.createCustomerUser());

        for (String path : READS) {
            mockMvc.perform(get(path)).andExpect(status().isForbidden());
        }
    }

    private static void signIn(QuviRole role) {
        UserFixtures.setAuthentication(UserFixtures.createCustomerUser(), Set.of(role));
    }
}
