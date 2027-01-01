package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.controller.SemanticLayerController;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.sl.SlDdlImportPreviewDto;
import com.daquv.quvi.dto.sl.SlDdlImportRequest;
import com.daquv.quvi.dto.sl.SlImportPreviewDto;
import com.daquv.quvi.dto.sl.SlImportRequest;
import com.daquv.quvi.dto.sl.SlImportResultDto;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.workspace.SessionWorkspaceService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — importing tables from the agent (source db, or ddl in the workspace) only raises a card: the agent's
 * call writes nothing even when it passes confirm, what the screen refuses is refused before a card goes up, and only the
 * person's press runs the Semantic Layer screen's import. Importing is the Semantic Layer Editor's, as on the screen, and
 * needs a person to press. A card raised from a workspace file imports only the file the person saw — a file changed
 * since writes nothing. A preview of a db import reads what it would change, raising no card and writing nothing; it
 * is closed to an Auditor and takes db tables only. A new table whose name is taken raises no card.
 *
 * Rule: UX-I20, MSF-C16, SL-C11
 */
class ImportTablesHandlerTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String USER = "editor-1";
    private static final String SESSION = "s-1";
    private static final long UNIVERSE = 3L;
    private static final long VERSION = 7L;

    @TempDir
    Path root;

    private final SemanticLayerController semanticLayer = mock(SemanticLayerController.class);
    private final UniverseService universes = mock(UniverseService.class);
    private final DbSourceService dbSources = mock(DbSourceService.class);
    private final SettingService settings = mock(SettingService.class);
    private SessionWorkspaceService workspace;
    private ImportTablesHandler handler;
    private AgentState state;

    @BeforeEach
    void setUp() {
        workspace = SessionWorkspaceService.at(root, 10_000_000, 7);
        handler = new ImportTablesHandler(semanticLayer, null, universes, dbSources, workspace, settings);
        state = new AgentState();
        state.setUserId(USER);
        state.setSessionId(SESSION);
        state.setVersionId(VERSION);
        when(settings.universeIdOf(USER)).thenReturn(UNIVERSE);
        when(universes.dbSourceIdsOf(UNIVERSE)).thenReturn(List.of(5L));
        when(dbSources.labelsByConnectionId()).thenReturn(Map.of(5L, "postgresql://db:5432/sales", 6L,
                "oracle://db2:1521/hr"));
        signInAs(Set.of(QuviRole.SL_EDITOR));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void importingFromTheDbRaisesACardAndImportsNothingEvenWithConfirm() throws Exception {
        when(semanticLayer.previewImport(eq(VERSION), any())).thenReturn(ok(preview("NEW", 1)));

        JsonNode res = call("db", Map.of("tables", List.of("orders"), "confirm", true));

        assertThat(res.path("data").path("confirmRequired").asBoolean()).isTrue();
        assertThat(res.path("data").path("card").path("arguments").path("dbSourceId").asLong()).isEqualTo(5L);
        assertThat(res.path("data").path("changes").toString()).contains("orders", "new");
        verify(semanticLayer, never()).importFromDb(anyLong(), any());
    }

    @Test
    void thePressRunsTheScreensImportFromTheDb() throws Exception {
        when(semanticLayer.importFromDb(eq(VERSION), any())).thenReturn(ok(SlImportResultDto.builder()
                .tablesCreated(1).build()));
        state.setConfirmCardApply(true);

        JsonNode res = call("db", Map.of("tables", List.of("orders"), "dbSourceId", 5,
                "confirm", true));

        assertThat(res.path("success").asBoolean()).isTrue();
        ArgumentCaptor<SlImportRequest> request = ArgumentCaptor.forClass(SlImportRequest.class);
        verify(semanticLayer).importFromDb(eq(VERSION), request.capture());
        assertThat(request.getValue().getTableNames()).containsExactly("orders");
        assertThat(request.getValue().getConnectionId()).isEqualTo(5L);
    }

    @Test
    void tablesThatAlreadyMatchTheDbGetNoCard() throws Exception {
        when(semanticLayer.previewImport(eq(VERSION), any())).thenReturn(ok(preview("UNCHANGED", 0)));

        JsonNode res = call("db", Map.of("tables", List.of("orders")));

        assertThat(res.path("error").path("code").asText()).isEqualTo("NO_OP_EDIT");
    }

    @Test
    void aNewTableWhoseNameIsTakenGetsNoCard() throws Exception {
        SlImportPreviewDto preview = preview("NEW", 1);
        preview.getTables().get(0).setNameRefusal("orders is used by a Semantic Table of schema archive");
        when(semanticLayer.previewImport(eq(VERSION), any())).thenReturn(ok(preview));

        JsonNode res = call("db", Map.of("tables", List.of("orders")));

        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(res.path("error").path("message").asText()).contains("Semantic Table of schema archive");
    }

    @Test
    void aUniverseWithSeveralDbSourcesNeedsOneNamed() throws Exception {
        when(universes.dbSourceIdsOf(UNIVERSE)).thenReturn(List.of(5L, 6L));

        JsonNode res = call("db", Map.of("tables", List.of("orders")));

        assertThat(res.path("error").path("code").asText()).isEqualTo("MISSING_ARGUMENT");
        assertThat(res.path("error").path("message").asText()).contains("5 = postgresql", "6 = oracle");
        verify(semanticLayer, never()).previewImport(anyLong(), any());
    }

    @Test
    void ddlTheScreenRefusesGetsNoCard() throws Exception {
        workspace.write(USER, SESSION, "schema.sql", bytes("CREATE VIEW v AS SELECT 1"));
        when(semanticLayer.previewDdlImport(eq(VERSION), any())).thenReturn(ok(SlDdlImportPreviewDto.builder()
                .tables(List.of()).refusals(List.of(new SlDdlImportPreviewDto.Refusal(1, "defines a view")))
                .build()));

        JsonNode res = call("ddl", Map.of("file", "outputs/schema.sql"));

        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(res.path("error").path("message").asText()).contains("#1", "defines a view");
    }

    @Test
    void aDdlCardImportsOnlyTheFileThePersonSaw() throws Exception {
        workspace.write(USER, SESSION, "schema.sql", bytes("CREATE TABLE orders (id INT)"));
        when(semanticLayer.previewDdlImport(eq(VERSION), any())).thenReturn(ok(ddlPreview()));
        JsonNode card = call("ddl", Map.of("file", "outputs/schema.sql", "confirm", true))
                .path("data").path("card").path("arguments");
        verify(semanticLayer, never()).importDdl(anyLong(), any());
        assertThat(card.path("sessionId").asText()).isEqualTo(SESSION);

        // 누르는 쪽의 state 에는 대화가 없다 — 카드가 실은 작업 공간과 지문으로 읽는다.
        workspace.write(USER, SESSION, "schema.sql", bytes("CREATE TABLE orders (id INT, note TEXT)"));
        JsonNode changed = press(card);

        assertThat(changed.path("error").path("code").asText()).isEqualTo("PRECONDITION_NOT_MET");
        verify(semanticLayer, never()).importDdl(anyLong(), any());

        workspace.write(USER, SESSION, "schema.sql", bytes("CREATE TABLE orders (id INT)"));
        when(semanticLayer.importDdl(eq(VERSION), any())).thenReturn(ok(SlImportResultDto.builder()
                .tablesCreated(1).build()));
        JsonNode applied = press(card);

        assertThat(applied.path("success").asBoolean()).isTrue();
        ArgumentCaptor<SlDdlImportRequest> request = ArgumentCaptor.forClass(SlDdlImportRequest.class);
        verify(semanticLayer).importDdl(eq(VERSION), request.capture());
        assertThat(request.getValue().getDdl()).isEqualTo("CREATE TABLE orders (id INT)");
    }

    @Test
    void withoutTheEditorRoleAnImportIsRefusedBeforeACard() throws Exception {
        signInAs(Set.of(QuviRole.UNIVERSE_ADMIN));
        workspace.write(USER, SESSION, "schema.sql", bytes("CREATE TABLE orders (id INT)"));

        for (JsonNode res : List.of(call("db", Map.of("tables", List.of("orders"))),
                call("ddl", Map.of("file", "outputs/schema.sql")))) {
            assertThat(res.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        }
        verify(semanticLayer, never()).previewImport(anyLong(), any());
        verify(semanticLayer, never()).previewDdlImport(anyLong(), any());
    }

    @Test
    void aTurnNobodyWatchesRaisesNoCard() throws Exception {
        state.setWorkflowType(WorkflowType.BOT_TRIGGER);

        JsonNode res = call("db", Map.of("tables", List.of("orders")));

        assertThat(res.path("error").path("code").asText()).isEqualTo("TOOL_NOT_AVAILABLE");
        verify(semanticLayer, never()).previewImport(anyLong(), any());
    }

    @Test
    void aCallNamingNoSourceIsRefused() throws Exception {
        JsonNode res = MAPPER.readTree(whenSuccess("ImportTables", handler.execute(state, "ImportTables",
                new HashMap<>(Map.of("tables", List.of("orders"))))));

        assertThat(res.path("error").path("code").asText()).isEqualTo("MISSING_ARGUMENT");
    }

    @Test
    void aPreviewReadsWhatTheImportWouldChange_withoutACardOrABranch_andImportsNothing() throws Exception {
        SlImportPreviewDto preview = preview("NEW", 1);
        when(semanticLayer.previewImport(eq(VERSION), any())).thenReturn(ok(preview));
        state.setWorkflowType(WorkflowType.BOT_TRIGGER);

        JsonNode res = call("db", Map.of("tables", List.of("orders"), "schema", "sales", "preview", true));

        assertThat(res.path("success").asBoolean()).isTrue();
        assertThat(res.path("data").has("confirmRequired")).isFalse();
        assertThat(res.path("data").path("dbSourceId").asLong()).isEqualTo(5L);
        assertThat(res.path("data").path("preview").path("tables").get(0).path("tableName").asText())
                .isEqualTo("orders");
        ArgumentCaptor<SlImportRequest> request = ArgumentCaptor.forClass(SlImportRequest.class);
        verify(semanticLayer).previewImport(eq(VERSION), request.capture());
        assertThat(request.getValue().getSchema()).isEqualTo("sales");
        verify(semanticLayer, never()).importFromDb(anyLong(), any());
    }

    @Test
    void aPreviewReadsTheSourceCatalog_soItIsClosedToAnAuditor_andNeedsDbTables() throws Exception {
        for (JsonNode res : List.of(call("db", Map.of("preview", true)),
                call("ddl", Map.of("file", "outputs/schema.sql", "preview", true)))) {
            assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        }
        signInAs(Set.of(QuviRole.AUDITOR));

        JsonNode res = call("db", Map.of("tables", List.of("orders"), "preview", true));

        assertThat(res.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        verify(semanticLayer, never()).previewImport(anyLong(), any());
    }

    private JsonNode press(JsonNode cardArguments) throws Exception {
        AgentState pressing = new AgentState();
        pressing.setUserId(USER);
        pressing.setVersionId(VERSION);
        pressing.setConfirmCardApply(true);
        Map<String, Object> args = new HashMap<>(MAPPER.convertValue(cardArguments, Map.class));
        args.put("confirm", true);
        return MAPPER.readTree(whenSuccess("ImportTables", handler.execute(pressing, "ImportTables", args)));
    }

    private JsonNode call(String source, Map<String, Object> args) throws Exception {
        Map<String, Object> withSource = new HashMap<>(args);
        withSource.put("source", source);
        return MAPPER.readTree(whenSuccess("ImportTables", handler.execute(state, "ImportTables", withSource)));
    }

    private static void signInAs(Set<QuviRole> roles) {
        QuviUserDetails details = new QuviUserDetails(UserFixtures.createAdminUser(), roles);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }

    private static SlImportPreviewDto preview(String status, int newTables) {
        return SlImportPreviewDto.builder()
                .summary(SlImportPreviewDto.Summary.builder().newTables(newTables).build())
                .tables(List.of(SlImportPreviewDto.TablePreview.builder().tableName("orders").status(status)
                        .newColumns(List.of()).build()))
                .build();
    }

    private static SlDdlImportPreviewDto ddlPreview() {
        return SlDdlImportPreviewDto.builder()
                .tables(List.of(SlDdlImportPreviewDto.TablePreview.builder().tableName("orders").status("NEW")
                        .columns(List.of()).build()))
                .refusals(List.of())
                .build();
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static <T> ResponseEntity<SuccessResponse<T>> ok(T data) {
        return ResponseEntity.ok(SuccessResponse.success(data));
    }
}
