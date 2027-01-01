package com.daquv.quviagent.apps;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.daquv.quviagent.contract.AppsApi;
import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.runtime.tool.apps.ListAppReportVersionsTool;
import com.daquv.quviagent.runtime.tool.apps.LoadAppReportVersionTool;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.workspace.CanvasPages;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — every save that changes a person's app keeps the definition it replaced as a Report Version, so its owner can
 * go back: a save that changes nothing keeps nothing new, an app that had no Report Version (saved before they were kept, or
 * copied) keeps the state it had before its first overwrite, each app keeps the newest number the deployment sets (20 unless
 * set) and drops the oldest, and an operator's save in the owner's seat is kept apart from the owner's. Only the owner and the
 * operators who may change the app read them. Loading one is not a save: it opens that definition as a draft in the Canvas
 * and the app stays as it is until the draft is saved, which keeps the definition that save replaces. Deleting the app deletes
 * its Report Versions; a copy carries none.
 *
 * Rule: QAP-C6
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestPeople.Identity.class)
class AppReportVersionsTest {

    private static final String PREFIX = "Bearer https://idp.example/realm|";
    private static final String APP = "notes";

    @TempDir
    Path root;

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private AppSaves saves;
    @Autowired
    private AppStore store;
    @Autowired
    private AppUploads uploads;
    @Autowired
    private AppSharing sharing;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM quring_app_report_version");
        jdbc.update("DELETE FROM quring_app_share_target");
        jdbc.update("DELETE FROM quring_app");
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type = 'app_bundle'");
        jdbc.update("DELETE FROM quring_app_bundle");
        jdbc.update("DELETE FROM quring_audit_log");
        TestPermissions.clear(jdbc);
        GroupRows.clear(jdbc);
        // ada 가 주인, bo 는 다른 사람, ops 와 dee 는 운영자다 — 앱은 Universe 를 모르므로 어느 Universe 의 운영자인지는 가르지 않는다.
        for (String id : List.of("ada", "bo", "ops")) {
            TestPermissions.account(jdbc, id);
            GroupRows.reach(jdbc, id, 1L);
        }
        TestPermissions.account(jdbc, "dee");
        GroupRows.reach(jdbc, "dee", 2L);
        TestPermissions.role(jdbc, "ops", "UNIVERSE_ADMIN");
        TestPermissions.role(jdbc, "dee", "UNIVERSE_ADMIN");
    }

    private static Map<String, byte[]> draft(String html) {
        Map<String, byte[]> files = new LinkedHashMap<>();
        files.put("index.html", html.getBytes(StandardCharsets.UTF_8));
        return files;
    }

    private void save(String html) {
        saves.commit(saves.plan("ada", new AppSaves.Request(APP, "Notes", null, null, null, null), draft(html)));
    }

    private String current() {
        return store.liveApp(APP).orElseThrow().bundleHash();
    }

    private List<AppSaves.ReportVersion> versions(String userId) {
        return saves.reportVersions(userId, APP).orElseThrow().versions();
    }

    private List<String> savedBy() {
        return versions("ada").stream().map(AppSaves.ReportVersion::savedBy).toList();
    }

    @Test
    void aSaveThatChangesTheDefinitionKeepsTheOneItReplaced_andASaveThatChangesNothingKeepsNothingNew() {
        save("<p>one</p>");
        String first = current();
        save("<p>two</p>");
        save("<p>two</p>");

        List<AppSaves.ReportVersion> kept = versions("ada");
        assertThat(kept).extracting(AppSaves.ReportVersion::number).containsExactly(2L, 1L);
        assertThat(kept.get(0).current()).isTrue();
        assertThat(kept.get(1).current()).isFalse();
        assertThat(saves.reportVersion("ada", APP, 1).orElseThrow().files().get("index.html")).contains("<p>one</p>");
        assertThat(jdbc.queryForObject("SELECT bundle_hash FROM quring_app_report_version WHERE version_no = 1",
                String.class)).isEqualTo(first);
        assertThat(savedBy()).containsOnly("OWNER");
    }

    @Test
    void anAppWithNoReportVersionKeepsItsStateBeforeItsFirstOverwrite() {
        // 이 기능 전에 저장된 앱 — 이력 없이 서 있다.
        AppUploads.Prepared before = uploads.prepare(APP, new AppsApi.AppInput(APP, "Notes", null, null, null, null,
                Map.of("index.html", "<p>before</p>"), null, null, null));
        store.putBundle(before.bundle());
        store.createOwned(before.manifest(), before.bundle().hash(), "ada");
        assertThat(versions("ada")).isEmpty();

        save("<p>after</p>");

        assertThat(savedBy()).containsExactly("OWNER", "UNTRACKED");
        assertThat(saves.reportVersion("ada", APP, 1).orElseThrow().files().get("index.html")).isEqualTo("<p>before</p>");
    }

    @Test
    void eachAppKeepsTheNewestTwentyAndTheOldestGoesFirst() {
        for (int i = 1; i <= 23; i++) {
            save("<p>" + i + "</p>");
        }

        AppSaves.ReportVersions read = saves.reportVersions("ada", APP).orElseThrow();
        assertThat(read.keeps()).isEqualTo(20);
        assertThat(read.versions()).hasSize(20);
        assertThat(read.versions().get(0).number()).isEqualTo(23L);
        assertThat(read.versions().get(19).number()).isEqualTo(4L);
        assertThat(saves.reportVersion("ada", APP, 3)).as("dropped").isEmpty();
        assertThat(saves.reportVersion("ada", APP, 4).orElseThrow().files().get("index.html")).contains("<p>4</p>");
    }

    @Test
    void anOperatorsSaveInTheOwnersSeatIsKeptApartFromTheOwners() throws Exception {
        save("<p>mine</p>");

        int status = mvc.perform(post("/api/apps/" + APP).contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, PREFIX + "ops")
                .content("{\"name\":\"Notes\",\"files\":{\"index.html\":\"<p>fixed by ops</p>\"}}"))
                .andReturn().getResponse().getStatus();

        assertThat(status).isEqualTo(200);
        assertThat(store.liveApp(APP).orElseThrow().ownerUserId()).isEqualTo("ada");
        assertThat(savedBy()).containsExactly("OPERATOR", "OWNER");
        assertThat(saves.reportVersion("ada", APP, 1).orElseThrow().files().get("index.html")).contains("<p>mine</p>");
    }

    @Test
    void onlyTheOwnerAndTheOperatorsWhoMayChangeTheAppReadItsReportVersions() {
        save("<p>one</p>");
        sharing.share("ada", APP, "USERS", List.of("bo"), null);

        assertThat(saves.reportVersions("ada", APP)).isPresent();
        assertThat(saves.reportVersions("ops", APP).orElseThrow().owner()).isFalse();
        assertThat(saves.reportVersions("bo", APP)).as("shared to read only").isEmpty();
        assertThat(saves.reportVersion("bo", APP, 1)).isEmpty();
        assertThat(saves.reportVersions("dee", APP).orElseThrow().owner()).as("an operator standing in another Universe").isFalse();
    }

    @Test
    void loadingAReportVersionIsNotASave_savingTheDraftMakesItCurrentAndKeepsTheOneItReplaced() throws Exception {
        save("<p>one</p>");
        String first = current();
        save("<p>two</p>");
        String second = current();
        SessionWorkspaceService workspace = SessionWorkspaceService.at(root, 1024 * 1024, 7);
        LoadAppReportVersionTool load = new LoadAppReportVersionTool(workspace, "ada", "s1", saves);

        String answer = load.execute(mock(WorkflowControl.class), "call-1", LoadAppReportVersionTool.NAME,
                Map.of("appId", APP, "version", 1));

        JsonNode data = JsonMappers.DEFAULT.readTree(answer).path("data");
        String page = data.path("page").asText();
        assertThat(page).isEqualTo("outputs/notes-version-1/index.html");
        assertThat(data.path("opened").asBoolean()).isTrue();
        assertThat(Files.readString(workspace.resolve("ada", "s1", page).orElseThrow())).contains("<p>one</p>");
        assertThat(workspace.resolve("ada", "s1", "outputs/notes-version-1/" + Bundle.MANIFEST))
                .as("the server makes the manifest at the save").isEmpty();
        assertThat(current()).as("loading changes nothing").isEqualTo(second);
        assertThat(versions("ada")).hasSize(2);

        saves.commit(saves.plan("ada", new AppSaves.Request(APP, data.path("name").asText(), null, null, null, null),
                AppSaves.asBundle("index.html", CanvasPages.draftFiles(workspace, "ada", "s1", "notes-version-1/index.html"))));

        assertThat(current()).isEqualTo(first);
        List<AppSaves.ReportVersion> kept = versions("ada");
        assertThat(kept).extracting(AppSaves.ReportVersion::number).containsExactly(3L, 2L, 1L);
        assertThat(kept.get(0).current()).isTrue();
        assertThat(jdbc.queryForObject("SELECT bundle_hash FROM quring_app_report_version WHERE version_no = 2",
                String.class)).isEqualTo(second);
    }

    @Test
    void anAppThatKeepsNoReportVersionOpensItsCurrentDefinitionAsADraftWhenNoNumberIsGiven() throws Exception {
        save("<p>copied</p>");
        jdbc.update("DELETE FROM quring_app_report_version");
        assertThat(versions("ada")).isEmpty();
        SessionWorkspaceService workspace = SessionWorkspaceService.at(root, 1024 * 1024, 7);
        String before = current();

        String answer = new LoadAppReportVersionTool(workspace, "ada", "s1", saves)
                .execute(mock(WorkflowControl.class), "call-1", LoadAppReportVersionTool.NAME, Map.of("appId", APP));

        JsonNode data = JsonMappers.DEFAULT.readTree(answer).path("data");
        assertThat(ToolResponse.isError(answer)).isFalse();
        assertThat(data.path("page").asText()).isEqualTo("outputs/notes-current/index.html");
        assertThat(data.has("version")).isFalse();
        assertThat(data.path("opened").asBoolean()).isTrue();
        assertThat(Files.readString(workspace.resolve("ada", "s1", data.path("page").asText()).orElseThrow()))
                .contains("<p>copied</p>");
        assertThat(current()).as("loading changes nothing").isEqualTo(before);
        assertThat(versions("ada")).isEmpty();
        String refused = new LoadAppReportVersionTool(workspace, "bo", "s1", saves)
                .execute(mock(WorkflowControl.class), "c", LoadAppReportVersionTool.NAME, Map.of("appId", APP));
        assertThat(ToolResponse.isError(refused)).isTrue();
    }

    @Test
    void aVersionNumberTheAppDoesNotKeepOrAnAppTheyMayNotChangeIsRefused() throws Exception {
        save("<p>one</p>");
        SessionWorkspaceService workspace = SessionWorkspaceService.at(root, 1024 * 1024, 7);
        LoadAppReportVersionTool load = new LoadAppReportVersionTool(workspace, "bo", "s1", saves);
        ListAppReportVersionsTool list = new ListAppReportVersionsTool("bo", saves);

        assertThat(ToolResponse.isError(load.execute(mock(WorkflowControl.class), "c", LoadAppReportVersionTool.NAME,
                Map.of("appId", APP, "version", 1)))).isTrue();
        assertThat(ToolResponse.isError(list.execute(mock(WorkflowControl.class), "c", ListAppReportVersionsTool.NAME,
                Map.of("appId", APP)))).isTrue();
        String missing = new LoadAppReportVersionTool(workspace, "ada", "s1", saves)
                .execute(mock(WorkflowControl.class), "c", LoadAppReportVersionTool.NAME, Map.of("appId", APP, "version", 9));
        assertThat(ToolResponse.errorMessage(missing)).contains("keeps no Report Version 9");
        JsonNode listed = JsonMappers.DEFAULT.readTree(new ListAppReportVersionsTool("ada", saves)
                .execute(mock(WorkflowControl.class), "c", ListAppReportVersionsTool.NAME, Map.of("appId", APP)));
        assertThat(listed.path("data").path("versions").get(0).path("savedBy").asText()).isEqualTo("OWNER");
    }

    @Test
    void deletingTheAppDeletesItsReportVersions_andACopyCarriesNone() {
        save("<p>one</p>");
        save("<p>two</p>");

        AppStore.View copy = sharing.copy("ops", APP);
        assertThat(saves.reportVersions("ops", copy.id()).orElseThrow().versions()).isEmpty();

        store.delete(APP);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_app_report_version WHERE app_id = ?",
                Integer.class, APP)).isZero();
    }
}
