package com.daquv.quviagent.llmsetting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import com.daquv.quviagent.account.PasswordHasher;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.runtime.llm.LlmStub;
import com.daquv.quviagent.settings.DictationModelSetting;
import com.daquv.quviagent.runtime.llm.NoModelException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;

/**
 * invariant — only a System Admin reads or changes the LLM settings and a refused try is recorded; a change is recorded
 * as who changed which provider, model, default or call policy, never with its credentials; credentials are taken and
 * never given back, only what kind of authentication and which header names are stored; the connection test fails when
 * the provider refuses the real call. A person reads the models open to them and keeps as their default only one of
 * them. A deployment starts with no model and its conversations run only on what a System Admin registers on the
 * screen; the dictation model is one more name the System Admin sets there. A model's call settings (temperature, top-p,
 * top-k, thinking budget, verbosity, effort, streaming) are saved with the model as a whole, an empty one is the product's
 * own, and they reach the next call.
 *
 * Rule: LLM-I18, LLM-I24, LLM-I25, LLM-I26, LLM-I28, LLM-I29
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example"})
@AutoConfigureMockMvc
class LlmSettingsApiTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PW = "pw-llm-settings-5e2a91";
    private static final String SECRET = "sk-live-7f3e19";
    private static final String HEADER_SECRET = "tenant-secret-0b44";
    private static final String LOGIN_COOKIE = "quvi_login";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordHasher hasher;
    @Autowired
    private LlmRegistry registry;
    @Autowired
    private LlmModels models;
    @Autowired
    private DictationModelSetting dictation;

    private LlmStub provider;

    @BeforeEach
    void seed() throws Exception {
        for (String t : List.of("quvi_user", "quvi_user_role", "quvi_custom_role",
                "quvi_custom_role_member", "quvi_user_second_factor",
                "quvi_user_recovery_code", "quvi_login_session", "quring_mcp_oauth_grant",
                "quring_audit_log", "quring_deployment_setting", "quring_llm_model",
                "quring_llm_provider", "quvi_chat_user_setting")) {
            jdbc.update("DELETE FROM " + t);
        }
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type = 'llmProvider'");
        registry.forget();
        user("root", "SYSTEM_ADMIN", 1);
        user("acc", "ACCESS_ADMIN", 2);
        user("ana", "SL_EDITOR", 3);
        provider = new LlmStub();
    }

    @AfterEach
    void tearDown() {
        provider.close();
    }

    @Test
    void onlyASystemAdminReadsOrChangesTheLlmSettingsAndARefusedTryIsRecorded() throws Exception {
        String acc = token("acc");

        assertThat(call("GET", "/api/admin/llm", null, null).getStatus()).isEqualTo(401);
        assertThat(call("GET", "/api/admin/llm", acc, null).getStatus()).isEqualTo(403);
        assertThat(call("POST", "/api/admin/llm/providers", acc,
                Map.of("name", "Cloud", "modelType", "vllm", "url", provider.url())).getStatus()).isEqualTo(403);
        assertThat(call("POST", "/api/admin/llm/call-policy", acc, Map.of("maxConcurrentCalls", 4)).getStatus())
                .isEqualTo(403);
        assertThat(call("POST", "/api/admin/llm/loop", acc, Map.of("maxIterations", 40)).getStatus()).isEqualTo(403);

        assertThat(registry.current().providers()).isEmpty();
        assertThat(jdbc.queryForList("SELECT actor FROM quring_audit_log WHERE verb = 'PERMISSION_REFUSED'",
                String.class)).containsOnly("acc").hasSize(4);
    }

    @Test
    void credentialsAreTakenButNeverGivenBackAndTheChangeIsRecordedWithoutThem() throws Exception {
        String root = token("root");
        Map<String, Object> credentials = Map.of("api_key", SECRET, "headers", Map.of("x-tenant", HEADER_SECRET));

        MockHttpServletResponse created = call("POST", "/api/admin/llm/providers", root,
                Map.of("name", "Cloud", "modelType", "vllm", "url", provider.url(), "credentials", credentials));

        assertThat(created.getStatus()).isEqualTo(200);
        assertThat(created.getContentAsString()).doesNotContain(SECRET).doesNotContain(HEADER_SECRET);
        JsonNode saved = body(created).path("providers").get(0);
        assertThat(saved.path("credentials").path("stored").asBoolean()).isTrue();
        assertThat(saved.path("credentials").path("type").asText()).isEqualTo("api_key");
        assertThat(saved.path("credentials").path("headers").get(0).asText()).isEqualTo("x-tenant");
        String id = saved.path("id").asText();

        // 자격을 보내지 않고 고치면 있던 것이 남는다
        call("POST", "/api/admin/llm/providers/" + id, root,
                Map.of("name", "Cloud 2", "modelType", "vllm", "url", provider.url()));
        assertThat(registry.current().providers().get(0).credentials()).containsEntry("api_key", SECRET);

        MockHttpServletResponse model = call("POST", "/api/admin/llm/models", root,
                Map.of("providerId", id, "name", "Big", "modelName", "big-model"));
        String modelId = body(model).path("providers").get(0).path("models").get(0).path("id").asText();
        assertThat(body(call("GET", "/api/admin/llm", root, null)).path("defaultModelId").asText()).isEqualTo(modelId);

        assertThat(jdbc.queryForList("SELECT target || ' ' || reason FROM quring_audit_log"
                + " WHERE verb = 'SETTING_CHANGED' AND actor = 'root'", String.class)).containsExactlyInAnyOrder(
                "setting:llm-provider:" + id + " created:credentials-replaced",
                "setting:llm-provider:" + id + " changed",
                "setting:llm-model:" + modelId + " created");
        assertThat(jdbc.queryForList("SELECT * FROM quring_audit_log").toString())
                .doesNotContain(SECRET).doesNotContain(HEADER_SECRET);
    }

    @Test
    void aDeploymentRunsOnlyOnWhatASystemAdminRegistersOnTheScreen() throws Exception {
        String root = token("root");
        assertThatThrownBy(() -> models.deploymentDefault().get()).isInstanceOf(NoModelException.class)
                .hasMessageContaining("Settings > LLM");

        String id = body(call("POST", "/api/admin/llm/providers", root,
                Map.of("name", "Cloud", "modelType", "vllm", "url", provider.url(),
                        "credentials", Map.of("api_key", SECRET)))).path("providers").get(0).path("id").asText();
        call("POST", "/api/admin/llm/models", root,
                Map.of("providerId", id, "name", "Big", "modelName", "big-model", "maxTokens", 2048));
        try {
            models.deploymentDefault().get().callLLM("test", LlmRequest.ofUser("hi"), null, null).join();
        } catch (RuntimeException expected) {
            // stub 은 거절로 답한다 — 어느 공급자에 무엇이 갔는지만 본다
        }

        assertThat(provider.chatBodies).singleElement().asString().contains("\"big-model\"");
        assertThat(provider.header("Authorization")).containsExactly("Bearer " + SECRET);
    }

    @Test
    void aModelsCallSettingsAreSavedWithItAnEmptyOneIsTheProductsOwnAndTheyReachTheNextCall() throws Exception {
        String root = token("root");
        String providerId = body(call("POST", "/api/admin/llm/providers", root,
                Map.of("name", "Cloud", "modelType", "vllm", "url", provider.url()))).path("providers").get(0)
                .path("id").asText();
        Map<String, Object> save = new LinkedHashMap<>(Map.of("providerId", providerId, "name", "Big", "modelName",
                "big-model", "temperature", 0.7, "topP", 0.9, "topK", 40, "thinkingBudget", 0, "verbosity", "HIGH",
                "effort", "low", "streaming", false));
        JsonNode saved = body(call("POST", "/api/admin/llm/models", root, save)).path("providers").get(0)
                .path("models").get(0);
        assertThat(saved.path("temperature").asDouble()).isEqualTo(0.7);
        assertThat(saved.path("topK").asInt()).isEqualTo(40);
        assertThat(saved.path("verbosity").asText()).as("stored in the form the call sends").isEqualTo("high");
        assertThat(saved.path("streaming").asBoolean(true)).isFalse();
        String modelId = saved.path("id").asText();

        callDefault();
        assertThat(provider.chatBodies.get(0)).contains("\"temperature\":0.7").contains("\"top_p\":0.9")
                .contains("\"top_k\":40").doesNotContain("\"stream\":true");

        // 화면은 모델을 통째로 저장한다 — 빈 칸은 제품 기본값이다
        JsonNode cleared = body(call("POST", "/api/admin/llm/models/" + modelId, root,
                Map.of("name", "Big", "modelName", "big-model"))).path("providers").get(0).path("models").get(0);
        assertThat(cleared.has("temperature")).isFalse();
        assertThat(cleared.has("streaming")).isFalse();
        callDefault();
        assertThat(provider.chatBodies.get(1)).contains("\"temperature\":0.1").doesNotContain("top_p")
                .doesNotContain("top_k").contains("\"stream\":true");
    }

    @Test
    void aCallSettingOutsideWhatAProviderCouldTakeIsRefusedAndNothingIsSaved() throws Exception {
        String root = token("root");
        String providerId = body(call("POST", "/api/admin/llm/providers", root,
                Map.of("name", "Cloud", "modelType", "vllm", "url", provider.url()))).path("providers").get(0)
                .path("id").asText();
        for (Map<String, Object> bad : List.of(Map.<String, Object>of("temperature", 3), Map.<String, Object>of("topP", 0),
                Map.<String, Object>of("topK", 0), Map.<String, Object>of("thinkingBudget", -2),
                Map.<String, Object>of("verbosity", "loud"), Map.<String, Object>of("effort", "extreme"))) {
            Map<String, Object> save = new LinkedHashMap<>(Map.of("providerId", providerId, "modelName", "big-model"));
            save.putAll(bad);
            assertThat(call("POST", "/api/admin/llm/models", root, save).getStatus()).as(bad.toString()).isEqualTo(400);
        }
        assertThat(registry.current().models()).isEmpty();
    }

    @Test
    void theDictationModelIsASystemAdminsNameOnTheScreenAndBlankTurnsTheMicrophoneOff() throws Exception {
        String root = token("root");
        String acc = token("acc");

        assertThat(call("POST", "/api/admin/llm/dictation-model", acc, Map.of("modelName", "whisper-1")).getStatus())
                .isEqualTo(403);
        assertThat(dictation.get()).as("nothing chosen is no microphone").isEmpty();
        assertThat(body(call("GET", "/api/admin/llm", root, null)).path("dictationModel").asText()).isEmpty();

        JsonNode saved = body(call("POST", "/api/admin/llm/dictation-model", root, Map.of("modelName", " whisper-1 ")));
        assertThat(saved.path("dictationModel").asText()).isEqualTo("whisper-1");
        assertThat(dictation.get()).isEqualTo("whisper-1");

        MockHttpServletResponse tooLong = call("POST", "/api/admin/llm/dictation-model", root,
                Map.of("modelName", "m".repeat(256)));
        assertThat(tooLong.getStatus()).isEqualTo(400);
        assertThat(dictation.get()).isEqualTo("whisper-1");

        call("POST", "/api/admin/llm/dictation-model", root, Map.of("modelName", ""));
        assertThat(dictation.get()).isEmpty();
        assertThat(jdbc.queryForList("SELECT target || ' ' || reason FROM quring_audit_log"
                + " WHERE verb = 'SETTING_CHANGED' AND actor = 'root'", String.class)).containsExactly(
                "setting:llm-dictation-model whisper-1", "setting:llm-dictation-model off");
    }

    @Test
    void theConnectionTestFailsWhenTheProviderRefusesTheRealCall() throws Exception {
        String root = token("root");
        provider.status = 400;

        JsonNode result = body(call("POST", "/api/admin/llm/test", root, Map.of("modelType", "vllm",
                "url", provider.url(), "modelName", "big-model", "credentials", Map.of("api_key", SECRET))));

        assertThat(result.path("ok").asBoolean()).isFalse();
        assertThat(result.toString()).doesNotContain(SECRET);
        assertThat(provider.chatBodies).isNotEmpty();
        assertThat(registry.current().providers()).isEmpty();
    }

    @Test
    void aPersonReadsTheModelsOpenToThemAndKeepsOnlyOneOfThemAsTheirDefault() throws Exception {
        String root = token("root");
        String ana = token("ana");
        String providerId = body(call("POST", "/api/admin/llm/providers", root,
                Map.of("name", "In-house", "modelType", "vllm", "url", provider.url())))
                .path("providers").get(0).path("id").asText();
        call("POST", "/api/admin/llm/models", root, Map.of("providerId", providerId, "name", "First",
                "modelName", "first-model"));
        JsonNode admin = body(call("POST", "/api/admin/llm/models", root, Map.of("providerId", providerId,
                "name", "Second", "modelName", "second-model")));
        String first = admin.path("providers").get(0).path("models").get(0).path("id").asText();
        String second = admin.path("providers").get(0).path("models").get(1).path("id").asText();

        JsonNode offered = body(call("GET", "/api/llm/models", ana, null));
        assertThat(offered.path("models")).extracting(m -> m.path("id").asText()).containsExactly(first, second);
        assertThat(offered.path("defaultModelId").asText()).isEqualTo(first);
        assertThat(offered.has("mine")).isFalse();
        assertThat(offered.toString()).doesNotContain("model\":\"first-model");

        assertThat(call("POST", "/api/llm/models/mine", ana, Map.of("modelId", "not-a-model")).getStatus())
                .isEqualTo(400);
        assertThat(body(call("POST", "/api/llm/models/mine", ana, Map.of("modelId", second))).path("mine").asText())
                .isEqualTo(second);
        Map<String, Object> clear = new LinkedHashMap<>();
        clear.put("modelId", null);
        assertThat(body(call("POST", "/api/llm/models/mine", ana, clear)).has("mine")).isFalse();
    }

    /**
     * incident 2026-12 (#11422): a filled-in output limit of 19,988,070 reached a Gemini model whose maximum is 1,048,576
     * and every call was a 400. A blank limit now sends none; a stated one that is not below the window is refused with
     * its reason and nothing is saved.
     */
    @Test
    void aBlankOutputLimitSendsNoneAndOneNotBelowTheWindowIsRefusedWithItsReason() throws Exception {
        String root = token("root");
        String providerId = body(call("POST", "/api/admin/llm/providers", root,
                Map.of("name", "Cloud", "modelType", "vllm", "url", provider.url()))).path("providers").get(0)
                .path("id").asText();

        call("POST", "/api/admin/llm/models", root, Map.of("providerId", providerId, "modelName", "big-model"));
        callDefault();
        assertThat(provider.chatBodies.get(0)).doesNotContain("max_tokens").doesNotContain("max_completion_tokens");

        MockHttpServletResponse refused = call("POST", "/api/admin/llm/models", root, Map.of("providerId", providerId,
                "modelName", "other-model", "maxTokens", 20_000_000, "contextWindowTokens", 1_048_576));
        assertThat(refused.getStatus()).isEqualTo(400);
        assertThat(refused.getContentAsString()).contains("maxTokens").contains("contextWindowTokens");
        assertThat(registry.current().models()).extracting(RegisteredModel::modelName).containsExactly("big-model");

        MockHttpServletResponse equal = call("POST", "/api/admin/llm/models", root, Map.of("providerId", providerId,
                "modelName", "other-model", "maxTokens", 1_048_576, "contextWindowTokens", 1_048_576));
        assertThat(equal.getStatus()).as("an output limit as large as the window leaves no room for the input")
                .isEqualTo(400);
    }

    @Test
    void aBlankWindowThatTheProviderCouldNotGiveIsSaidOnTheModelAndOneItGaveIsNot() throws Exception {
        String root = token("root");
        String providerId = body(call("POST", "/api/admin/llm/providers", root,
                Map.of("name", "Cloud", "modelType", "vllm", "url", provider.url()))).path("providers").get(0)
                .path("id").asText();
        call("POST", "/api/admin/llm/models", root, Map.of("providerId", providerId, "modelName", "no-window"));
        call("POST", "/api/admin/llm/models", root, Map.of("providerId", providerId, "modelName", "has-window"));
        call("POST", "/api/admin/llm/models", root, Map.of("providerId", providerId, "modelName", "typed",
                "contextWindowTokens", 64_000));
        provider.modelsBody = "{\"data\":[{\"id\":\"no-window\"},{\"id\":\"has-window\",\"max_model_len\":131072},"
                + "{\"id\":\"typed\"}]}";
        for (String name : List.of("no-window", "has-window", "typed")) {
            call("POST", "/api/admin/llm/test", root, Map.of("providerId", providerId, "modelType", "vllm", "url",
                    provider.url(), "modelName", name));
        }

        List<JsonNode> models = new java.util.ArrayList<>();
        body(call("GET", "/api/admin/llm", root, null)).path("providers").get(0).path("models").forEach(models::add);

        assertThat(models).extracting(m -> m.path("modelName").asText() + ":" + m.path("windowFetch").asText("-"))
                .containsExactlyInAnyOrder("no-window:failed", "has-window:fetched", "typed:-");
    }

    // ===== 돕는 것 =====

    private void callDefault() {
        try {
            models.deploymentDefault().get().callLLMStream("test", LlmRequest.ofUser("hi"), null, null, null).join();
        } catch (RuntimeException expected) {
            // stub 은 거절로 답한다 — 무엇이 갔는지만 본다
        }
    }

    private void user(String id, String role, long roleId) {
        jdbc.update("INSERT INTO quvi_user (user_id, user_pwd, user_nm, universe_id, must_change_password,"
                + " link_entry_allowed, ui_probe_allowed) VALUES (?, ?, ?, NULL, 0, 0, 0)", id, hasher.hash(PW), id);
        jdbc.update("INSERT INTO quvi_user_role (user_role_id, user_id, role_cd, source_cd, granted_by,"
                + " granted_at) VALUES (?, ?, ?, 'DIRECT', 'root', CURRENT_TIMESTAMP)", roleId, id, role);
    }

    private String token(String id) throws Exception {
        MockHttpServletResponse login = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(Map.of("loginId", id, "password", PW)))).andReturn().getResponse();
        assertThat(body(login).path("status").asText()).isEqualTo("signedIn");
        Cookie session = login.getCookie(LOGIN_COOKIE);
        MockHttpServletResponse r = mvc.perform(post("/api/auth/token").cookie(session)).andReturn().getResponse();
        assertThat(r.getStatus()).isEqualTo(200);
        return body(r).path("accessToken").asText();
    }

    private MockHttpServletResponse call(String method, String path, String token, Map<String, ?> body)
            throws Exception {
        MockHttpServletRequestBuilder request = method.equals("GET") ? get(path) : post(path)
                .contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body));
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    private static JsonNode body(MockHttpServletResponse r) throws Exception {
        return JSON.readTree(r.getContentAsString());
    }
}
