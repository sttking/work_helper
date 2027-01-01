package com.daquv.quviagent.areas.settings;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.areas.AreaTools;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.relay.Decision;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.settings.UserSettingService;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — a person changes their own preferences in conversation through the service the Settings screen writes with,
 * only their own and only after pressing the card: another person's are never touched, a value the screen refuses is
 * refused, a value set to null goes back to not chosen, and a model that is not open to them cannot be chosen.
 *
 * Rule: AGH-I35
 */
@SpringBootTest
class MyPreferencesAreaTest {

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private AreaTools areaTools;
    @Autowired
    private UserSettingService settings;

    private Relay relay;
    private WorkflowControl control;
    private final List<OrchestratorEvent> events = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM quvi_chat_user_setting");
        TestPermissions.account(jdbc, "ann");
        TestPermissions.account(jdbc, "bob");
        relay = new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), e -> { });
        events.clear();
        control = new WorkflowControl("workflow-1", events::add);
    }

    private ToolHandler tool(String person, String name) {
        ToolGate gate = relay.gate(person, "conv-1", McpClient.none());
        return areaTools.handlers(person, gate).stream().filter(h -> h.canHandle(name)).findFirst().orElseThrow();
    }

    private static Map<String, Object> args(Object... kv) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    private JsonNode set(String person, Map<String, Object> values) throws Exception {
        events.clear();
        Map<String, String> before = settings.chosen(new PersonKey("ann"));
        ToolHandler tool = tool(person, "EditSettings");
        CompletableFuture<String> running = CompletableFuture.supplyAsync(() -> {
            try {
                return tool.execute(control, "call-1", "EditSettings", args("area", "my-preferences", "op", "set",
                        "values", values));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        for (int i = 0; i < 100 && events.isEmpty() && !running.isDone(); i++) {
            Thread.sleep(20);
        }
        if (running.isDone()) {
            return JsonMappers.DEFAULT.readTree(running.get());
        }
        Entry.Confirmation card = (Entry.Confirmation) ((OrchestratorEvent.EntryStarted) events.get(0)).entry();
        assertThat(settings.chosen(new PersonKey("ann"))).as("nothing before the press").isEqualTo(before);
        relay.decide(card.id(), Decision.APPROVE, person);
        return JsonMappers.DEFAULT.readTree(running.get(10, TimeUnit.SECONDS));
    }

    @Test
    void aPersonSetsOnlyTheirOwnPreferencesAfterThePressAndNullGoesBackToNotChosen() throws Exception {
        JsonNode done = set("ann", args("theme", "dark", "language", "ko"));
        assertThat(done.path("success").asBoolean()).as(done.toString()).isTrue();
        assertThat(settings.chosen(new PersonKey("ann"))).containsEntry("theme", "dark").containsEntry("language", "ko");
        assertThat(settings.chosen(new PersonKey("bob"))).as("nobody else's").isEmpty();

        Map<String, Object> reset = new HashMap<>();
        reset.put("theme", null);
        assertThat(set("ann", reset).path("success").asBoolean()).isTrue();
        assertThat(settings.chosen(new PersonKey("ann"))).doesNotContainKey("theme").containsEntry("language", "ko");
    }

    @Test
    void hoursWithoutRingingAreSetReadAndClearedHere_andNowhereElse() throws Exception {
        assertThat(set("ann", args("quietHours", "22:00-08:00 Asia/Seoul")).at("/data/result/chosen/quietHours").asText())
                .isEqualTo("22:00-08:00 Asia/Seoul");
        assertThat(set("ann", args("quietHours", "at night")).path("success").asBoolean()).isFalse();
        assertThat(settings.chosen(new PersonKey("ann"))).containsEntry("quietHours", "22:00-08:00 Asia/Seoul");

        assertThat(set("ann", args("quietHours", null)).path("success").asBoolean()).isTrue();
        assertThat(settings.chosen(new PersonKey("ann"))).isEmpty();
    }

    @Test
    void howTheAppAtSignInIsShownIsSetReadAndClearedHere() throws Exception {
        assertThat(set("ann", args("startAppView", "fullscreen")).at("/data/result/chosen/startAppView").asText())
                .isEqualTo("fullscreen");
        assertThat(set("ann", args("startAppView", "huge")).path("success").asBoolean()).isFalse();
        assertThat(set("ann", args("startAppView", null)).path("success").asBoolean()).isTrue();
        assertThat(settings.chosen(new PersonKey("ann"))).isEmpty();
    }

    @Test
    void followUpQuestionsAreTurnedOffAndOnAgainHere_andTheAgentReadsWhatPeopleCallThem() throws Exception {
        assertThat(tool("ann", "ReadSettings").execute(control, "call-0", "ReadSettings", args("area", "my-preferences")))
                .contains("추천 질문", "이어서 물어보기");

        assertThat(set("ann", args("followUps", "off")).at("/data/result/chosen/followUps").asText()).isEqualTo("off");
        assertThat(settings.chosen(new PersonKey("bob"))).as("nobody else's").isEmpty();
        assertThat(set("ann", args("followUps", "hidden")).path("success").asBoolean()).isFalse();
        assertThat(set("ann", args("followUps", "on")).at("/data/result/chosen/followUps").asText()).isEqualTo("on");
    }

    @Test
    void theKeyThatCallsTheVoiceItsLogoAndItsMicrophoneAreSetReadAndClearedHere() throws Exception {
        for (String key : List.of("Alt+V", "Ctrl+Alt+Shift+Meta+F12", "F9", "Shift+F9", "Ctrl+F6", "off")) {
            assertThat(set("ann", args("voiceKey", key)).at("/data/result/chosen/voiceKey").asText()).isEqualTo(key);
        }
        for (String none : List.of("Space", "Shift+A", "F6", "F13", "Shift+Ctrl+A", "ctrl+a", "Ctrl+", "Ctrl+Escape", "")) {
            assertThat(set("ann", args("voiceKey", none)).path("success").asBoolean()).as(none).isFalse();
        }
        assertThat(set("ann", args("voiceLogo", "hidden")).path("success").asBoolean()).isTrue();
        assertThat(set("ann", args("voiceLogo", "small")).path("success").asBoolean()).isFalse();
        assertThat(set("ann", args("voiceWhilePresenting", "open")).path("success").asBoolean()).isTrue();
        assertThat(set("ann", args("voiceWhilePresenting", "always")).path("success").asBoolean()).isFalse();
        assertThat(settings.chosen(new PersonKey("ann"))).containsOnly(Map.entry("voiceKey", "off"),
                Map.entry("voiceLogo", "hidden"), Map.entry("voiceWhilePresenting", "open"));

        for (String key : List.of("voiceKey", "voiceLogo", "voiceWhilePresenting")) {
            assertThat(set("ann", args(key, null)).path("success").asBoolean()).isTrue();
        }
        assertThat(settings.chosen(new PersonKey("ann"))).isEmpty();
    }

    @Test
    void theWordsOfWaitingAreTurnedOffTimedAndGivenBackHere() throws Exception {
        assertThat(set("ann", args("voiceTakingOn", "silent", "voiceStillAfter", "off")).path("success").asBoolean()).isTrue();
        assertThat(settings.chosen(new PersonKey("ann"))).containsOnly(Map.entry("voiceTakingOn", "silent"),
                Map.entry("voiceStillAfter", "off"));
        // A model writes a number as a number.
        assertThat(set("ann", args("voiceStillAfter", 60, "voiceStillEvery", 60)).at("/data/result/chosen/voiceStillEvery").asText())
                .isEqualTo("60");
        for (Object none : List.of("4", "3601", "1.5", "-20", "1m", "", "on")) {
            assertThat(set("ann", args("voiceStillEvery", none)).path("success").asBoolean()).as("" + none).isFalse();
        }
        for (String edge : List.of("5", "10", "3600")) {
            assertThat(set("ann", args("voiceStillEvery", edge)).path("success").asBoolean()).as(edge).isTrue();
        }
        assertThat(set("ann", args("voiceTakingOn", "off")).path("success").asBoolean()).isFalse();
        assertThat(set("ann", args("voiceTakingOn", null, "voiceStillAfter", null, "voiceStillEvery", null))
                .path("success").asBoolean()).isTrue();
        assertThat(settings.chosen(new PersonKey("ann"))).isEmpty();
    }

    @Test
    void theVoiceIsPickedByNameAndTheAgentIsToldHowEachSounds() throws Exception {
        assertThat(set("ann", args("voiceName", "Sulafat")).at("/data/result/chosen/voiceName").asText()).isEqualTo("Sulafat");
        assertThat(set("ann", args("voiceName", "Somebody")).path("success").asBoolean()).isFalse();
        assertThat(set("ann", args("voiceTone", "calm")).at("/data/result/chosen/voiceTone").asText()).isEqualTo("calm");
        assertThat(set("ann", args("voiceTone", "sad")).path("success").asBoolean()).isFalse();
        assertThat(settings.chosen(new PersonKey("ann"))).containsEntry("voiceName", "Sulafat").containsEntry("voiceTone", "calm");
        assertThat(set("ann", args("voiceName", null, "voiceTone", null)).path("success").asBoolean()).isTrue();
        assertThat(settings.chosen(new PersonKey("ann"))).isEmpty();
        assertThat(UserSettingService.voicesInWords()).contains("Sulafat: woman, warm");
    }

    @Test
    void theDaysAwayAreSetReadAndClearedHere() throws Exception {
        assertThat(set("ann", args("away", "2027-01-04~2027-01-08 Asia/Seoul")).at("/data/result/chosen/away").asText())
                .isEqualTo("2027-01-04~2027-01-08 Asia/Seoul");
        assertThat(set("ann", args("away", "next week")).path("success").asBoolean()).isFalse();
        assertThat(set("ann", args("away", null)).path("success").asBoolean()).isTrue();
        assertThat(settings.chosen(new PersonKey("ann"))).isEmpty();
    }

    @Test
    void aValueTheScreenRefusesAndAModelNotOpenToThePersonAreRefusedWithNothingWritten() throws Exception {
        JsonNode bad = set("ann", args("theme", "neon"));
        assertThat(bad.path("success").asBoolean()).isFalse();
        JsonNode model = set("ann", args("llmModel", "not-a-model"));
        assertThat(model.path("success").asBoolean()).isFalse();
        JsonNode unknown = set("ann", args("password", "x"));
        assertThat(unknown.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(settings.chosen(new PersonKey("ann"))).isEmpty();
    }
}
