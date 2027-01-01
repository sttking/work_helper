package com.daquv.quviagent.llmsetting;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.settings.DictationModelSetting;
import com.daquv.quviagent.settings.LlmCallPolicyService;
import com.daquv.quviagent.settings.LlmDefaultModelSetting;
import com.daquv.quviagent.settings.UserSettingService;
import com.daquv.quviagent.settings.WebSearchSettings;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * invariant — the LLM settings an earlier quvi kept (a Universe's model in its active main version or in the Universe
 * settings, the models a Universe opened, a person's own model, the dictation model, web search, the key file) are
 * registered on the first start over its database: providers and models once each, the default model, the credentials
 * read from the key file once, sealed and never in a log, a person's own model as their account default only when it was
 * open to them. A second start changes nothing, a person's own registration is never touched, a missing key file leaves
 * the providers without credentials and still finishes, an unreadable one, or one whose place cannot be looked at, does
 * not finish, no other file stands in for it, and its next start puts back nothing a person switched off or cleared
 * meanwhile, and a deployment with nothing to carry starts empty.
 *
 * Rule: LLM-I27, LLM-I25, LLM-I29
 */
// 로그를 붙잡는다 — 옆 클래스가 Spring 컨텍스트를 띄우면 logback 이 다시 초기화되며 붙인 appender 가 떨어진다.
@Isolated
@SpringBootTest
class LlmImportTest {

    private static final String SECRET = "sk-live-first-start-91c3";
    private static final String HEADER_SECRET = "tenant-first-start-77d2";
    private static final String GEMINI_SECRET = "AIza-first-start-55e0";
    private static final List<String> TABLES = List.of("quring_llm_model", "quring_llm_provider",
            "quvi_chat_user_setting", "quvi_text_store", "quvi_layer_version", "quvi_user", "quvi_universe_config");

    @Autowired
    private LlmImport step;
    @Autowired
    private LlmRegistry registry;
    @Autowired
    private LlmDefaultModelSetting defaultModel;
    @Autowired
    private DictationModelSetting dictation;
    @Autowired
    private WebSearchSettings webSearch;
    @Autowired
    private LlmCallPolicyService callPolicy;
    @Autowired
    private UserSettingService userSettings;
    @Autowired
    private LlmModels models;
    @Autowired
    private JdbcTemplate jdbc;

    @TempDir
    Path dir;

    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private Logger importLogger;

    @BeforeEach
    void anEarlierDeployment() throws IOException {
        clear();
        registry.forget();

        // 셋이 Universe 1(version 설정의 모델) 을 골랐고 하나가 Universe 2(칸의 모델) 를 골랐다.
        universe(0L, null, null, null, Map.of("key", dir.resolve("quvi_llm_key.json").toString(), "window", 128000));
        universe(1L, null, null, null, null);
        version(1L, "{\"llmModelType\":\"gpt\",\"llmModelName\":\"gpt-5\",\"llmMaxTokens\":4096,"
                + "\"llmTemperature\":0.3,\"llmTopP\":0.9,\"llmVerbosity\":\"loud\"}");
        universe(2L, "vllm", "https://llm.internal.example/v1/", "qwen3", null);
        jdbc.update("UPDATE quvi_universe_config SET llm_temperature = 0.5, llm_thinking_budget = 1024,"
                + " llm_streaming = FALSE, llm_effort = 'high' WHERE universe_id = 2");
        jdbc.update("UPDATE quvi_universe_config SET dictation_model_name = 'whisper-1', web_search_backend = 'gemini',"
                + " web_search_model = 'gemini-2.5-flash' WHERE universe_id = 1");
        person("ada", 1L, null);
        person("bob", 1L, "{\"modelName\":\"gpt-5-mini\",\"modelType\":\"gpt\",\"temperature\":0.3}");
        person("cy", 2L, null);
        person("dee", 1L, null);
        // fay 의 조정은 자기에게 열리지 않은 모델이라 옛 quvi 에서도 걷혔다.
        person("fay", 1L, "{\"modelName\":\"gpt-5-mini\",\"modelType\":\"gpt\"}");
        jdbc.update("INSERT INTO quvi_text_store (entity_type, entity_id, field_name, seq, content)"
                + " VALUES ('ALLOWED_LLM_MODELS', '1', 'body', 0, ?)",
                "[{\"modelType\":\"gpt\",\"modelName\":\"gpt-5-mini\",\"userIds\":[\"bob\"]},"
                        + "{\"modelType\":\"gpt\",\"modelName\":\"gpt-5-nano\"}]");
        keyFile("{\"version\":\"1.0\",\"credentials\":{"
                + "\"openai\":{\"type\":\"api_key\",\"api_key\":\"" + SECRET + "\"},"
                + "\"gemini\":{\"type\":\"api_key\",\"api_key\":\"" + GEMINI_SECRET + "\"},"
                + "\"vllm\":{\"type\":\"none\",\"headers\":{\"X-Tenant-Id\":\"" + HEADER_SECRET + "\"}}}}");

        logs.start();
        importLogger = (Logger) LoggerFactory.getLogger(LlmImport.class);
        importLogger.addAppender(logs);
    }

    @AfterEach
    void detach() {
        importLogger.detachAppender(logs);
        // 옆 시험이 등록이 비어 있다고 믿는다 — 이 시험이 만든 것을 남기지 않는다.
        clear();
        registry.forget();
    }

    @Test
    void theEarlierModelsProvidersAndDefaultAreRegisteredWithTheirCredentialsSealed() {
        assertThat(step.run()).isTrue();

        // 웹 검색이 부르는 gemini 는 언어모델이 아니라 모델 없이 공급자만 선다.
        LlmRegistry.Snapshot snapshot = registry.current();
        assertThat(snapshot.providers()).hasSize(3);
        assertThat(snapshot.models()).hasSize(4);
        assertThat(snapshot.providers()).extracting(RegisteredProvider::modelType).containsExactlyInAnyOrder("gpt",
                "vllm", "gemini");
        assertThat(snapshot.models()).extracting(RegisteredModel::modelName)
                .containsExactlyInAnyOrder("gpt-5", "gpt-5-mini", "gpt-5-nano", "qwen3");
        RegisteredModel gpt = byName("gpt-5");
        assertThat(gpt.maxTokens()).isEqualTo(4096);
        assertThat(gpt.contextWindowTokens()).isEqualTo(128000);
        assertThat(gpt.provider().credentials()).containsEntry("api_key", SECRET);
        // 모델의 호출 칸은 그 모델을 쓴 Universe 의 값이다 — 받을 수 없는 값(verbosity)은 비우고 모델은 등록된다.
        assertThat(gpt.callSettings()).isEqualTo(new ModelCallSettings(0.3, 0.9, null, null, null, null, null));
        assertThat(byName("gpt-5-mini").callSettings()).isEqualTo(ModelCallSettings.NONE);
        RegisteredModel qwen = byName("qwen3");
        assertThat(qwen.callSettings()).isEqualTo(new ModelCallSettings(0.5, null, null, 1024, null, "high", false));
        assertThat(qwen.provider().url()).isEqualTo("https://llm.internal.example/v1/");
        assertThat(qwen.maxTokens()).as("an earlier blank output limit stays blank").isNull();
        assertThat(qwen.provider().credentials()).containsKey("headers");
        // 가장 많은 사람이 서던 Universe 의 모델이 기본이다.
        assertThat(defaultModel.get()).contains(gpt.id());
        assertThat(snapshot.defaultModel()).map(RegisteredModel::modelName).contains("gpt-5");
        // 첫 대화가 답할 모델이 있다 — 등록한 것이 없을 때의 거절이 서지 않는다.
        assertThat(models.defaultFor("ada")).map(RegisteredModel::modelName).contains("gpt-5");
        assertThat(dictation.get()).isEqualTo("whisper-1");
        assertThat(webSearch.get().backend()).isEqualTo("gemini");
        assertThat(webSearch.get().model()).isEqualTo("gemini-2.5-flash");
        // 웹 검색이 부르는 다른 공급자의 키도 봉인돼 쓸 수 있다(WS-I3).
        assertThat(models.searchConfig("gemini", "gemini-2.5-flash")).isNotNull();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_audit_log WHERE verb = 'SETTING_CHANGED'"
                + " AND reason = 'FIRST_START'", Integer.class)).isEqualTo(1);
    }

    @Test
    void aPersonKeepsTheModelTheyUsedAsTheirAccountDefaultOnlyWhenItWasOpenToThem() {
        step.importOnce();

        Map<String, RegisteredModel> byName = new HashMap<>();
        registry.current().models().forEach(m -> byName.put(m.modelName(), m));
        assertThat(userSettings.chosen(new PersonKey("ada"))).doesNotContainKey(UserSettingService.LLM_MODEL);
        assertThat(userSettings.chosen(new PersonKey("dee"))).doesNotContainKey(UserSettingService.LLM_MODEL);
        // bob 에게는 gpt-5-mini 가 열려 있었다.
        assertThat(userSettings.chosen(new PersonKey("bob")).get(UserSettingService.LLM_MODEL))
                .isEqualTo(byName.get("gpt-5-mini").id());
        // fay 에게는 열리지 않았다 — 옛 quvi 가 걷던 조정을 계정 기본으로 옮기지 않는다.
        assertThat(userSettings.chosen(new PersonKey("fay"))).doesNotContainKey(UserSettingService.LLM_MODEL);
        assertThat(userSettings.chosen(new PersonKey("cy")).get(UserSettingService.LLM_MODEL))
                .isEqualTo(byName.get("qwen3").id());
        assertThat(models.accountDefault("cy")).map(RegisteredModel::modelName).contains("qwen3");
    }

    @Test
    void aSecondStartChangesNothingAndTheCredentialsAreInNoLogLine() {
        assertThat(step.run()).isTrue();
        List<String> before = registry.current().models().stream().map(RegisteredModel::id).sorted().toList();
        long rows = jdbc.queryForObject("SELECT COUNT(*) FROM quvi_chat_user_setting", Long.class);

        LlmImport.Outcome again = step.importOnce();

        assertThat(again.changed()).isFalse();
        assertThat(registry.current().models().stream().map(RegisteredModel::id).sorted().toList()).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_chat_user_setting", Long.class)).isEqualTo(rows);
        assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage)
                .anyMatch(m -> m.contains("imported 3 provider(s), 4 model(s)"))
                .noneMatch(m -> m.contains(SECRET) || m.contains(HEADER_SECRET) || m.contains(GEMINI_SECRET));
        // 봉인한 글에도 열린 키가 없다.
        assertThat(jdbc.queryForList("SELECT content FROM quring_text_store WHERE entity_type = 'llmProvider'",
                String.class)).isNotEmpty().noneMatch(c -> c.contains(SECRET) || c.contains(HEADER_SECRET)
                || c.contains(GEMINI_SECRET));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_audit_log WHERE target LIKE '%sk-live%'"
                + " OR reason LIKE '%sk-live%'", Integer.class)).isZero();
    }

    @Test
    void aRegistrationAPersonMadeIsNeverTouchedAndNothingIsImported() {
        registry.createProvider("root", new LlmRegistry.ProviderDraft("Mine", "claude", null),
                LlmRegistry.CredentialsChange.REMOVE);

        LlmImport.Outcome outcome = step.importOnce();

        assertThat(outcome.handedOver()).isTrue();
        assertThat(step.run()).as("nothing is left to move").isTrue();
        assertThat(registry.current().providers()).extracting(RegisteredProvider::name).containsExactly("Mine");
        assertThat(registry.current().models()).isEmpty();
        assertThat(dictation.get()).isEmpty();
    }

    @Test
    void aMissingKeyFileLeavesTheProvidersWithoutCredentialsAndStillFinishes() throws IOException {
        Files.delete(dir.resolve("quvi_llm_key.json"));

        assertThat(step.run()).as("no key file is no failure — a person registers the keys on the screen").isTrue();

        assertThat(registry.current().providers()).isNotEmpty().allMatch(p -> p.credentials() == null);
        assertThat(registry.current().models()).hasSize(4);
        assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage)
                .anyMatch(m -> m.contains("left without credentials") && m.contains("2 provider(s) left"));
        // 키가 없는 공급자에 사람이 화면에서 키를 등록할 수 있다 — 등록은 사람의 것이다.
        RegisteredProvider gpt = byName("gpt-5").provider();
        registry.updateProvider("root", gpt.id(), new LlmRegistry.ProviderDraft(gpt.name(), gpt.modelType(), gpt.url()),
                LlmRegistry.CredentialsChange.replaceWith(Map.of("type", "api_key", "api_key", "typed-by-a-person")));
        assertThat(byName("gpt-5").provider().credentials()).containsEntry("api_key", "typed-by-a-person");
    }

    @Test
    void anUnreadableKeyFileDoesNotFinishAndAFixedOneFillsTheCredentialsOfWhatWasRegistered() throws IOException {
        Path key = dir.resolve("quvi_llm_key.json");
        String content = Files.readString(key);
        Files.writeString(key, "{not json");

        assertThat(step.run()).as("the key file is there but unreadable — tried again at the next start").isFalse();
        assertThat(registry.current().providers()).isNotEmpty().allMatch(p -> p.credentials() == null);

        Files.writeString(key, content);
        assertThat(step.run()).isTrue();

        assertThat(registry.current().providers()).allMatch(p -> p.credentials() != null);
        assertThat(registry.current().models()).hasSize(4);
        assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage)
                .noneMatch(m -> m.contains(SECRET) || m.contains("not json"));
    }

    @Test
    void aKeyFileWhosePlaceCannotBeLookedAtDoesNotFinishAndIsReadOnceItCan() throws IOException {
        // 서로를 가리키는 링크 — 들어갈 수 없는 폴더처럼 있는지조차 알 수 없고, root 로 도는 시험에서도 그렇다.
        Path key = dir.resolve("quvi_llm_key.json");
        String content = Files.readString(key);
        Path other = dir.resolve("other.json");
        Files.delete(key);
        Files.createSymbolicLink(key, other);
        Files.createSymbolicLink(other, key);

        assertThat(step.run()).as("not known to be absent — tried again at the next start").isFalse();
        assertThat(registry.current().providers()).isNotEmpty().allMatch(p -> p.credentials() == null);

        Files.delete(key);
        Files.writeString(key, content);
        assertThat(step.run()).isTrue();
        assertThat(registry.current().providers()).allMatch(p -> p.credentials() != null);
    }

    @Test
    void aKeyFilePlaceUnderSomethingThatIsNoFolderIsAbsentAndTheStepFinishes() throws IOException {
        // KEYS_DIR 를 비운 배포는 /app/keys 에 폴더가 아니라 /dev/null 이 붙는다.
        Path noFolder = Files.writeString(dir.resolve("keys"), "");
        jdbc.update("UPDATE quvi_universe_config SET llm_json_key_file_path = ? WHERE universe_id = 0",
                noFolder.resolve("quvi_llm_key.json").toString());

        assertThat(step.run()).as("no file can be there — nothing to try again for").isTrue();
        assertThat(registry.current().providers()).isNotEmpty().allMatch(p -> p.credentials() == null);
        assertThat(LlmImport.KeyFile.open(null, noFolder.resolve("quvi_llm_key.json")).unreadable()).isFalse();
    }

    @Test
    void theUsualPlaceStandsInOnlyWhenTheNamedKeyFileIsAbsentNotWhenItIsUnreadable() throws IOException {
        Path named = dir.resolve("named.json");
        Path usual = dir.resolve("quvi_llm_key.json");

        LlmImport.KeyFile absent = LlmImport.KeyFile.open(named.toString(), usual);
        assertThat(absent.unreadable()).isFalse();
        assertThat(absent.entryFor("gpt")).containsEntry("api_key", SECRET);

        Files.writeString(named, "{not json");
        LlmImport.KeyFile broken = LlmImport.KeyFile.open(named.toString(), usual);
        assertThat(broken.unreadable()).isTrue();
        assertThat(broken.entryFor("gpt")).as("another file's entry is not sealed in its place").isNull();
    }

    @Test
    void whatAPersonSwitchedOffOrClearedWhileTheKeyFileWasUnreadableStaysSo() throws IOException {
        jdbc.update("UPDATE quvi_universe_config SET llm_call_policy = ? WHERE universe_id = 0",
                "{\"maxConcurrentCalls\":7}");
        Path key = dir.resolve("quvi_llm_key.json");
        String content = Files.readString(key);
        Files.writeString(key, "{not json");
        assertThat(step.run()).isFalse();
        PersonKey bob = new PersonKey("bob");
        assertThat(webSearch.get().backend()).isEqualTo("gemini");
        assertThat(dictation.get()).isEqualTo("whisper-1");
        assertThat(callPolicy.view().stored()).isTrue();
        assertThat(userSettings.chosen(bob)).containsKey(UserSettingService.LLM_MODEL);

        webSearch.change("root", new WebSearchSettings.Patch("", null, null));
        dictation.change("root", "");
        callPolicy.clear();
        userSettings.save(bob, Collections.singletonMap(UserSettingService.LLM_MODEL, null));
        Files.writeString(key, content);

        assertThat(step.run()).isTrue();

        assertThat(webSearch.get().backend()).isNull();
        assertThat(dictation.get()).isEmpty();
        assertThat(callPolicy.view().stored()).isFalse();
        assertThat(userSettings.chosen(bob)).doesNotContainKey(UserSettingService.LLM_MODEL);
        assertThat(byName("gpt-5").provider().credentials()).as("what was left is still moved").isNotNull();
    }

    @Test
    void webSearchSwitchedOffBeforeTheStepRanIsAChoiceAndStaysOff() {
        webSearch.change("root", new WebSearchSettings.Patch("", null, null));

        assertThat(step.run()).isTrue();

        assertThat(webSearch.get().backend()).isNull();
    }

    @Test
    void aModelMadeOnTheEarlierQuviAfterTheModelsWereMovedIsNotRegisteredByTheNextStart() throws IOException {
        Path key = dir.resolve("quvi_llm_key.json");
        String content = Files.readString(key);
        Files.writeString(key, "{not json");
        assertThat(step.run()).isFalse();
        universe(3L, "claude", null, "made-later", null);

        Files.writeString(key, content);
        assertThat(step.run()).isTrue();

        assertThat(registry.current().models()).extracting(RegisteredModel::modelName)
                .containsExactlyInAnyOrder("gpt-5", "gpt-5-mini", "gpt-5-nano", "qwen3");
    }

    @Test
    void aDeploymentWithNothingToCarryStartsEmpty() {
        jdbc.update("DELETE FROM quvi_layer_version");
        jdbc.update("DELETE FROM quvi_text_store");
        jdbc.update("UPDATE quvi_universe_config SET llm_model_name = NULL, llm_model_type = NULL, llm_url = NULL,"
                + " dictation_model_name = NULL, web_search_backend = NULL, web_search_model = NULL");
        jdbc.update("UPDATE quvi_user SET llm_override = NULL");

        LlmImport.Outcome outcome = step.importOnce();

        assertThat(outcome.changed()).isFalse();
        assertThat(registry.current().providers()).isEmpty();
        assertThat(registry.current().models()).isEmpty();
        assertThat(defaultModel.get()).isEmpty();
    }

    private RegisteredModel byName(String name) {
        return registry.current().models().stream().filter(m -> m.modelName().equals(name)).findFirst().orElseThrow();
    }

    private void keyFile(String content) throws IOException {
        Files.writeString(dir.resolve("quvi_llm_key.json"), content);
    }

    @Test
    void anEarlierOutputLimitNotBelowTheWindowIsCarriedBlankSoTheModelIsStillRegistered() {
        jdbc.update("UPDATE quvi_universe_config SET llm_context_window_tokens = 2048 WHERE universe_id = 0");

        assertThat(step.run()).isTrue();

        assertThat(byName("gpt-5").maxTokens()).isNull();
        assertThat(byName("gpt-5").contextWindowTokens()).isEqualTo(2048);
    }

    // 2026-12-28: an earlier quvi kept a Gemini model as "/name" and called the one its address named, so the slash never showed.
    // Moved as it stood, every call of that model was turned away and the people narrowed to it could ask nothing.
    @Test
    void aGeminiNameWithALeadingSlashIsMovedWithoutItAndIsOneModelWithTheSameNameWithoutTheSlash() {
        String gateway = "https://gemini.internal.example/v1beta";
        universe(3L, "gemini", gateway, "/gemini-3-flash", null);
        universe(4L, "GEMINI", gateway + "/", "gemini-3-flash", null);
        universe(5L, "vllm", "https://llm.internal.example/v1", "/models/qwen3", null);
        universe(6L, "gemini", gateway, "/", null);
        person("gil", 3L, null);
        person("hal", 1L, "{\"modelName\":\"//gemini-3-pro\",\"modelType\":\"gemini\",\"url\":\"" + gateway + "\"}");

        assertThat(step.run()).isTrue();

        assertThat(registry.current().models()).extracting(RegisteredModel::modelName).containsExactlyInAnyOrder("gpt-5",
                "gpt-5-mini", "gpt-5-nano", "qwen3", "/models/qwen3", "gemini-3-flash", "gemini-3-pro");
        assertThat(models.accountDefault("gil")).map(RegisteredModel::modelName).contains("gemini-3-flash");
    }

    private void clear() {
        TABLES.forEach(t -> jdbc.update("DELETE FROM " + t));
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type IN ('llmProvider', 'llmCallPolicy')");
        jdbc.update("DELETE FROM quring_deployment_setting WHERE setting_key LIKE 'llm.%'"
                + " OR setting_key LIKE 'webSearch.%' OR setting_key = 'dictation.model'"
                + " OR setting_key LIKE 'settings.firstImport.llm.%'");
        jdbc.update("DELETE FROM quring_audit_log");
    }

    private void universe(long id, String type, String url, String model, Map<String, Object> deployment) {
        jdbc.update("INSERT INTO quvi_universe_config (universe_id, llm_model_type, llm_url, llm_model_name)"
                + " VALUES (?, ?, ?, ?)", id, type, url, model);
        if (deployment != null) {
            jdbc.update("UPDATE quvi_universe_config SET llm_json_key_file_path = ?, llm_context_window_tokens = ?"
                    + " WHERE universe_id = ?", deployment.get("key"), deployment.get("window"), id);
        }
    }

    private void version(long universe, String settings) {
        jdbc.update("INSERT INTO quvi_layer_version (version_id, version, branch_name, status, universe_id, settings)"
                + " VALUES (?, 1, 'main', 'ACTIVE', ?, ?)", universe * 10, universe, settings);
    }

    private void person(String id, Long universe, String override) {
        jdbc.update("INSERT INTO quvi_user (user_id, user_nm, universe_id, llm_override) VALUES (?, ?, ?, ?)", id, id,
                universe, override);
    }
}
