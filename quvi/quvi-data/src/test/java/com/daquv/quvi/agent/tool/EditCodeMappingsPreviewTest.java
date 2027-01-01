package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.controller.CodeMappingController;
import com.daquv.quvi.dto.codemapping.CollectionPreviewDto;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.sl.codemapping.CodeMappingCollectionService;
import com.daquv.quvi.service.sl.codemapping.CodeMappingCrudService;
import com.daquv.quvi.service.sl.codemapping.CodeMappingPortabilityService;
import com.daquv.quvi.service.sl.codemapping.CodeMappingService;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.workspace.SessionWorkspaceService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — EditCodeMappings op test tries a schedule or a collection query before it is saved and writes
 * nothing: it needs no Branch (it runs on protected main too) and raises no card. The schedule answers whether a save
 * would take it and its next runs; the collection query runs the Code Mappings screen's own preview on this
 * conversation's Version, only for a person who may collect, and names the column a collection would miss.
 *
 * Rule: CM-C3
 */
class EditCodeMappingsPreviewTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String USER = UserFixtures.createAdminUser().getUserId();
    private static final Long VERSION = 7L;

    private final CodeMappingCrudService crud = mock(CodeMappingCrudService.class);
    private final CodeMappingCollectionService collection = mock(CodeMappingCollectionService.class);
    private final VersionWriteGuard writeGuard = mock(VersionWriteGuard.class);
    private CodeMappingCardHandler handler;
    private AgentState state;

    @BeforeEach
    void setUp() {
        CodeMappingController controller = new CodeMappingController(crud, collection, mock(CodeMappingService.class),
                mock(UniverseScopeGuard.class), mock(CodeMappingPortabilityService.class),
                mock(ContextVersionResolver.class));
        handler = new CodeMappingCardHandler(controller, writeGuard, mock(SessionWorkspaceService.class), null, null);
        state = new AgentState();
        state.setUserId(USER);
        state.setVersionId(VERSION);
        // main 위의 대화 — Branch 에 쓰는 op 는 Branch 를 열라고 거절된다.
        state.setBranchOpener((name, description) -> 8L);
        when(crud.universeIdOfVersion(VERSION)).thenReturn(3L);
        signInAs(EnumSet.of(QuviRole.SL_MAINTAINER, QuviRole.SL_EDITOR));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aScheduleIsTriedWithoutABranch_andAnUnreadableOneSaysASaveWouldRefuseIt() throws Exception {
        JsonNode nightly = call(Map.of("test", "schedule", "schedule", "0 0 3 * * *"));
        JsonNode typo = call(Map.of("test", "schedule", "schedule", "every night"));

        assertThat(nightly.path("data").path("test").asText()).isEqualTo("schedule");
        assertThat(nightly.path("data").path("result").path("valid").asBoolean()).isTrue();
        assertThat(nightly.path("data").path("result").path("nextRuns")).hasSize(3);
        assertThat(nightly.path("data").path("confirmRequired").asBoolean()).isFalse();
        assertThat(typo.path("data").path("result").path("valid").asBoolean()).isFalse();
        assertThat(typo.path("data").path("result").path("note").asText()).contains("refuse");
        verifyNoInteractions(writeGuard, collection);
    }

    @Test
    void aCollectionQueryRunsTheScreensPreviewOnThisVersion_andNamesAMissingColumn() throws Exception {
        when(collection.preview(eq(3L), eq(VERSION), eq("SELECT nm AS name FROM regions"), any()))
                .thenReturn(CollectionPreviewDto.builder().rowCount(0).rows(List.<String[]>of())
                        .missingColumns(List.of("code_value")).elapsedMs(5).build());

        JsonNode tried = call(Map.of("test", "collectionQuery", "collectionQuery", "SELECT nm AS name FROM regions"));

        assertThat(tried.path("data").path("result").path("missingColumns").get(0).asText()).isEqualTo("code_value");
        assertThat(tried.path("data").path("result").path("note").asText()).contains("fails");
        verifyNoInteractions(writeGuard);
    }

    @Test
    void onlyAPersonWhoMayCollectRunsACollectionQuery() throws Exception {
        signInAs(EnumSet.of(QuviRole.UNIVERSE_ADMIN, QuviRole.SL_EDITOR, QuviRole.SL_APPROVER));

        JsonNode refused = call(Map.of("test", "collectionQuery", "collectionQuery", "SELECT 1"));

        assertThat(refused.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        verifyNoInteractions(collection);
    }

    @Test
    void aFieldTheTestDoesNotTakeOrAnUnknownTestIsRefused() throws Exception {
        JsonNode withHint = call(Map.of("test", "schedule", "schedule", "manual", "columnHint", "bank_cd"));
        JsonNode both = call(Map.of("test", "schedule", "schedule", "manual", "collectionQuery", "SELECT 1"));
        JsonNode unknown = call(Map.of("test", "search"));

        assertThat(withHint.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(both.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(unknown.path("error").path("message").asText()).contains("schedule", "collectionQuery");
        verifyNoInteractions(collection);
    }

    private JsonNode call(Map<String, Object> args) throws Exception {
        Map<String, Object> withOp = new HashMap<>(args);
        withOp.put("op", "test");
        return MAPPER.readTree(whenSuccess(ToolName.EDIT_CODE_MAPPINGS.wire(),
                handler.execute(state, ToolName.EDIT_CODE_MAPPINGS.wire(), withOp)));
    }

    private static void signInAs(Set<QuviRole> roles) {
        QuviUserDetails details = new QuviUserDetails(UserFixtures.createAdminUser(), roles);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }
}
