package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.settings.SettingAreas;
import com.daquv.quvi.agent.tool.settings.UsersSettingArea;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.service.tool.ToolHandler;
import com.daquv.quvi.controller.CodeMappingController;
import com.daquv.quvi.controller.ListFolderController;
import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.entity.DocumentQuery;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.ApiKeyRepository;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.DocumentQueryRepository;
import com.daquv.quvi.repository.RemoteMcpServerRepository;
import com.daquv.quvi.repository.SavedSqlRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.document.DocumentEntries;
import com.daquv.quvi.service.document.DocumentEntryService;
import com.daquv.quvi.service.listfolder.FolderedList;
import com.daquv.quvi.service.listfolder.ListFolderScopes;
import com.daquv.quvi.service.listfolder.ListFolderService;
import com.daquv.quvi.service.scheduler.NamedLock;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.universe.UniverseCrudService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.user.UserService;
import com.daquv.quvi.service.workspace.SessionWorkspaceService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — a list screen's folders are read and changed through the agent too, through the list's own folder door
 * and its roles: the agent's call writes nothing and only raises a card, the press writes, and a person the screen shows
 * the list without folders (a Universe Admin on the Users screen) gets neither the folders nor a card, nor a press. A
 * list whose screen is reached by its own tools (Document Queries, Code Mappings) has its folders on those tools, and
 * the card a conversation on main raises is pressed without a Branch, because folders are outside Versions.
 *
 * Rule: LF-C2, LF-A2, UX-I20
 */
class ListFolderPartTest {

    private static final String ME = "user1";

    private final Map<String, String> texts = new HashMap<>();
    private EditSettingAreasHandler edit;
    private ReadSettingAreasHandler get;
    private AgentState state;
    private ListFolderController controller;

    @BeforeEach
    void setUp() {
        TextStoreService textStore = mock(TextStoreService.class);
        when(textStore.read(any(), anyString(), anyString()))
                .thenAnswer(inv -> texts.get(inv.getArgument(1) + "/" + inv.getArgument(2)));
        doAnswer(inv -> texts.put(inv.getArgument(1) + "/" + inv.getArgument(2), inv.getArgument(3)))
                .when(textStore).write(any(), anyString(), anyString(), anyString());
        NamedLock lock = mock(NamedLock.class);
        when(lock.inLock(anyString(), any(Supplier.class))).thenAnswer(inv -> ((Supplier<?>) inv.getArgument(1)).get());
        UserRepository users = mock(UserRepository.class);
        when(users.findAllLive()).thenReturn(List.of(UserFixtures.createUser("user1"), UserFixtures.createUser("user2"),
                UserFixtures.createUser("user3")));
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(ME)).thenReturn(1L);
        DocumentQueryRepository documentQueries = mock(DocumentQueryRepository.class);
        when(documentQueries.findByUniverseIdOrderByNameAsc(1L)).thenReturn(List.of(
                DocumentQuery.builder().id(70L).ref(7L).universeId(1L).name("Notices").build()));
        CodeMappingRepository codeMappings = mock(CodeMappingRepository.class);
        when(codeMappings.findByUniverseId(1L)).thenReturn(List.of(
                CodeMapping.builder().id(30L).columnHint("orders.status").universeId(1L).build()));
        ListFolderScopes scopes = new ListFolderScopes(settings, lock, documentQueries, codeMappings, users,
                mock(ApiKeyRepository.class), mock(DbSourceRepository.class), mock(RemoteMcpServerRepository.class),
                mock(SavedSqlRepository.class));
        controller = new ListFolderController(new ListFolderService(textStore), scopes);

        SettingAreas areas = new SettingAreas(List.of(new UsersSettingArea(mock(UserService.class),
                mock(UniverseCrudService.class), mock(UniverseService.class), mock(UniverseScopeGuard.class), settings)));
        List<SettingAreaPart> parts = List.of(ListFolderPart.ofList("users", "Users screen", "accounts",
                FolderedList.USER, controller));
        edit = new EditSettingAreasHandler(settings, areas, parts);
        get = new ReadSettingAreasHandler(settings, areas, parts);
        state = new AgentState();
        state.setUserId(ME);
    }

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void foldersAreMadeAndFilledOnlyByPressingTheCard() throws Exception {
        signIn(QuviRole.ACCESS_ADMIN);

        JsonNode card = press("createFolder", null, Map.of("name", "Finance"), false).path("data");
        assertThat(card.path("confirmRequired").asBoolean()).isTrue();
        assertThat(folders()).isEmpty();

        press("createFolder", null, Map.of("name", "Finance"), true);
        String folderId = folders().get(0).path("id").asText();

        JsonNode placeCard = press("placeInFolder", null, Map.of("itemIds", List.of("user1", "user2", "ghost"),
                "folderId", folderId), false).path("data");
        assertThat(placeCard.path("confirmRequired").asBoolean()).isTrue();
        assertThat(folders().get(0).path("itemCount").asInt()).isZero();

        JsonNode placed = press("placeInFolder", null, Map.of("itemIds", List.of("user1", "user2", "ghost"),
                "folderId", folderId), true).path("data");
        assertThat(placed.path("refused").toString()).contains("ghost");
        assertThat(folders().get(0).path("itemIds").toString()).contains("user1", "user2").doesNotContain("ghost");

        press("deleteFolder", folderId, null, true);
        assertThat(folders()).isEmpty();
    }

    @Test
    void aNameTheListAlreadyHasIsRefusedBeforeACardGoesUp() throws Exception {
        signIn(QuviRole.SYSTEM_ADMIN);
        press("createFolder", null, Map.of("name", "Finance"), true);

        JsonNode again = press("createFolder", null, Map.of("name", "finance"), false);

        assertThat(again.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(folders()).hasSize(1);
    }

    @Test
    void aUniverseAdminGetsNeitherThePeopleFoldersNorACardNorAPress() throws Exception {
        signIn(QuviRole.ACCESS_ADMIN);
        press("createFolder", null, Map.of("name", "Finance"), true);
        String stored = Map.copyOf(texts).toString();

        signIn(QuviRole.UNIVERSE_ADMIN);
        JsonNode view = JsonMappers.DEFAULT.readTree(whenSuccess("ReadResources", get.execute(state, "ReadResources",
                Map.of("area", "users", "view", "folders"))));
        JsonNode card = press("createFolder", null, Map.of("name", "Ops"), false);
        JsonNode pressed = press("createFolder", null, Map.of("name", "Ops"), true);

        assertThat(view.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        assertThat(card.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        assertThat(pressed.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        assertThat(texts.toString()).isEqualTo(stored);
    }

    @Test
    void documentQueryFoldersAreOnTheDocumentTabsToolsAndPressedOnMain() throws Exception {
        signIn(QuviRole.SL_EDITOR);
        ListFolderPart part = ListFolderPart.onTool("Document tab", "Document Queries", "ListDocuments view folders",
                FolderedList.DOCUMENT_QUERY, controller, EditDocumentHandler::folderCard);
        ListDocumentsHandler read = new ListDocumentsHandler(mock(DocumentEntries.class),
                mock(DocumentEntryService.class), mock(SettingService.class), null, part);
        EditDocumentHandler write = new EditDocumentHandler(mock(DocumentEntryService.class),
                mock(SettingService.class), null, part);
        Map<String, Object> view = Map.of("view", "folders");

        pressCard(write, "EditDocument", Map.of("op", "createFolder", "name", "Finance"));
        JsonNode created = toolFolders(read, "ListDocuments", view);
        String folderId = created.get(0).path("id").asText();
        JsonNode placed = pressCard(write, "EditDocument", Map.of("op", "placeInFolder", "folderId", folderId,
                "itemIds", List.of("7", "70")));

        assertThat(placed.path("data").path("refused").toString()).contains("70").doesNotContain("\"7\"");
        assertThat(toolFolders(read, "ListDocuments", view).get(0).path("itemIds").toString()).isEqualTo("[\"7\"]");
    }

    @Test
    void codeMappingFoldersAreOnTheCodeMappingToolsAndPressedOnMain() throws Exception {
        signIn(QuviRole.SL_EDITOR);
        ListFolderPart part = ListFolderPart.onTool("Code Mappings screen", "Code Mappings",
                "RetrieveCodeMapping's `mappings[].folder`", FolderedList.CODE_MAPPING, controller,
                CodeMappingCardHandler::folderCard);
        CodeMappingCardHandler write = new CodeMappingCardHandler(mock(CodeMappingController.class),
                mock(VersionWriteGuard.class), mock(SessionWorkspaceService.class), null, part);

        JsonNode created = pressCard(write, "EditCodeMappings", Map.of("op", "createFolder", "name", "Sales"));
        String folderId = created.path("data").path("result").path("folders").get(0).path("id").asText();
        pressCard(write, "EditCodeMappings", Map.of("op", "placeInFolder", "folderId", folderId,
                "itemIds", List.of("orders.status")));
        pressCard(write, "EditCodeMappings", Map.of("op", "renameFolder", "folderId", folderId, "name", "Revenue"));

        assertThat(part.placed()).containsOnlyKeys("orders.status");
        assertThat(part.placed().get("orders.status").name()).isEqualTo("Revenue");

        signIn(QuviRole.AUDITOR);
        assertThat(part.placed()).containsOnlyKeys("orders.status");

        signIn(QuviRole.ACCESS_ADMIN);
        assertThat(part.placed()).as("목록 화면이 폴더를 보이지 않는 사람 — 목록 읽기는 막지 않고 폴더만 빠진다").isEmpty();
    }

    // 도구가 세운 카드의 인자 그대로 누른다 — 카드만으로는 아무것도 쓰이지 않는다. 대화는 main 위(Branch 없음)다.
    private JsonNode pressCard(ToolHandler<ToolState> tool, String name, Map<String, Object> args)
            throws Exception {
        String stored = Map.copyOf(texts).toString();
        state.setConfirmCardApply(false);
        JsonNode card = JsonMappers.DEFAULT.readTree(tool.execute(state, name, args)).path("data").path("card");
        assertThat(card.path("tool").asText()).isEqualTo(name);
        assertThat(texts.toString()).isEqualTo(stored);

        Map<String, Object> pressed = new LinkedHashMap<>(JsonMappers.DEFAULT.convertValue(card.path("arguments"),
                new TypeReference<Map<String, Object>>() {}));
        pressed.put("confirm", true);
        state.setConfirmCardApply(true);
        JsonNode result = JsonMappers.DEFAULT.readTree(tool.execute(state, name, pressed));
        assertThat(result.path("error").isMissingNode()).as(result.toString()).isTrue();
        return result;
    }

    private JsonNode toolFolders(ToolHandler<ToolState> tool, String name, Map<String, Object> args)
            throws Exception {
        JsonNode res = JsonMappers.DEFAULT.readTree(tool.execute(state, name, args));
        return res.path("data").path("body").path("folders");
    }

    private JsonNode folders() throws Exception {
        JsonNode res = JsonMappers.DEFAULT.readTree(whenSuccess("ReadResources", get.execute(state, "ReadResources",
                Map.of("area", "users", "view", "folders"))));
        return res.path("data").path("body").path("folders");
    }

    private JsonNode press(String op, String id, Map<String, Object> values, boolean pressed) throws Exception {
        state.setConfirmCardApply(pressed);
        Map<String, Object> args = new LinkedHashMap<>(Map.of("area", "users", "op", op, "confirm", true));
        if (id != null) {
            args.put("id", id);
        }
        if (values != null) {
            args.put("values", values);
        }
        return JsonMappers.DEFAULT.readTree(whenSuccess("EditResources", edit.execute(state, "EditResources", args)));
    }

    private static void signIn(QuviRole role) {
        QuviUserDetails details = new QuviUserDetails(UserFixtures.createUser(ME), EnumSet.of(role));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }
}
