package com.daquv.quvi.controller;

import com.daquv.quvi.config.bootstrap.SeedOwnership;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScopes;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.agent.ContextScopeService;
import com.daquv.quvi.service.mcp.McpToolService;
import com.daquv.quvi.service.prompt.PromptManagementService;
import com.daquv.quvi.service.responseformat.ResponseFormatManagementService;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.tool.NativeToolDefaults;
import com.daquv.quvi.service.tool.ToolManagementService;
import com.daquv.quvi.service.tooltuning.ToolTuning;
import com.daquv.quvi.service.tooltuning.ToolTuningService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.sl.SavedTextCitationWarnings;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purpose: invariant — a save replaces a Branch's Tool Tuning whole, so the read its editor opens on is what the Branch
 * stores now, not the value agent runs keep for a while; a save made through another instance is never shown stale
 * and so never undone by the next save. A stored value the server cannot read fails that read instead of answering
 * empty, so the editor never opens on an empty value whose save would erase the Branch's Tool Tuning; the agent still
 * runs on the product's text. A main commit still reads as empty.
 *
 * Rule: CTX-I10
 */
class ToolTuningEditorReadsWhatTheBranchStoresTest {

    private static final long MAIN = 10L;
    private static final long BRANCH = 11L;
    private static final String BEFORE = "{\"descriptions\":{\"ExecuteSql\":\"before\"},\"responses\":[]}";
    private static final String AFTER = "{\"descriptions\":{\"ExecuteSql\":\"after\"},\"responses\":[]}";

    private final TextStoreService textStore = mock(TextStoreService.class);
    private final LayerVersionRepository versions = mock(LayerVersionRepository.class);
    private ToolTuningService toolTuningService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        when(versions.findById(MAIN)).thenReturn(Optional.of(LayerVersion.builder()
                .branchName(LayerVersion.MAIN_BRANCH_NAME).build()));
        when(versions.findById(BRANCH)).thenReturn(Optional.of(LayerVersion.builder().branchName("tune-1").build()));
        toolTuningService = new ToolTuningService(textStore, versions, mock(VersionWriteGuard.class),
                mock(ToolMainRepository.class), mock(McpToolService.class));

        ContextEditController context = new ContextEditController(mock(PromptManagementService.class),
                mock(ToolManagementService.class), mock(ResponseFormatManagementService.class),
                mock(AgentCustomContextService.class), mock(ContextScopeService.class),
                mock(ContextVersionResolver.class), new SeedOwnership(), mock(NativeToolDefaults.class),
                mock(UniverseScopeGuard.class), toolTuningService, mock(SemanticContexts.class),
                mock(CustomContextScopes.class), mock(SavedTextCitationWarnings.class));
        mockMvc = MockMvcBuilders.standaloneSetup(context)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        UserFixtures.setAuthentication(UserFixtures.createCustomerUser(), Set.of(QuviRole.UNIVERSE_ADMIN));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void stored(long versionId, String json) {
        when(textStore.read(TextStoreEntityType.VERSION_TOOL_TUNING, String.valueOf(versionId), "body")).thenReturn(json);
    }

    @Test
    void theEditorOpensOnASaveMadeThroughAnotherInstance() throws Exception {
        stored(BRANCH, BEFORE);
        // 이 instance 의 agent 호출이 고치기 전 값을 기억해 둔다
        assertThat(toolTuningService.descriptionOf(BRANCH, "ExecuteSql")).contains("before");

        // 다른 instance 의 저장 — 이 instance 의 기억은 비워지지 않는다
        stored(BRANCH, AFTER);

        mockMvc.perform(get("/context/tool-tuning").param("versionId", String.valueOf(BRANCH)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.descriptions.ExecuteSql").value("after"));
    }

    @Test
    void aStoredValueTheServerCannotReadFailsTheReadInsteadOfOpeningEmpty() throws Exception {
        // 다른 release 가 쓴 모르는 mode, 저장값의 null 칸
        for (String unreadable : List.of(
                "{\"descriptions\":{\"ExecuteSql\":\"kept\"},\"responses\":[{\"id\":\"r1\",\"tool\":\"ExecuteSql\","
                        + "\"code\":\"X\",\"mode\":\"PREPEND\",\"text\":\"t\"}]}",
                "{\"descriptions\":{\"ExecuteSql\":null},\"responses\":[]}")) {
            stored(BRANCH, unreadable);

            mockMvc.perform(get("/context/tool-tuning").param("versionId", String.valueOf(BRANCH)))
                    .andExpect(status().is5xxServerError());
            assertThat(toolTuningService.read(BRANCH)).isEqualTo(ToolTuning.EMPTY);
        }
    }

    @Test
    void aMainCommitStillOpensEmpty() throws Exception {
        stored(MAIN, AFTER);

        mockMvc.perform(get("/context/tool-tuning").param("versionId", String.valueOf(MAIN)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.descriptions").isEmpty())
                .andExpect(jsonPath("$.data.responses").isEmpty());
    }
}
