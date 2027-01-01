package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.controller.CodeMappingController;
import com.daquv.quvi.dto.codemapping.CodeMappingDto;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.sl.codemapping.CodeCollectionLog;
import com.daquv.quvi.service.sl.codemapping.CodeMappingCollectionService;
import com.daquv.quvi.service.sl.codemapping.CodeMappingCrudService;
import com.daquv.quvi.service.sl.codemapping.CodeMappingPortabilityService;
import com.daquv.quvi.service.sl.codemapping.CodeMappingService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — the agent reads a Code Mapping's collection runs through the Code Mappings screen's own controller,
 * and a schedule on a Branch is said to run only after merge rather than shown as never running.
 *
 * Rule: CM-C16, CM-I14
 */
class CodeMappingReadHandlerTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String USER = UserFixtures.createAdminUser().getUserId();
    private static final Long VERSION = 7L;

    private final CodeMappingCrudService crud = mock(CodeMappingCrudService.class);
    private final CodeMappingCollectionService collection = mock(CodeMappingCollectionService.class);
    private CodeMappingReadHandler handler;
    private AgentState state;

    @BeforeEach
    void setUp() {
        CodeMappingController controller = new CodeMappingController(crud, collection, mock(CodeMappingService.class),
                mock(UniverseScopeGuard.class), mock(CodeMappingPortabilityService.class),
                mock(ContextVersionResolver.class));
        handler = new CodeMappingReadHandler(controller);
        state = new AgentState();
        state.setUserId(USER);
        state.setVersionId(VERSION);
        signInAs(EnumSet.of(QuviRole.SL_EDITOR));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aScheduleOnABranchIsSaidToRunAfterMergeAndRecentRunsAreListed() throws Exception {
        when(crud.getMappings(any(), eq(VERSION))).thenReturn(List.of(CodeMappingDto.builder().id(11L)
                .columnHint("bank_cd").collectionQuery("SELECT name, code_value FROM b").schedule("0 0 3 * * *")
                .build()));
        when(collection.log(11L)).thenReturn(List.of(
                new CodeCollectionLog.Entry(LocalDateTime.of(2026, 12, 1, 3, 0), null, "failed", null, "timeout")));

        JsonNode data = MAPPER.readTree(whenSuccess("ListCodeMappingRuns", handler.execute(state, ToolName.LIST_CODE_MAPPING_RUNS.wire(),
                Map.of("columnHint", "BANK_CD")))).path("data");

        assertThat(data.path("note").asText()).contains("after it is merged");
        assertThat(data.path("recentRuns").get(0).path("by").asText()).isEqualTo("automatic");
        assertThat(data.path("recentRuns").get(0).path("message").asText()).isEqualTo("timeout");
    }

    private static void signInAs(Set<QuviRole> roles) {
        QuviUserDetails details = new QuviUserDetails(UserFixtures.createAdminUser(), roles);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }
}
