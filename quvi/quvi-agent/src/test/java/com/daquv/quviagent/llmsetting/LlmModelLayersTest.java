package com.daquv.quviagent.llmsetting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import com.daquv.quviagent.atrest.AtRestCipher;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.llm.LlmClient;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.gemini.GeminiLive;
import com.daquv.quviagent.runtime.llm.LlmStub;
import com.daquv.quviagent.settings.UserSettingService;
import com.daquv.quviagent.runtime.llm.NoModelException;

/**
 * invariant — the deployment registers several LLM providers and models; a Group only narrows them, so a person in a
 * Group that allows one sees only that one; a person picks among what is left, and the turn runs on the picked model's
 * provider. A pick that is no longer open answers with what is, and comes back when reopened; a pick whose registration
 * was deleted answers with the default, and only a real unregistered name is carried to the provider.
 * A provider's credentials are stored sealed, and a changed registration reaches the next call with no restart. The
 * deployment's settings register nothing: with no model registered a turn fails telling a System Admin to register one. A
 * conversation whose model its Groups do not allow does not open.
 *
 * Rule: LLM-I24, LLM-I25, LLM-I26, PID-I31
 */
@SpringBootTest
class LlmModelLayersTest {

    /** Group 들이 허락한 모델 — 이 시험은 Group 을 세우지 않고 좁힌 결과만 놓는다. */
    static final class Groups implements LlmModelNarrowing {
        final Map<String, Set<String>> lists = new ConcurrentHashMap<>();

        @Override
        public Optional<Set<String>> allowedModelIds(String userId) {
            return Optional.ofNullable(lists.get(userId));
        }

        @Override
        public Optional<Set<String>> allowedModelIds(String userId, Long universeId) {
            return allowedModelIds(userId);
        }
    }

    @TestConfiguration
    static class Beans {
        @Bean
        @Primary
        Groups groupLists() {
            return new Groups();
        }
    }

    @Autowired
    private LlmRegistry registry;
    @Autowired
    private LlmModels models;
    @Autowired
    private Groups groups;
    @Autowired
    private UserSettingService userSettings;
    @Autowired
    private JdbcTemplate jdbc;

    private LlmStub cloud;
    private LlmStub inHouse;

    @BeforeEach
    void setUp() throws Exception {
        jdbc.update("DELETE FROM quring_llm_model");
        jdbc.update("DELETE FROM quring_llm_provider");
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type = 'llmProvider'");
        jdbc.update("DELETE FROM quring_deployment_setting WHERE setting_key = 'llm.defaultModel'");
        jdbc.update("DELETE FROM quvi_chat_user_setting WHERE setting_key = 'llmModel'");
        registry.forget();
        groups.lists.clear();
        cloud = new LlmStub();
        inHouse = new LlmStub();
    }

    @AfterEach
    void tearDown() {
        cloud.close();
        inHouse.close();
    }

    @Test
    void aProviderWithNoModelRegisteredGivesItsOwnConnectionAndAGoneOneGivesNone() {
        String voices = registry.createProvider("root", new LlmRegistry.ProviderDraft("Voices", "gemini",
                "https://voices.example/v1beta"), LlmRegistry.CredentialsChange.replaceWith(Map.of("api_key", "k-voices")));

        LlmConfig config = models.providerConfig(voices);
        assertThat(GeminiLive.supports(config)).isTrue();
        assertThat(config.getUrl()).isEqualTo("https://voices.example/v1beta");
        assertThat(config.getApiKey()).isEqualTo("k-voices");

        registry.deleteProvider("root", voices);
        assertThat(models.providerConfig(voices)).isNull();
    }

    @Test
    void aGroupNarrowsTheDeploymentsModelsAndThePersonsPickRunsTheTurn() {
        String cloudProvider = registry.createProvider("root", new LlmRegistry.ProviderDraft("Cloud", "vllm",
                cloud.url()), LlmRegistry.CredentialsChange.replaceWith(Map.of("api_key", "k-cloud")));
        String inHouseProvider = registry.createProvider("root", new LlmRegistry.ProviderDraft("In-house", "vllm",
                inHouse.url()), LlmRegistry.CredentialsChange.KEEP);
        String big = registry.createModel("root", new LlmRegistry.ModelDraft(cloudProvider, "Big", "big-model", null,
                null));
        String small = registry.createModel("root", new LlmRegistry.ModelDraft(inHouseProvider, "Small", "small-model",
                null, null));

        assertThat(models.offeredTo("ana")).extracting(RegisteredModel::id).containsExactly(big, small);
        groups.lists.put("fin", Set.of(small));
        assertThat(models.offeredTo("fin")).extracting(RegisteredModel::id).containsExactly(small);
        // 배포의 기본(먼저 등록한 Big)이 닫힌 사람에게는 열린 것이 기본이다
        assertThat(models.defaultFor("fin")).map(RegisteredModel::id).contains(small);
        assertThat(models.refusesChoice("fin", big)).isTrue();
        assertThat(models.refusesChoice("ana", big)).isFalse();

        // 사람이 고른 모델의 공급자로 턴이 돈다
        call(models.forConversation("ana", small, null, models.deploymentDefault()).get());
        assertThat(inHouse.chatBodies).singleElement().asString().contains("\"small-model\"");
        assertThat(cloud.chatBodies).isEmpty();

        call(models.forConversation("ana", null, null, models.deploymentDefault()).get());
        assertThat(cloud.chatBodies).singleElement().asString().contains("\"big-model\"");
        assertThat(cloud.header("Authorization")).containsExactly("Bearer k-cloud");

        // Group 이 닫은 모델을 골랐던 대화는 열린 것으로 답한다
        call(models.forConversation("fin", big, null, models.deploymentDefault()).get());
        assertThat(cloud.chatBodies).hasSize(1);
        assertThat(inHouse.chatBodies).hasSize(2);
    }

    @Test
    void aConversationWhoseModelItsGroupsDoNotAllowDoesNotOpen() {
        String provider = registry.createProvider("root", new LlmRegistry.ProviderDraft("In-house", "vllm",
                inHouse.url()), LlmRegistry.CredentialsChange.KEEP);
        String big = registry.createModel("root", new LlmRegistry.ModelDraft(provider, "Big", "big-model", null, null));
        String small = registry.createModel("root", new LlmRegistry.ModelDraft(provider, "Small", "small-model", null,
                null));

        groups.lists.put("fin", Set.of(small));
        assertThat(models.refusesConversation("fin", 7L, big)).isTrue();
        assertThat(models.refusesConversation("fin", 7L, "big-model")).as("named by its model name").isTrue();
        assertThat(models.refusesConversation("fin", 7L, small)).isFalse();
        assertThat(models.refusesConversation("fin", 7L, null)).as("the allowed default answers").isFalse();
        assertThat(models.refusesConversation("ana", 7L, big)).as("no Group names a list").isFalse();
        groups.lists.put("nobody", Set.of());
        assertThat(models.refusesConversation("nobody", 7L, null)).as("nothing is left to answer").isTrue();
    }

    @Test
    void aNamedModelIsARegisteredOneForTheSelfRunLoopAndTheOrchestratorsOwnNameForTheOthers() {
        String provider = registry.createProvider("root", new LlmRegistry.ProviderDraft("In-house", "vllm",
                inHouse.url()), LlmRegistry.CredentialsChange.KEEP);
        String big = registry.createModel("root", new LlmRegistry.ModelDraft(provider, "Big", "big-model", null, null));
        String small = registry.createModel("root", new LlmRegistry.ModelDraft(provider, "Small", "small-model", null,
                null));

        assertThat(models.namedModel("ana", null, "native", "big")).isEqualTo(big);
        assertThat(models.namedModel("ana", null, "native", "small-model")).isEqualTo(small);
        assertThat(models.namedModel("ana", null, "claude", " vendor.model-x:1[1m] ")).isEqualTo("vendor.model-x:1[1m]");
        for (String bad : List.of("--dangerously-skip", "two words", "a\nb", big)) {
            assertThatThrownBy(() -> models.namedModel("ana", null, "claude", bad)).as(bad)
                    .isInstanceOf(IllegalArgumentException.class);
        }
        groups.lists.put("fin", Set.of(small));
        assertThatThrownBy(() -> models.namedModel("fin", null, "native", "Big"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> models.namedModel("fin", null, "codex", "vendor-model"))
                .as("a Group that lists models closes every other name").isInstanceOf(IllegalArgumentException.class);
        assertThat(models.namedModel("fin", null, "codex", "small-model")).isEqualTo("small-model");
        assertThatThrownBy(() -> LlmModels.namedEffort("claude", "none")).isInstanceOf(IllegalArgumentException.class);
        assertThat(LlmModels.namedEffort("codex", "None")).isEqualTo("none");
    }

    @Test
    void aPickNoLongerOpenAnswersWithTheDefaultAndComesBackWhenReopened() {
        String provider = registry.createProvider("root", new LlmRegistry.ProviderDraft("In-house", "vllm",
                inHouse.url()), LlmRegistry.CredentialsChange.KEEP);
        String first = registry.createModel("root", new LlmRegistry.ModelDraft(provider, "First", "first-model", null,
                null));
        String second = registry.createModel("root", new LlmRegistry.ModelDraft(provider, "Second", "second-model",
                null, null));
        userSettings.save(new PersonKey("ana"), Map.of(UserSettingService.LLM_MODEL, second));
        assertThat(models.accountDefault("ana")).map(RegisteredModel::id).contains(second);

        groups.lists.put("ana", Set.of(first));
        assertThat(models.accountDefault("ana")).isEmpty();
        call(models.forPerson("ana", models.deploymentDefault()).get());
        assertThat(inHouse.chatBodies.get(0)).contains("\"first-model\"");

        groups.lists.remove("ana");
        assertThat(models.accountDefault("ana")).map(RegisteredModel::id).contains(second);
        call(models.forPerson("ana", models.deploymentDefault()).get());
        assertThat(inHouse.chatBodies.get(1)).contains("\"second-model\"");
    }

    @Test
    void aPickWhoseRegistrationWasDeletedAnswersWithTheDefaultAndAnUnregisteredNameIsStillCarried() {
        String kept = registry.createProvider("root", new LlmRegistry.ProviderDraft("Cloud", "vllm", cloud.url()),
                LlmRegistry.CredentialsChange.KEEP);
        String gone = registry.createProvider("root", new LlmRegistry.ProviderDraft("In-house", "vllm",
                inHouse.url()), LlmRegistry.CredentialsChange.KEEP);
        registry.createModel("root", new LlmRegistry.ModelDraft(kept, "First", "first-model", null, null));
        String second = registry.createModel("root", new LlmRegistry.ModelDraft(kept, "Second", "second-model", null,
                null));
        String third = registry.createModel("root", new LlmRegistry.ModelDraft(gone, "Third", "third-model", null,
                null));

        registry.deleteModel("root", second);
        registry.deleteProvider("root", gone);
        for (String deleted : List.of(second, third)) {
            call(models.forConversation("ana", deleted, null, models.deploymentDefault()).get());
        }
        assertThat(cloud.chatBodies).hasSize(2).allSatisfy(body -> assertThat(body).contains("\"first-model\"")
                .doesNotContain(second, third));
        assertThat(inHouse.chatBodies).isEmpty();

        call(models.forConversation("ana", "unregistered-model", null, models.deploymentDefault()).get());
        assertThat(cloud.chatBodies.get(2)).contains("\"unregistered-model\"");
    }

    @Test
    void credentialsAreSealedAndAChangedRegistrationReachesTheNextCall() {
        String provider = registry.createProvider("root", new LlmRegistry.ProviderDraft("Cloud", "vllm", cloud.url()),
                LlmRegistry.CredentialsChange.replaceWith(Map.of("api_key", "k-first-41a")));
        registry.createModel("root", new LlmRegistry.ModelDraft(provider, "Big", "big-model", null, null));

        List<String> stored = jdbc.queryForList("SELECT content FROM quring_text_store"
                + " WHERE entity_type = 'llmProvider' AND entity_id = ?", String.class, provider);
        assertThat(stored).singleElement().asString().startsWith(AtRestCipher.MARKER).doesNotContain("k-first-41a");

        LlmClient before = models.deploymentDefault().get();
        call(before);
        registry.updateProvider("root", provider, new LlmRegistry.ProviderDraft("Cloud", "vllm", cloud.url()),
                LlmRegistry.CredentialsChange.replaceWith(Map.of("api_key", "k-second-41a")));
        call(models.deploymentDefault().get());

        assertThat(cloud.header("Authorization")).containsExactly("Bearer k-first-41a", "Bearer k-second-41a");
    }

    @Test
    void aWebSearchOnAnotherProviderUsesTheRegisteredProviderOfThatKindWithItsSealedKey() {
        assertThat(models.searchConfig("claude", "search-model")).as("nothing registered").isNull();

        String claude = registry.createProvider("root", new LlmRegistry.ProviderDraft("Claude", "claude",
                "https://claude.example/v1/messages"),
                LlmRegistry.CredentialsChange.replaceWith(Map.of("api_key", "k-search-41a")));
        registry.createProvider("root", new LlmRegistry.ProviderDraft("OpenAI", "gpt", "https://openai.example/v1"),
                LlmRegistry.CredentialsChange.replaceWith(Map.of("api_key", "k-openai-41a")));

        assertThat(models.searchConfig("claude", "search-model")).satisfies(config -> {
            assertThat(config.getApiKey()).isEqualTo("k-search-41a");
            assertThat(config.getModelName()).isEqualTo("search-model");
        });
        assertThat(models.searchConfig("claude", null)).as("no model named and none registered").isNull();
        assertThat(models.searchConfig("gemini", "search-model")).as("no provider of that kind").isNull();
        assertThat(models.searchConfig("openai", "search-model").getApiKey()).as("openai is the gpt kind")
                .isEqualTo("k-openai-41a");

        registry.createModel("root", new LlmRegistry.ModelDraft(claude, "Claude", "claude-x", null, null));
        assertThat(models.searchConfig("claude", null).getModelName()).isEqualTo("claude-x");
    }

    @Test
    void withNoModelRegisteredATurnFailsTellingASystemAdminToRegisterOne() {
        assertThatThrownBy(() -> models.deploymentDefault().get()).isInstanceOf(NoModelException.class)
                .hasMessageContaining("System Admin").hasMessageContaining("Settings > LLM");
        assertThatThrownBy(() -> models.choose("ana", null)).isInstanceOf(NoModelException.class)
                .hasMessageContaining("Settings > LLM");
    }

    private static void call(LlmClient client) {
        try {
            client.callLLM("test", LlmRequest.ofUser("hi"), null, null).join();
        } catch (RuntimeException expected) {
            // stub 은 거절로 답한다 — 어느 공급자에 무엇이 갔는지만 본다
        }
    }
}
