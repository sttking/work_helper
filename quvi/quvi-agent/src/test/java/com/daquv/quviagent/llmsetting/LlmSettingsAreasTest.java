package com.daquv.quviagent.llmsetting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.account.PasswordHasher;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.areas.AreaTools;
import com.daquv.quviagent.areas.EditAreasTool;
import com.daquv.quviagent.areas.SettingArea;
import com.daquv.quviagent.areas.SettingAreas;
import com.daquv.quviagent.areas.SettingBundle;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.Decision;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.remotedir.SealedAccounts;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.settings.DictationModelSetting;
import com.daquv.quviagent.settings.VoiceModelSetting;
import com.daquv.quviagent.settings.VoiceNameSetting;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.InEnglish;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — the LLM settings the Settings screen holds are changed in conversation through the same service, by a System
 * Admin only, behind a card they press: a provider's key is typed into the card and stored sealed, and it is in no tool
 * result, conversation entry, Audit Log line or later read; the change is recorded as the screen records it.
 *
 * Rule: AGH-I35 · LLM-I18
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example"})
@ExtendWith(InEnglish.class)
class LlmSettingsAreasTest {

    private static final String PW = "pw-llm-areas-9c1d44";
    private static final String KEY = "sk-live-1a2B3c4D5e6F7g8H9i0J";

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordHasher hasher;
    @Autowired
    private LlmRegistry registry;
    @Autowired
    private AreaTools areaTools;
    @Autowired
    private DictationModelSetting dictation;
    @Autowired
    private VoiceModelSetting voice;
    @Autowired
    private VoiceNameSetting voiceName;
    @Autowired
    private List<SettingArea> areas;

    private Relay relay;
    private WorkflowControl control;
    private final List<OrchestratorEvent> events = new CopyOnWriteArrayList<>();

    @BeforeEach
    void seed() {
        for (String t : List.of("quvi_user", "quvi_user_role", "quvi_custom_role", "quvi_custom_role_member",
                "quvi_user_second_factor", "quvi_user_recovery_code", "quvi_login_session", "quring_audit_log",
                "quring_deployment_setting", "quring_llm_model", "quring_llm_provider")) {
            jdbc.update("DELETE FROM " + t);
        }
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type = 'llmProvider'");
        registry.forget();
        user("root", "SYSTEM_ADMIN", 1);
        user("acc", "ACCESS_ADMIN", 2);
        relay = new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), e -> { });
        events.clear();
        control = new WorkflowControl("workflow-1", events::add);
    }

    private void user(String id, String role, long roleId) {
        jdbc.update("INSERT INTO quvi_user (user_id, user_pwd, user_nm, universe_id, must_change_password,"
                + " link_entry_allowed, ui_probe_allowed) VALUES (?, ?, ?, NULL, 0, 0, 0)", id, hasher.hash(PW), id);
        jdbc.update("INSERT INTO quvi_user_role (user_role_id, user_id, role_cd, source_cd, granted_by,"
                + " granted_at) VALUES (?, ?, ?, 'DIRECT', 'root', CURRENT_TIMESTAMP)", roleId, id, role);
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

    private Entry.Confirmation awaitCard(CompletableFuture<String> running) throws Exception {
        for (int i = 0; i < 500; i++) {
            for (OrchestratorEvent e : events) {
                if (e instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.Confirmation c) {
                    return c;
                }
            }
            Thread.sleep(10);
        }
        throw new AssertionError("no confirmation card was put up; the call said: " + (running.isDone() ? running.get() : "(running)"));
    }

    private JsonNode json(String text) throws Exception {
        return JsonMappers.DEFAULT.readTree(text);
    }

    @Test
    void onlyASystemAdminOpensTheLlmAreasAndAnotherPersonIsRefusedWithNoCard() throws Exception {
        assertThat(areaTools.offered("root")).contains(SettingBundle.SETTINGS);
        assertThat(json(tool("acc", "ReadSettings").execute(control, "c", "ReadSettings", args())).path("data")
                .path("areas").toString()).doesNotContain("llm-providers");

        String refused = tool("root", "EditSettings").execute(control, "c", "EditSettings", args());
        assertThat(json(refused).path("error").path("code").asText()).isEqualTo("MISSING_ARGUMENT");

        ToolGate gate = relay.gate("acc", "conv-1", McpClient.none());
        var edit = new EditAreasTool(SettingBundle.SETTINGS, new SettingAreas(areas), "acc", gate);
        JsonNode result = json(edit.execute(control, "c", "EditSettings", args("area", "llm-providers", "op", "add",
                "values", args("name", "Cloud", "modelType", "vllm"))));
        assertThat(result.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        assertThat(events).isEmpty();
        assertThat(registry.current().providers()).isEmpty();
    }

    @Test
    void aProviderIsAddedWithAKeyTypedIntoTheCardAndTheKeyIsNowhereElse() throws Exception {
        ToolHandler edit = tool("root", "EditSettings");
        CompletableFuture<String> running = CompletableFuture.supplyAsync(() -> {
            try {
                return edit.execute(control, "call-1", "EditSettings", args("area", "llm-providers", "op", "add",
                        "values", args("name", "Cloud", "modelType", "vllm", "url", "http://127.0.0.1:9",
                                "apiKey", Map.of("secret", true))));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        Entry.Confirmation card = awaitCard(running);

        assertThat(card.secretFields()).containsExactly("apiKey");
        assertThat(card.changes()).extracting(Entry.Confirmation.Change::target).contains("name", "modelType", "credentials");
        assertThat(registry.current().providers()).as("nothing before the press").isEmpty();

        assertThat(relay.decide(card.id(), Decision.APPROVE, "root", new CardSecrets(Map.of("apiKey", KEY)))
                .accepted()).isTrue();
        String result = running.get(10, TimeUnit.SECONDS);

        assertThat(json(result).path("success").asBoolean()).isTrue();
        assertThat(registry.current().providers()).hasSize(1);
        assertThat(registry.current().providers().get(0).credentials()).containsEntry("api_key", KEY);

        String read = tool("root", "ReadSettings").execute(control, "c", "ReadSettings",
                args("area", "llm-providers"));
        assertThat(json(read).path("data").path("value").get(0).path("credentials").path("stored").asBoolean()).isTrue();
        assertThat(result).doesNotContain(KEY);
        assertThat(read).doesNotContain(KEY);
        assertThat(events.toString()).doesNotContain(KEY);
        assertThat(String.join("\n", jdbc.queryForList("SELECT target || ' ' || reason FROM quring_audit_log",
                String.class))).doesNotContain(KEY).contains("setting:llm-provider:");
    }

    // The encrypted text names the field only, and the key goes to whatever address the provider has.
    @Test
    void anEncryptedKeyIsTakenOnlyForTheAddressTheProviderAlreadyHas() throws Exception {
        String id = "0".repeat(20);
        SealedAccounts sealed = mock(SealedAccounts.class);
        for (String field : List.of("apiKey", "credentials")) {
            when(sealed.openValue("conv-1", "root", id, "llm-providers", field)).thenReturn(Optional.of(
                    new SealedAccounts.OpenedValue("c-1", "box-1", "print-key", KEY)));
        }
        String providerId = registry.createProvider("root", new LlmRegistry.ProviderDraft("Cloud", "vllm", "http://127.0.0.1:9"),
                LlmRegistry.CredentialsChange.KEEP);
        EditAreasTool edit = new EditAreasTool(SettingBundle.SETTINGS, new SettingAreas(areas, sealed), "root",
                relay.gate("root", "conv-1", McpClient.none()));

        for (String field : List.of("apiKey", "credentials")) {
            for (Map<String, Object> call : List.of(
                    args("area", "llm-providers", "op", "add", "values", args("name", "Other", "modelType", "vllm",
                            "url", "http://127.0.0.1:10", field, Map.of("sealed", id))),
                    args("area", "llm-providers", "op", "update", "id", providerId, "values", args("url", "http://127.0.0.1:10",
                            field, Map.of("sealed", id))))) {
                String refused = edit.execute(control, "c", "EditSettings", call);
                assertThat(json(refused).path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
                assertThat(refused).contains("names no address").doesNotContain(KEY);
            }
        }
        assertThat(events).isEmpty();
        assertThat(registry.current().providers()).singleElement().satisfies(p -> assertThat(p.credentials()).isNullOrEmpty());

        CompletableFuture<String> running = CompletableFuture.supplyAsync(() -> edit.execute(control, "call-1", "EditSettings",
                args("area", "llm-providers", "op", "update", "id", providerId, "values", args("url", "http://127.0.0.1:9",
                        "apiKey", Map.of("sealed", id)))));
        relay.decide(awaitCard(running).id(), Decision.APPROVE, "root");

        assertThat(json(running.get(10, TimeUnit.SECONDS)).path("success").asBoolean()).isTrue();
        assertThat(registry.current().providers().get(0).credentials()).containsEntry("api_key", KEY);
    }

    @Test
    void theDefaultModelAndTheCallPolicyChangeThroughTheSameServiceTheScreenUses() throws Exception {
        String providerId = registry.createProvider("root", new LlmRegistry.ProviderDraft("Cloud", "vllm", null),
                LlmRegistry.CredentialsChange.KEEP);
        String modelId = registry.createModel("root", new LlmRegistry.ModelDraft(providerId, "Fast", "fast-1", null, null));

        ToolHandler edit = tool("root", "EditSettings");
        CompletableFuture<String> running = CompletableFuture.supplyAsync(() -> {
            try {
                return edit.execute(control, "call-1", "EditSettings", args("area", "llm-call-policy", "op", "set",
                        "values", args("maxConcurrentCalls", 7)));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        Entry.Confirmation card = awaitCard(running);
        assertThat(card.changes()).extracting(Entry.Confirmation.Change::target).contains("maxConcurrentCalls");
        relay.decide(card.id(), Decision.APPROVE, "root");

        assertThat(json(running.get(10, TimeUnit.SECONDS)).path("success").asBoolean()).isTrue();
        assertThat(json(tool("root", "ReadSettings").execute(control, "c", "ReadSettings",
                args("area", "llm-call-policy"))).path("data").path("value").path("maxConcurrentCalls").asInt()).isEqualTo(7);
        assertThat(jdbc.queryForList("SELECT target || ' ' || reason FROM quring_audit_log WHERE verb = 'SETTING_CHANGED'",
                String.class)).contains("setting:llm-call-policy saved");
        assertThat(modelId).isNotBlank();
        assertThat(dictation.get()).isEmpty();
    }

    @Test
    void theVoiceModelIsOffUntilNamedAndIsNamedThroughAConfirmedEdit() throws Exception {
        assertThat(json(tool("root", "ReadSettings").execute(control, "c", "ReadSettings", args("area", "llm-defaults")))
                .path("data").path("value").path("voiceModel").asText("missing")).isEmpty();

        ToolHandler edit = tool("root", "EditSettings");
        CompletableFuture<String> running = CompletableFuture.supplyAsync(() -> {
            try {
                return edit.execute(control, "call-1", "EditSettings", args("area", "llm-defaults", "op", "set",
                        "values", args("voiceModel", "live-1")));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        Entry.Confirmation card = awaitCard(running);
        assertThat(card.changes()).extracting(Entry.Confirmation.Change::target).containsExactly("voiceModel");
        relay.decide(card.id(), Decision.APPROVE, "root");

        assertThat(json(running.get(10, TimeUnit.SECONDS)).path("data").toString()).contains("live-1");
        assertThat(voice.get()).isEqualTo("live-1");
        assertThat(voiceName.get()).as("nobody chose one, and one is named all the same").isEqualTo(VoiceNameSetting.DEFAULT);
        assertThat(dictation.get()).as("its own setting").isEmpty();
        assertThat(jdbc.queryForList("SELECT target || ' ' || reason FROM quring_audit_log WHERE verb = 'SETTING_CHANGED'",
                String.class)).contains("setting:llm-voice-model live-1");
    }

    @Test
    void theVoiceIsNamedThroughAConfirmedEditAndABlankOneGoesBackToTheDefault() throws Exception {
        ToolHandler edit = tool("root", "EditSettings");
        for (String name : List.of("Voice-2", "")) {
            CompletableFuture<String> running = CompletableFuture.supplyAsync(() -> {
                try {
                    return edit.execute(control, "call-" + name, "EditSettings", args("area", "llm-defaults", "op", "set",
                            "values", args("voiceName", name)));
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });
            Entry.Confirmation card = awaitCard(running);
            assertThat(card.changes()).extracting(Entry.Confirmation.Change::target).containsExactly("voiceName");
            relay.decide(card.id(), Decision.APPROVE, "root");
            assertThat(json(running.get(10, TimeUnit.SECONDS)).at("/data/value/voiceName").asText(voiceName.get()))
                    .isEqualTo(name.isEmpty() ? VoiceNameSetting.DEFAULT : name);
            assertThat(voiceName.get()).isEqualTo(name.isEmpty() ? VoiceNameSetting.DEFAULT : name);
            events.clear();
        }
    }

    @Test
    void theVoiceModelIsPutOnARegisteredProviderThroughAConfirmedEditAndOnNoOther() throws Exception {
        String providerId = registry.createProvider("root", new LlmRegistry.ProviderDraft("Voices", "gemini", null),
                LlmRegistry.CredentialsChange.KEEP);
        ToolHandler edit = tool("root", "EditSettings");
        assertThat(edit.execute(control, "call-0", "EditSettings", args("area", "llm-defaults", "op", "test",
                "values", args("voiceProviderId", "nobody", "voiceModel", "live-1")))).contains("no such provider");

        CompletableFuture<String> running = CompletableFuture.supplyAsync(() -> {
            try {
                return edit.execute(control, "call-1", "EditSettings", args("area", "llm-defaults", "op", "set",
                        "values", args("voiceProviderId", providerId)));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        Entry.Confirmation card = awaitCard(running);
        assertThat(card.changes()).extracting(Entry.Confirmation.Change::target).containsExactly("voice model's provider");
        relay.decide(card.id(), Decision.APPROVE, "root");
        running.get(10, TimeUnit.SECONDS);
        assertThat(json(tool("root", "ReadSettings").execute(control, "c", "ReadSettings", args("area", "llm-defaults")))
                .at("/data/value/voiceProviderId").asText()).isEqualTo(providerId);
    }

    @Test
    void theLoopTuningChangesThroughTheSameServiceTheScreenUsesAndAnEmptiedCellFallsBackToTheDefault() throws Exception {
        ToolHandler edit = tool("root", "EditSettings");
        CompletableFuture<String> running = CompletableFuture.supplyAsync(() -> {
            try {
                return edit.execute(control, "call-1", "EditSettings", args("area", "llm-loop-tuning", "op", "set",
                        "values", args("maxIterations", 40, "compactRatio", 0.6, "maxOverflowRecoveries", 2)));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        Entry.Confirmation card = awaitCard(running);
        assertThat(card.changes()).extracting(Entry.Confirmation.Change::target)
                .containsExactlyInAnyOrder("maxIterations", "compactRatio", "maxOverflowRecoveries");
        relay.decide(card.id(), Decision.APPROVE, "root");

        assertThat(json(running.get(10, TimeUnit.SECONDS)).path("success").asBoolean()).isTrue();
        JsonNode value = json(tool("root", "ReadSettings").execute(control, "c", "ReadSettings",
                args("area", "llm-loop-tuning"))).path("data").path("value");
        assertThat(value.path("maxIterations").asInt()).isEqualTo(40);
        assertThat(value.path("compactRatio").asDouble()).isEqualTo(0.6);
        assertThat(value.path("defaults").path("maxIterations").asInt()).isZero();
        assertThat(value.path("defaults").path("maxToolCalls").asInt()).isEqualTo(200);
        assertThat(value.path("defaults").path("maxSubagents").asInt()).isEqualTo(3);
        assertThat(value.path("defaults").path("subagentSeconds").asInt()).isEqualTo(600);
        assertThat(jdbc.queryForList("SELECT target || ' ' || reason FROM quring_audit_log WHERE verb = 'SETTING_CHANGED'",
                String.class)).contains("setting:llm-loop-tuning saved");

        events.clear();
        CompletableFuture<String> emptying = CompletableFuture.supplyAsync(() -> {
            try {
                return edit.execute(control, "call-2", "EditSettings", args("area", "llm-loop-tuning", "op", "set",
                        "values", java.util.Collections.singletonMap("maxIterations", null)));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        Entry.Confirmation second = awaitCard(emptying);
        assertThat(second.changes()).extracting(Entry.Confirmation.Change::target).containsExactly("maxIterations");
        relay.decide(second.id(), Decision.APPROVE, "root");
        assertThat(json(emptying.get(10, TimeUnit.SECONDS)).path("success").asBoolean()).isTrue();
        JsonNode emptied = json(tool("root", "ReadSettings").execute(control, "c", "ReadSettings",
                args("area", "llm-loop-tuning"))).path("data").path("value");
        assertThat(emptied.has("maxIterations")).isFalse();
        assertThat(emptied.path("compactRatio").asDouble()).isEqualTo(0.6);
    }

    @Test
    void aModelsCallSettingsChangeOnACardThatListsOnlyWhatChangesAndAnEmptyValueClearsOne() throws Exception {
        String providerId = registry.createProvider("root", new LlmRegistry.ProviderDraft("Cloud", "vllm", null),
                LlmRegistry.CredentialsChange.KEEP);
        String modelId = registry.createModel("root", new LlmRegistry.ModelDraft(providerId, "Fast", "fast-1", null,
                null, new ModelCallSettings(0.5, null, 20, null, null, null, null)));

        ToolHandler edit = tool("root", "EditSettings");
        CompletableFuture<String> running = CompletableFuture.supplyAsync(() -> {
            try {
                return edit.execute(control, "call-1", "EditSettings", args("area", "llm-models", "op", "update",
                        "id", modelId, "values", args("temperature", "0.2", "topK", "", "streaming", false)));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        Entry.Confirmation card = awaitCard(running);

        assertThat(card.changes()).extracting(Entry.Confirmation.Change::target)
                .containsExactlyInAnyOrder("temperature", "topK", "streaming");
        assertThat(registry.current().models().get(0).callSettings().temperature()).as("nothing before the press")
                .isEqualTo(0.5);

        relay.decide(card.id(), Decision.APPROVE, "root");
        assertThat(json(running.get(10, TimeUnit.SECONDS)).path("success").asBoolean()).isTrue();
        assertThat(registry.current().models().get(0).callSettings())
                .isEqualTo(new ModelCallSettings(0.2, null, null, null, null, null, false));
    }
}
