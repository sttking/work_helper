package com.daquv.quviagent.pccall;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.contract.PcCallApi;
import com.daquv.quviagent.issuer.IssuerSettings;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.llmsetting.LlmRegistry;
import com.daquv.quviagent.mcp.McpCallResult;
import com.daquv.quviagent.nativeapp.NativeLinks;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.settings.OrchestratorAdapterSettingsService;
import com.daquv.quviagent.settings.PcFileSettings;
import com.daquv.quviagent.settings.PcThing;
import com.daquv.quviagent.store.PersonsWords;
import com.daquv.quviagent.store.SessionOwners;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.InEnglish;
import com.daquv.quviagent.words.Words;
import com.daquv.quviagent.workspace.SessionWorkspaceService;

/**
 * boundary — a conversation looks with a camera of its own person's PC through their app: what was asked reaches the app as it was
 * said, one picture comes back, the model sees it and the workspace keeps it, and no other copy stays. It is there without the
 * switch of the PC's files and goes with a switch of its own. An app that cannot is told of at once. A camera withdrawn in the
 * conversation gives no picture, whether or not the app has heard, and the Audit Log tells the grant and never the camera's name.
 *
 * Rule: PCU-I1, PCU-I3, PCU-I11, PCU-C1, PCU-C2, PCU-C3, BND-A3
 */
@SpringBootTest
@ExtendWith(InEnglish.class)
class PcCameraTest {

    private static final Set<String> APP = Set.of("pc-camera");
    private static final String GRANT = "camera-0123456789ab";
    private static final byte[] JPEG = {(byte) 0xff, (byte) 0xd8, (byte) 0xff, (byte) 0xe0, 1, 2, 3};

    @Autowired
    private PcCalls calls;
    @Autowired
    private ObjectProvider<PcCalls> provider;
    @Autowired
    private QuringPcCallRepository records;
    @Autowired
    private PcFileSettings settings;
    @Autowired
    private SessionOwners owners;
    @Autowired
    private SessionStore sessions;
    @Autowired
    private IssuerSettings issuer;
    @Autowired
    private LlmRegistry models;
    @Autowired
    private OrchestratorAdapterSettingsService orchestrators;
    @Autowired
    private PersonsWords words;
    @Autowired
    private PcGrantCopies grants;
    @Autowired
    private JdbcTemplate jdbc;
    @TempDir
    private Path dir;

    private final NativeLinks links = mock(NativeLinks.class);
    private final List<McpCallResult.Image> shown = new ArrayList<>();
    private SessionWorkspaceService files;
    private String ada;

    @BeforeEach
    void setUp() {
        clear();
        ada = "pcu-ada-" + System.nanoTime();
        Timestamp at = Timestamp.valueOf(LocalDateTime.of(2026, 12, 31, 0, 0));
        jdbc.update("INSERT INTO quring_session (session_id, user_id, session_status, orchestrator_adapter, orchestrator_session_id, "
                + "session_start, updated_at) VALUES ('pcu-1', ?, 'active', 'nativeloop', 'pcu-1', ?, ?)", ada, at, at);
        when(links.isReachable(ada)).thenReturn(true);
        files = SessionWorkspaceService.at(dir, 100, 7);
    }

    @AfterEach
    void clear() {
        jdbc.update("DELETE FROM quring_pc_call WHERE session_id LIKE 'pcu-%'");
        jdbc.update("DELETE FROM quring_session WHERE session_id LIKE 'pcu-%'");
        jdbc.update("DELETE FROM quring_audit_log WHERE session_id LIKE 'pcu-%'");
        jdbc.update("DELETE FROM quring_deployment_setting WHERE setting_key LIKE 'pcFiles.%' OR setting_key LIKE 'pcUse.%'");
        jdbc.update("DELETE FROM quring_pc_grant");
    }

    private PcFileTools.Turn turn() {
        return new PcFileTools(provider, records, links, settings, owners, sessions, issuer, models, orchestrators, words)
                .turn(ada, "pcu-1", files, ZoneId.of("Asia/Seoul"), name -> false, (control, id, tool, image) -> shown.add(image));
    }

    private CompletableFuture<String> call(PcFileTools.Turn turn, Map<String, Object> arguments) {
        WorkflowControl control = new WorkflowControl("w1", event -> { });
        return CompletableFuture.supplyAsync(() -> {
            try {
                return turn.handlers().stream().filter(h -> h.canHandle("UsePcCamera")).findFirst().orElseThrow()
                        .execute(control, "t1", "UsePcCamera", arguments);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
    }

    private PcCallApi.Pending takenUp(CompletableFuture<String> running) throws Exception {
        return takenUp(running, APP, 200);
    }

    private PcCallApi.Pending takenUp(CompletableFuture<String> running, Set<String> caps, int times) throws Exception {
        for (int i = 0; i < times && !running.isDone(); i++) {
            List<PcCallApi.Pending> waiting = calls.pending(ada, caps);
            if (!waiting.isEmpty()) {
                calls.decision(waiting.get(0).id(), ada, true, "laptop", null, false, false, false, List.of(GRANT));
                return waiting.get(0);
            }
            Thread.sleep(50);
        }
        throw new AssertionError("no call reached the app: " + (running.isDone() ? running.get() : ""));
    }

    private void answers(String id, byte[] picture) {
        answers(id, picture, "");
    }

    private void answers(String id, byte[] picture, String more) {
        String said = "{\"camera\":\"Meeting Cam\",\"grant\":\"" + GRANT + "\",\"width\":1920,\"height\":1080,\"points\":{\"pan\":{\"at\":-30,"
                + "\"min\":-170,\"max\":170}},\"cannot\":[\"zoom\"],\"atEnd\":[]" + more + "}";
        assertThat(calls.result(id, ada, new PcCallApi.Result(true, 0, said, null, null, null, null,
                picture == null ? null : Base64.getEncoder().encodeToString(picture))).orElseThrow().ok()).isTrue();
    }

    private static String ended(CompletableFuture<String> running) throws Exception {
        return running.get(20, TimeUnit.SECONDS);
    }

    @Test
    void aTurnedPictureIsSeenByTheModelAndKeptInTheWorkspaceAlone() throws Exception {
        calls.pending(ada, APP);
        CompletableFuture<String> running = call(turn(), Map.of("op", "photo", "why", "회의실을 보려고", "pan", -30, "zoom", 50));
        PcCallApi.Pending asked = takenUp(running);
        assertThat(asked.tool()).isEqualTo("pc_camera_photo");
        assertThat(asked.domain()).isEmpty();
        assertThat(asked.args().path("pan").asDouble()).isEqualTo(-30);
        assertThat(asked.args().path("zoom").asDouble()).isEqualTo(50);
        assertThat(asked.args().has("tilt")).isFalse();
        assertThat(asked.args().path("camera").isNull()).isTrue();
        assertThat(asked.args().path("policy").path("grant").path("standingAllowed").asBoolean()).isTrue();
        answers(asked.id(), JPEG);

        String told = ended(running);
        assertThat(told).contains("\"attached\"").contains("Meeting Cam").contains("\"at\":-30").contains("\"cannot\":[\"zoom\"]")
                .contains("outside data").doesNotContain(Base64.getEncoder().encodeToString(JPEG));
        assertThat(shown).singleElement().satisfies(image -> assertThat(image.data()).isEqualTo(JPEG));
        String kept = JsonMappers.DEFAULT.readTree(told).findValue("file").asText();
        assertThat(kept).startsWith("camera-").endsWith(".jpg");
        assertThat(Files.readAllBytes(files.resolve(ada, "pcu-1", kept).orElseThrow())).isEqualTo(JPEG);
        assertThat(calls.readFile(asked.id())).as("no copy stays outside the workspace").isEmpty();
        assertThat(jdbc.queryForList("SELECT target || '|' || reason || '|' || COALESCE(basis, '') FROM quring_audit_log WHERE session_id = 'pcu-1'",
                String.class)).contains("pc-call:pc_camera_photo:laptop|approved:" + GRANT + "|allowance",
                "pc-call:pc_camera_photo:laptop|done:photo:" + GRANT + "|").noneMatch(line -> line.contains("Meeting"));
    }

    @Test
    void aCameraWithOnlyAMotorIsToldByTheTimeItRanAndNotByAnAngle() throws Exception {
        calls.pending(ada, APP);
        PcFileTools.Turn turn = turn();
        CompletableFuture<String> running = call(turn, Map.of("op", "photo", "why", "보려고", "pan", -30));
        answers(takenUp(running).id(), JPEG, ",\"motor\":{\"turnedFor\":{\"pan\":{\"way\":\"left\",\"seconds\":0.8}},\"failed\":null,"
                + "\"notStopped\":false,\"changed\":true}");
        assertThat(ended(running)).contains("\"seconds\":0.8").contains("not degrees").doesNotContain("same as before").doesNotContain("order to stop");

        running = call(turn, Map.of("op", "photo", "why", "보려고", "pan", -30));
        answers(takenUp(running).id(), JPEG, ",\"motor\":{\"turnedFor\":{},\"failed\":\"which\",\"notStopped\":true,\"changed\":false}");
        assertThat(ended(running)).doesNotContain("same as before").contains("two cameras").contains("order to stop");

        running = call(turn, Map.of("op", "photo", "why", "보려고", "pan", 360));
        answers(takenUp(running).id(), JPEG, ",\"motor\":{\"turnedFor\":{\"pan\":{\"way\":\"right\",\"seconds\":9}},\"failed\":null,"
                + "\"notStopped\":false,\"changed\":false}");
        assertThat(ended(running)).contains("probably at its end");

        running = call(turn, Map.of("op", "photo", "why", "보려고", "pan", -30));
        answers(takenUp(running).id(), JPEG);
        assertThat(ended(running)).doesNotContain("motor");
    }

    @Test
    void whatIsNoPictureIsNotTakenIn() throws Exception {
        calls.pending(ada, APP);
        PcFileTools.Turn turn = turn();
        for (byte[] sent : new byte[][] {null, "<html>".getBytes(StandardCharsets.UTF_8)}) {
            CompletableFuture<String> running = call(turn, Map.of("op", "photo", "why", "보려고"));
            PcCallApi.Pending asked = takenUp(running);
            answers(asked.id(), sent);
            assertThat(ended(running)).contains("FILE_READ_ERROR");
            assertThat(calls.readFile(asked.id())).isEmpty();
        }
        assertThat(shown).isEmpty();
    }

    @Test
    void aCameraWithdrawnInTheConversationGivesNoPictureThoughTheAppHasNotHeard() throws Exception {
        calls.pending(ada, APP);
        calls.grantChanged(ada, new PcCallApi.GrantChanged("grant", GRANT, "standing", false, null, null, "laptop"));
        assertThat(grants.of(ada, true)).singleElement().satisfies(a -> assertThat(a.toString()).contains("camera").contains("in every conversation"));
        CompletableFuture<String> running = call(turn(), Map.of("op", "photo", "why", "보려고"));
        PcCallApi.Pending asked = takenUp(running);
        assertThat(grants.withdraw(ada, ada, GRANT)).isTrue();
        answers(asked.id(), JPEG, ",\"motor\":{\"turnedFor\":{},\"failed\":null,\"notStopped\":true,\"changed\":false}");
        assertThat(ended(running)).contains("FILE_READ_ERROR").as("a camera that turns on is told of without its picture")
                .contains(Words.say("call.cameraNotStopped"));
        assertThat(shown).isEmpty();
        assertThat(calls.withdrawnGrants(ada)).contains(GRANT);
    }

    @Test
    void aCameraWithdrawnBeforeTheCallIsTakenUpIsNotTurnedOn() throws Exception {
        calls.pending(ada, APP);
        calls.grantChanged(ada, new PcCallApi.GrantChanged("grant", GRANT, "standing", false, null, null, "laptop"));
        assertThat(grants.withdraw(ada, ada, GRANT)).isTrue();
        CompletableFuture<String> running = call(turn(), Map.of("op", "photo", "why", "보려고"));
        takenUp(running);
        assertThat(ended(running)).contains("PRECONDITION_NOT_MET").contains("nothing was done");
    }

    @Test
    void theCameraIsThereUntilTheDeploymentClosesItAndAnAppThatCannotIsToldOf() throws Exception {
        calls.pending(ada, Set.of("pc-block"));
        PcFileTools.Turn turn = turn();
        assertThat(turn.reads()).as("the switch of the PC's files stays off").isFalse();
        assertThat(turn.definitions()).extracting(ToolDefinition::getName).contains("UsePcCamera").doesNotContain("ReadPcFiles");
        assertThat(ended(call(turn, Map.of("op", "photo", "why", "보려고")))).contains("PRECONDITION_NOT_MET").contains("update the Windows app");

        settings.change("root", new PcFileSettings.Patch(null, null, null, null, null, null, null, null, null, null, Map.of(PcThing.CAMERA, false)));
        assertThat(turn().definitions()).extracting(ToolDefinition::getName).doesNotContain("UsePcCamera");
    }

    @Test
    void whatCannotBeMeantIsRefusedBeforeThePcIsAsked() throws Exception {
        calls.pending(ada, APP);
        PcFileTools.Turn turn = turn();
        assertThat(ended(call(turn, Map.of("op", "photo")))).contains("INVALID_ARGUMENT");
        assertThat(ended(call(turn, Map.of("op", "photo", "why", "보려고", "zoom", 101)))).contains("INVALID_ARGUMENT");
        assertThat(ended(call(turn, Map.of("op", "record")))).contains("INVALID_ARGUMENT");
        assertThat(calls.pending(ada, APP)).isEmpty();
    }

    @Test
    void withoutANameTheCamerasOfEveryPcEnd() throws Exception {
        calls.pending(ada, APP);
        calls.grantChanged(ada, new PcCallApi.GrantChanged("grant", GRANT, "standing", false, null, null, "desktop"));
        CompletableFuture<String> running = call(turn(), Map.of("op", "withdraw"));
        said(takenUp(running).id(), 0);
        assertThat(ended(running)).contains("\"withdrawn\":1");
        assertThat(calls.withdrawnGrants(ada)).containsExactly(GRANT);
    }

    @Test
    void aNamedCameraIsAskedOfEachPcThatHoldsOneAndThePcNotReachedIsTold() throws Exception {
        Set<String> laptop = Set.of("pc-camera", PcShellTool.deviceCapability("laptop"));
        calls.pending(ada, laptop);
        calls.grantChanged(ada, new PcCallApi.GrantChanged("grant", GRANT, "standing", false, null, null, "laptop"));
        calls.grantChanged(ada, new PcCallApi.GrantChanged("grant", "camera-aaaaaaaaaaaa", "standing", false, null, null, "desktop"));
        CompletableFuture<String> running = call(turn(), Map.of("op", "withdraw", "camera", "Meeting"));
        assertThatThrownBy(() -> takenUp(running, APP, 10)).as("not taken by a PC that is not named").hasMessageContaining("no call");
        PcCallApi.Pending asked = takenUp(running, laptop, 200);
        assertThat(asked.args().path("name").asText()).isEqualTo("Meeting");
        said(asked.id(), 1);
        assertThat(ended(running)).contains("\"withdrawn\":1").contains("\"notReached\":[\"desktop\"]");
        assertThat(calls.withdrawnGrants(ada)).as("the server does not know which camera a grant is for").isEmpty();
    }

    private void said(String id, int withdrawn) {
        assertThat(calls.result(id, ada, new PcCallApi.Result(true, 0, "{\"withdrawn\":" + withdrawn + "}", null, null)).orElseThrow().ok()).isTrue();
    }
}
