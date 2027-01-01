package com.daquv.quviagent.pccall;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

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
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.contract.PcCallApi;
import com.daquv.quviagent.issuer.IssuerSettings;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.llmsetting.LlmRegistry;
import com.daquv.quviagent.nativeapp.NativeLinks;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.settings.OrchestratorAdapterSettingsService;
import com.daquv.quviagent.settings.PcFileSettings;
import com.daquv.quviagent.settings.PcThing;
import com.daquv.quviagent.store.PersonsWords;
import com.daquv.quviagent.store.SessionOwners;
import com.daquv.quviagent.store.SessionStore;

/**
 * boundary — the screen, mouse and keyboard of a PC are reached only in a turn of the person whose PC it is, through their own app, which asks that person: what
 * a call uses and why goes with it, and what the deployment closed is read anew for each. Each has a switch of its own that starts on. The picture reaches the
 * model and does not stay on the server; a permission withdrawn in a conversation brings nothing, whether or not the app has heard; and what is typed is in no
 * line of the Audit Log. Where the person stopped it the agent is told in words to go no further.
 *
 * Rule: PCU-I1, PCU-I8, PCU-I9, PCU-C1, PCU-C3, PCU-C6, BND-A3
 */
@SpringBootTest
class PcControlTest {

    private static final Set<String> APP = Set.of("pc-control");
    private static final String SCREEN = "screen-0123456789ab";
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n', 1, 2, 3};

    @Autowired
    private PcCalls calls;
    @Autowired
    private ObjectProvider<PcCalls> provider;
    @Autowired
    private QuringPcCallRepository records;
    @Autowired
    private PcFileSettings settings;
    @Autowired
    private PcGrantCopies grants;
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
    private JdbcTemplate jdbc;

    private final NativeLinks links = mock(NativeLinks.class);
    private final List<String> shown = new ArrayList<>();
    private final WorkflowControl control = new WorkflowControl("turn-1", event -> { });
    private boolean seesImages = true;
    // 사람마다 앱의 말을 기억하므로 시험마다 다른 사람이다.
    private String ada;

    @BeforeEach
    void setUp() {
        clear();
        ada = "pcc-ada-" + System.nanoTime();
        Timestamp at = Timestamp.valueOf(LocalDateTime.of(2026, 12, 31, 0, 0));
        jdbc.update("INSERT INTO quring_session (session_id, user_id, session_status, orchestrator_adapter, orchestrator_session_id, "
                + "session_start, updated_at) VALUES ('pcc-1', ?, 'active', 'nativeloop', 'pcc-1', ?, ?)", ada, at, at);
        when(links.isReachable(ada)).thenReturn(true);
    }

    @AfterEach
    void clear() {
        jdbc.update("DELETE FROM quring_pc_call WHERE session_id = 'pcc-1'");
        jdbc.update("DELETE FROM quring_session_member WHERE session_id = 'pcc-1'");
        jdbc.update("DELETE FROM quring_session WHERE session_id = 'pcc-1'");
        jdbc.update("DELETE FROM quring_audit_log WHERE session_id = 'pcc-1'");
        jdbc.update("DELETE FROM quring_deployment_setting WHERE setting_key LIKE 'pcUse.%'");
        jdbc.update("DELETE FROM quring_pc_grant");
    }

    private PcFileTools.Turn turn(String person, String... off) {
        return new PcFileTools(provider, records, links, settings, owners, sessions, issuer, models, orchestrators, words).turn(person, "pcc-1", null,
                ZoneId.of("Asia/Seoul"), Set.of(off)::contains, (at, id, tool, image) -> {
                    shown.add(tool + ":" + Base64.getEncoder().encodeToString(image.data()));
                    return seesImages;
                });
    }

    private static PcFileSettings.Patch things(Boolean clicking, Map<PcThing, Boolean> open) {
        return new PcFileSettings.Patch(null, null, null, null, null, null, null, null, null, null, open, null, null, null, clicking, null);
    }

    private static List<String> names(PcFileTools.Turn turn) {
        return turn.definitions().stream().map(ToolDefinition::getName).filter(n -> !Set.of("UsePcCamera", "UsePcShell").contains(n)).toList();
    }

    private CompletableFuture<String> call(PcFileTools.Turn turn, String tool, Map<String, Object> arguments) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return turn.handlers().stream().filter(h -> h.canHandle(tool)).findFirst().orElseThrow().execute(control, "t1", tool, arguments);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
    }

    private PcCallApi.Pending seenByTheApp() throws InterruptedException {
        for (int i = 0; i < 200; i++) {
            List<PcCallApi.Pending> waiting = calls.pending(ada, APP);
            if (!waiting.isEmpty()) {
                return waiting.get(0);
            }
            Thread.sleep(50);
        }
        throw new AssertionError("no call reached the app");
    }

    private static String ended(CompletableFuture<String> running) throws Exception {
        return running.get(20, TimeUnit.SECONDS);
    }

    private void answers(String id, String stdout, byte[] picture) {
        calls.decision(id, ada, true, "PC-1", null, false, false, false, List.of(SCREEN));
        assertThat(calls.result(id, ada, new PcCallApi.Result(true, 0, stdout, null, null, null, null,
                picture == null ? null : Base64.getEncoder().encodeToString(picture))).orElseThrow().ok()).isTrue();
    }

    @Test
    void itIsOpenUntilClosedAndOnlyInTheTurnOfThePersonWhoseConversationItIs() {
        assertThat(names(turn(ada))).containsExactly("LookAtPc", "ControlPc");
        assertThat(names(turn("bob"))).isEmpty();
        assertThat(names(turn(null))).isEmpty();
        assertThat(names(turn(ada, "ControlPc"))).containsExactly("LookAtPc");
        assertThat(names(turn(ada, "LookAtPc"))).as("what cannot be seen is not pressed").isEmpty();
        settings.change("root", things(null, Map.of(PcThing.MOUSE, false)));
        assertThat(names(turn(ada))).as("the keyboard is left").containsExactly("LookAtPc", "ControlPc");
        settings.change("root", things(null, Map.of(PcThing.KEYBOARD, false)));
        assertThat(names(turn(ada))).containsExactly("LookAtPc");
        settings.change("root", things(null, Map.of(PcThing.SCREEN, false)));
        assertThat(names(turn(ada))).isEmpty();
    }

    @Test
    void aStepGoesWithWhatTheDeploymentClosedAndItsPictureReachesTheModelAlone() throws Exception {
        calls.pending(ada, APP);
        PcFileTools.Turn turn = turn(ada);
        settings.change("root", things(false, Map.of(PcThing.MOUSE, false)));
        settings.add("root", PcFileSettings.Added.BLOCKED_WINDOW, "bank");
        assertThat(ended(call(turn, "ControlPc", Map.of("why", "w", "look", "abc", "steps", List.of(Map.of("do", "move", "x", 1, "y", 1))))))
                .as("closed after the turn began").contains("NOT_CONFIGURED").contains("the mouse");

        CompletableFuture<String> running = call(turn, "ControlPc", Map.of("why", "글을 쓰려고", "look", "abc", "steps",
                List.of(Map.of("do", "type", "text", "typed-secret-words"))));
        PcCallApi.Pending seen = seenByTheApp();
        assertThat(seen.tool()).isEqualTo("pc_act");
        assertThat(seen.auto()).isTrue();
        assertThat(seen.args().path("turn").asText()).isEqualTo("turn-1");
        assertThat(seen.args().path("things").toString()).isEqualTo("[\"screen\",\"keyboard\"]");
        assertThat(seen.args().path("why").asText()).isEqualTo("글을 쓰려고");
        assertThat(seen.args().at("/policy/grant/standingAllowed").asBoolean()).isTrue();
        assertThat(seen.args().at("/windows/clicking").asBoolean(true)).isFalse();
        assertThat(seen.args().at("/windows/places").asBoolean(false)).as("blocked folders stay off the screen until that is turned off").isTrue();
        assertThat(seen.args().at("/windows/block/0").asText()).isEqualTo("bank");
        answers(seen.id(), "{\"granted\":[{\"id\":\"" + SCREEN + "\"}],\"done\":1,\"of\":1,\"look\":\"def\",\"width\":10,\"height\":5}", PNG);

        assertThat(ended(running)).contains("\"done\":1").contains("\"look\":\"def\"").contains("attached").contains("outside data").doesNotContain(SCREEN);
        assertThat(shown).containsExactly("ControlPc:" + Base64.getEncoder().encodeToString(PNG));
        assertThat(calls.readFile(seen.id())).as("the picture does not stay").isEmpty();
        assertThat(jdbc.queryForList("SELECT * FROM quring_audit_log WHERE session_id = 'pcc-1'").toString()).contains("done:act:1:" + SCREEN)
                .doesNotContain("typed-secret-words").doesNotContain("bank");
    }

    @Test
    void anAgentThatSeesNoImagesIsToldNotToGuess() throws Exception {
        calls.pending(ada, APP);
        seesImages = false;
        CompletableFuture<String> running = call(turn(ada), "LookAtPc", Map.of("why", "보려고"));
        answers(seenByTheApp().id(), "{\"look\":\"def\",\"width\":10,\"height\":5}", PNG);
        assertThat(ended(running)).contains("do not guess where to press").doesNotContain("attached");
    }

    @Test
    void aStopIsToldInWordsAndTheAppsRefusalAsItIs() throws Exception {
        calls.pending(ada, APP);
        CompletableFuture<String> stopped = call(turn(ada), "ControlPc", Map.of("why", "w", "steps", List.of(Map.of("do", "key", "keys", "enter"))));
        answers(seenByTheApp().id(), "{\"done\":0,\"of\":1,\"why\":\"person\"}", null);
        assertThat(ended(stopped)).contains("the person used the mouse").contains("Do nothing more on the PC in this turn").doesNotContain("\"why\"");

        CompletableFuture<String> refused = call(turn(ada), "LookAtPc", Map.of("why", "보려고"));
        calls.decide(seenByTheApp().id(), ada, false, "PC-1", "turned off on this PC");
        assertThat(ended(refused)).contains("turned off on this PC").contains("PRECONDITION_NOT_MET");
    }

    @Test
    void noAppAnOldOneAndAStepThatIsNoneAreToldAtOnce() throws Exception {
        calls.pending(ada, Set.of("net", "pc-grants"));
        assertThat(ended(call(turn(ada), "LookAtPc", Map.of("why", "보려고")))).contains("Windows app only");
        calls.pending(ada, APP);
        assertThat(ended(call(turn(ada), "LookAtPc", Map.of()))).as("without its reason").contains("INVALID_ARGUMENT");
        for (Map<String, Object> wrong : List.<Map<String, Object>>of(Map.of("do", "click", "x", 1), Map.of("do", "run"), Map.of("do", "type"),
                Map.of("do", "scroll", "x", 1, "y", 1), Map.of("do", "drag", "x", 1, "y", 1, "to_x", -1, "to_y", 1))) {
            assertThat(ended(call(turn(ada), "ControlPc", Map.of("why", "w", "steps", List.of(wrong))))).contains("INVALID_ARGUMENT");
        }
        when(links.isReachable(ada)).thenReturn(false);
        assertThat(ended(call(turn(ada), "LookAtPc", Map.of("why", "보려고")))).contains("open it on their Windows PC");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_pc_call WHERE session_id = 'pcc-1'", Integer.class)).isZero();
    }

    @Test
    void aPermissionWithdrawnInAConversationBringsNothingThoughTheAppHasNotHeard() throws Exception {
        calls.pending(ada, APP);
        calls.grantChanged(ada, new PcCallApi.GrantChanged("grant", SCREEN, "standing", false, null, null, "PC-1"));
        CompletableFuture<String> running = call(turn(ada), "LookAtPc", Map.of("why", "보려고"));
        PcCallApi.Pending seen = seenByTheApp();
        calls.decision(seen.id(), ada, true, "PC-1", null, false, false, false, List.of(SCREEN));
        assertThat(grants.withdraw(ada, ada, SCREEN)).isTrue();
        calls.result(seen.id(), ada, new PcCallApi.Result(true, 0, "{\"granted\":[{\"id\":\"" + SCREEN + "\"}],\"look\":\"def\"}", null, null, null, null,
                Base64.getEncoder().encodeToString(PNG)));
        assertThat(ended(running)).contains("다시 허용해").doesNotContain("def");
        assertThat(shown).isEmpty();
        assertThat(calls.readFile(seen.id())).isEmpty();
    }

    @Test
    void aPermissionWithdrawnOnTheServerStartsNoStepThoughTheAppHasNotHeard() throws Exception {
        calls.pending(ada, APP);
        String mouse = "mouse-0123456789ab";
        for (String id : List.of(SCREEN, mouse)) {
            calls.grantChanged(ada, new PcCallApi.GrantChanged("grant", id, "standing", false, null, null, "PC-1"));
        }
        assertThat(grants.withdraw(ada, ada, mouse)).isTrue();
        CompletableFuture<String> running = call(turn(ada), "ControlPc", Map.of("why", "w", "look", "abc", "steps",
                List.of(Map.of("do", "click", "x", 1, "y", 1))));
        PcCallApi.Decided decided = calls.decision(seenByTheApp().id(), ada, true, "PC-1", null, false, false, false, List.of(SCREEN, mouse))
                .orElseThrow();
        assertThat(decided.ok()).as("one of the two it needs has ended").isFalse();
        assertThat(ended(running)).contains("PRECONDITION_NOT_MET").contains("시작하지 않았어요");

        CompletableFuture<String> look = call(turn(ada), "LookAtPc", Map.of("why", "보려고"));
        assertThat(calls.decision(seenByTheApp().id(), ada, true, "PC-1", null, false, false, false, List.of(SCREEN)).orElseThrow().ok())
                .as("what still stands goes on").isTrue();
        control.cancel();
        ended(look);
    }

    @Test
    void thePersonsWordEndsAllThree() throws Exception {
        calls.pending(ada, APP);
        CompletableFuture<String> running = call(turn(ada), "LookAtPc", Map.of("why", "그만 쓰라고 해서", "op", "withdraw"));
        for (String thing : List.of("screen", "mouse", "keyboard")) {
            PcCallApi.Pending seen = seenByTheApp();
            assertThat(seen.tool() + " " + seen.args().path("thing").asText()).isEqualTo("pc_use_withdraw " + thing);
            answers(seen.id(), "{\"withdrawn\":1}", null);
        }
        assertThat(ended(running)).contains("\"withdrawn\":3");
    }

    @Test
    void thePersonsWordEndsThoseOfEveryPcWhicheverAppAnswers() throws Exception {
        calls.pending(ada, APP);
        for (String thing : List.of("screen", "mouse", "keyboard")) {
            calls.grantChanged(ada, new PcCallApi.GrantChanged("grant", thing + "-0123456789ab", "standing", false, null, null, "PC-2"));
        }
        calls.grantChanged(ada, new PcCallApi.GrantChanged("grant", "screen-aaaaaaaaaaaa", "conversation", false, "pcc-1", null, "PC-1"));
        calls.grantChanged(ada, new PcCallApi.GrantChanged("grant", "camera-0123456789ab", "standing", false, null, null, "PC-2"));
        CompletableFuture<String> running = call(turn(ada), "LookAtPc", Map.of("why", "그만 쓰라고 해서", "op", "withdraw"));
        for (int i = 0; i < 3; i++) {
            answers(seenByTheApp().id(), "{\"withdrawn\":0}", null);
        }
        assertThat(ended(running)).contains("\"withdrawn\":4");
        assertThat(calls.withdrawnGrants(ada)).as("what each app hears; the camera was not meant").containsExactlyInAnyOrder(SCREEN,
                "mouse-0123456789ab", "keyboard-0123456789ab", "screen-aaaaaaaaaaaa");
    }

    @Test
    void thePersonsWordHoldsWhileNoAppIsLinked() throws Exception {
        calls.grantChanged(ada, new PcCallApi.GrantChanged("grant", SCREEN, "standing", false, null, null, "PC-1"));
        when(links.isReachable(ada)).thenReturn(false);
        Map<String, Object> withdraw = Map.of("why", "그만 쓰라고 해서", "op", "withdraw");
        assertThat(ended(call(turn(ada), "LookAtPc", withdraw))).contains("\"withdrawn\":1").contains("ended on the server");
        assertThat(calls.withdrawnGrants(ada)).containsExactly(SCREEN);
        assertThat(ended(call(turn(ada), "LookAtPc", withdraw))).as("nothing is left to end").contains("PRECONDITION_NOT_MET");
    }
}
