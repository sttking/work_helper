package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.columnprofile.ColumnProfileCollectionService;
import com.daquv.quvi.service.columnprofile.ColumnProfileQueryService;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.decoding.DecodingRulePayloadSource;
import com.daquv.quvi.service.decoding.DecodingRuleService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purpose: invariant — everyone the Agent screen opens to, Auditor included, reads the SQL_AGENT node's Decoding
 * Rule list with the candidate columns, and the Column Profile collection status beside it, while
 * adding, changing and deleting a rule stay closed to an Auditor and a person with no role reads none of it.
 *
 * Rule: DR-C2
 */
class DecodingRuleReadsAnswerCurationReadersTest {

    private static final long UNIVERSE = 1L;
    private static final long VERSION = 10L;
    private static final List<String> READS = List.of(
            "/semantic-layer/decoding-rules",
            "/semantic-layer/decoding-rules/candidate-columns", "/semantic-layer/column-profiles");

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        DecodingRuleService ruleService = mock(DecodingRuleService.class);
        when(ruleService.resolveUniverseIdByUser(any())).thenReturn(UNIVERSE);
        when(ruleService.resolveMainVersionId(anyLong())).thenReturn(VERSION);
        when(ruleService.universeIdOfVersion(anyLong())).thenReturn(UNIVERSE);
        when(ruleService.versionIdOfRule(anyLong())).thenReturn(VERSION);
        when(ruleService.list(anyLong())).thenReturn(List.of());
        when(ruleService.candidateColumns(anyLong())).thenReturn(List.of());
        DecodingRulePayloadSource payloadSource = mock(DecodingRulePayloadSource.class);
        when(payloadSource.select(anyLong()))
                .thenReturn(new DecodingRulePayloadSource.Selection(0, null, List.of()));
        ContextVersionResolver versions = mock(ContextVersionResolver.class);
        when(versions.currentMain()).thenReturn(VERSION);
        ColumnProfileQueryService profiles = mock(ColumnProfileQueryService.class);
        when(profiles.summaries(anyLong())).thenReturn(List.of());

        mockMvc = MockMvcBuilders.standaloneSetup(
                        new DecodingRuleController(ruleService, payloadSource,
                                mock(UniverseScopeGuard.class), versions),
                        new ColumnProfileController(profiles, mock(ColumnProfileCollectionService.class),
                                mock(UniverseScopeGuard.class), versions))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void anAuditorReadsTheRuleListAndTheCollectionStatus() throws Exception {
        signIn(QuviRole.AUDITOR);

        for (String path : READS) {
            mockMvc.perform(get(path)).andExpect(status().isOk());
        }
    }

    @Test
    void aSemanticLayerEditorStillReadsThem() throws Exception {
        signIn(QuviRole.SL_EDITOR);

        for (String path : READS) {
            mockMvc.perform(get(path)).andExpect(status().isOk());
        }
    }

    @Test
    void anAuditorWritesNoRule() throws Exception {
        signIn(QuviRole.AUDITOR);

        mockMvc.perform(post("/semantic-layer/decoding-rules").param("versionId", String.valueOf(VERSION))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/semantic-layer/decoding-rules/5").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/semantic-layer/decoding-rules/5/delete"))
                .andExpect(status().isForbidden());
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
