package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.controller.CodeMappingController;
import com.daquv.quvi.dto.codemapping.CodeMappingDto;
import com.daquv.quvi.dto.codemapping.CollectionResultDto;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.sl.codemapping.CodeMappingCollectionService;
import com.daquv.quvi.service.sl.codemapping.CodeMappingCrudService;
import com.daquv.quvi.service.sl.codemapping.CodeMappingPortabilityService;
import com.daquv.quvi.service.sl.codemapping.CodeMappingService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.workspace.SessionWorkspaceService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — collecting a Code Mapping now and importing a Code Mapping JSON file from the agent only raise a
 * card: the agent's call runs no collection and imports nothing, a confirm it passes does not count as a press, and what
 * the Code Mappings screen refuses (a person who is not a Maintainer collecting, a mapping with no collection query, a
 * file that is not a Code Mapping export, a frozen Branch) is refused before a card goes up. The press runs the screen's
 * own controller as the person pressing. An import reads only a file in the conversation's workspace, never a payload in
 * the call, and a file changed after the card went up is not imported. On protected main a collection card still goes
 * up — collected values are no Version's rows — while an import or a definition edit, which write the Branch, is refused
 * until a Branch is open.
 *
 * Rule: CM-C16, CM-A12, CM-C7
 */
class CodeMappingCardHandlerTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String USER = UserFixtures.createAdminUser().getUserId();
    private static final String SESSION = "s-1";
    private static final Long VERSION = 7L;
    private static final String FILE_JSON = "{\"codeMappings\":[{\"columnHint\":\"bank_cd\",\"manualValues\":"
            + "[{\"name\":\"Acme Bank\",\"codeValue\":\"001\"}]},{\"columnHint\":\"branch_cd\"}]}";

    @TempDir
    Path root;

    private final CodeMappingCrudService crud = mock(CodeMappingCrudService.class);
    private final CodeMappingCollectionService collection = mock(CodeMappingCollectionService.class);
    private final CodeMappingPortabilityService portability = mock(CodeMappingPortabilityService.class);
    private final VersionWriteGuard writeGuard = mock(VersionWriteGuard.class);
    private SessionWorkspaceService workspace;
    private CodeMappingCardHandler handler;
    private AgentState state;

    @BeforeEach
    void setUp() {
        CodeMappingController controller = new CodeMappingController(crud, collection, mock(CodeMappingService.class),
                mock(UniverseScopeGuard.class), portability, mock(ContextVersionResolver.class));
        workspace = SessionWorkspaceService.at(root, 1024 * 1024, 7);
        handler = new CodeMappingCardHandler(controller, writeGuard, workspace, null, null);
        state = new AgentState();
        state.setUserId(USER);
        state.setVersionId(VERSION);
        state.setSessionId(SESSION);
        when(crud.getMappings(any(), eq(VERSION))).thenReturn(List.of(
                CodeMappingDto.builder().id(11L).columnHint("bank_cd").collectionQuery("SELECT name, code_value FROM b")
                        .collectionOperatorUserId("user1").autoValueCount(40).build(),
                CodeMappingDto.builder().id(12L).columnHint("old_cd").build()));
        when(collection.collect(anyLong())).thenReturn(CollectionResultDto.builder().success(true).collectedCount(42)
                .build());
        signInAs(EnumSet.of(QuviRole.SL_MAINTAINER, QuviRole.SL_EDITOR));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void collectingRaisesACardAndRunsNothingEvenWhenTheAgentPassesConfirm() throws Exception {
        JsonNode res = call("collect", Map.of("columnHint", "bank_cd", "confirm", true));

        assertThat(res.path("data").path("confirmRequired").asBoolean()).isTrue();
        assertThat(res.path("data").path("card").path("arguments")).hasSize(2);
        assertThat(res.path("data").path("card").path("arguments").path("op").asText()).isEqualTo("collect");
        assertThat(res.path("data").path("changes").toString()).contains("Collected values of bank_cd", "40, never collected");
        verify(collection, never()).collect(anyLong());
    }

    @Test
    void thePressCollectsOnTheScreensPath() throws Exception {
        state.setConfirmCardApply(true);

        JsonNode res = call("collect", Map.of("columnHint", "bank_cd", "confirm", true));

        assertThat(res.path("data").path("collectedCount").asInt()).isEqualTo(42);
        verify(collection).collect(11L);
    }

    @Test
    void aPersonWhoIsNotAMaintainerGetsNoCollectionCard() throws Exception {
        signInAs(EnumSet.of(QuviRole.UNIVERSE_ADMIN, QuviRole.SL_EDITOR, QuviRole.SL_APPROVER));

        JsonNode res = call("collect", Map.of("columnHint", "bank_cd"));

        assertThat(res.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
    }

    @Test
    void aMappingWithNoCollectionQueryGetsNoCollectionCard() throws Exception {
        JsonNode res = call("collect", Map.of("columnHint", "old_cd"));

        assertThat(res.path("error").path("code").asText()).isEqualTo("PRECONDITION_NOT_MET");
    }

    @Test
    void importingRaisesACardThatCarriesTheFileNotItsContent() throws Exception {
        String name = upload(FILE_JSON);

        JsonNode res = call("import", Map.of("file", name, "deleteMissing", true, "confirm", true));

        JsonNode data = res.path("data");
        assertThat(data.path("confirmRequired").asBoolean()).isTrue();
        assertThat(data.path("changes").toString()).contains("branch_cd", "old_cd", "its values entered by hand replaced by 1 from the file");
        JsonNode cardArgs = data.path("card").path("arguments");
        assertThat(cardArgs.path("file").asText()).isEqualTo(name);
        assertThat(cardArgs.path("sessionId").asText()).isEqualTo(SESSION);
        assertThat(cardArgs.toString()).doesNotContain("Acme Bank");
        verify(portability, never()).importJson(any(), any(), anyBoolean(), any());
    }

    @Test
    void thePressImportsTheFileAsThePersonPressing() throws Exception {
        String name = upload(FILE_JSON);
        JsonNode card = call("import", Map.of("file", name)).path("data").path("card").path("arguments");
        state.setSessionId(null);
        state.setConfirmCardApply(true);

        Map<String, Object> pressed = MAPPER.convertValue(card, Map.class);
        pressed.put("confirm", true);
        JsonNode res = call("import", pressed);

        assertThat(res.path("success").asBoolean()).as(res.toString()).isTrue();
        verify(portability).importJson(eq(VERSION), eq(MAPPER.readValue(FILE_JSON, Map.class)), eq(false), eq(USER));
    }

    @Test
    void aFileChangedAfterTheCardIsNotImported() throws Exception {
        String name = upload(FILE_JSON);
        JsonNode card = call("import", Map.of("file", name)).path("data").path("card").path("arguments");
        Files.writeString(workspace.resolve(USER, SESSION, name).orElseThrow(), "{\"codeMappings\":[]}");
        state.setConfirmCardApply(true);

        Map<String, Object> pressed = MAPPER.convertValue(card, Map.class);
        pressed.put("confirm", true);
        JsonNode res = call("import", pressed);

        assertThat(res.path("error").path("code").asText()).isEqualTo("PRECONDITION_NOT_MET");
        verify(portability, never()).importJson(any(), any(), anyBoolean(), any());
    }

    @Test
    void whatTheScreensImportRefusesGetsNoCard() throws Exception {
        assertThat(call("import", Map.of("file", "missing.json")).path("error").path("code").asText())
                .isEqualTo("FILE_NOT_FOUND");
        assertThat(call("import", Map.of("file", upload("{\"mappings\":[]}"))).path("error")
                .path("code").asText()).isEqualTo("INVALID_ARGUMENT");

        doThrow(new BusinessException(ExceptionMessage.INVALID_INPUT, "Pull Request is open"))
                .when(writeGuard).checkWritable(VERSION);
        JsonNode frozen = call("import", Map.of("file", upload(FILE_JSON)));
        assertThat(frozen.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(frozen.path("data").path("confirmRequired").asBoolean()).isFalse();
    }

    @Test
    void withNoOneToPressNoCardIsRaised() throws Exception {
        state.setWorkflowType(WorkflowType.BOT_TRIGGER);

        assertThat(call("collect", Map.of("columnHint", "bank_cd")).path("error").path("code").asText())
                .isEqualTo("TOOL_NOT_AVAILABLE");
    }

    @Test
    void onProtectedMainACollectionCardGoesUpButBranchWritesWaitForABranch() throws Exception {
        state.setBranchOpener((name, description) -> 8L);
        String name = upload(FILE_JSON);

        JsonNode collect = call("collect", Map.of("columnHint", "bank_cd"));
        JsonNode imported = call("import", Map.of("file", name));
        JsonNode added = call("addMapping", Map.of("columnHint", "branch_cd"));

        assertThat(collect.path("data").path("confirmRequired").asBoolean()).as(collect.toString()).isTrue();
        assertThat(imported.path("error").path("code").asText()).isEqualTo("PRECONDITION_NOT_MET");
        assertThat(added.path("error").path("code").asText()).isEqualTo("PRECONDITION_NOT_MET");
        verify(writeGuard, never()).checkWritable(anyLong());
    }

    private String upload(String json) throws Exception {
        return workspace.put(USER, SESSION, "code-mappings.json", json.getBytes(StandardCharsets.UTF_8)).get(0).name();
    }

    private JsonNode call(String op, Map<String, Object> args) throws Exception {
        Map<String, Object> withOp = new HashMap<>(args);
        withOp.putIfAbsent("op", op);
        return MAPPER.readTree(whenSuccess(ToolName.EDIT_CODE_MAPPINGS.wire(), handler.execute(state, ToolName.EDIT_CODE_MAPPINGS.wire(), withOp)));
    }

    private static void signInAs(Set<QuviRole> roles) {
        QuviUserDetails details = new QuviUserDetails(UserFixtures.createAdminUser(), roles);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }
}
