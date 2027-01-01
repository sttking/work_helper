package com.daquv.quviagent.llmsetting;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * A test that needs a default model names it with {@code test.llm.model-type} and {@code test.llm.model}; it is
 * registered the way a System Admin's screen would, and only while nothing is registered (contexts share a database).
 */
@Component
@ConditionalOnProperty("test.llm.model")
class TestModelRegistration implements ApplicationRunner {

    private final LlmRegistry registry;
    private final String modelType;
    private final String model;

    TestModelRegistration(LlmRegistry registry, @Value("${test.llm.model-type:vllm}") String modelType,
                          @Value("${test.llm.model}") String model) {
        this.registry = registry;
        this.modelType = modelType;
        this.model = model;
    }

    @Override
    public void run(ApplicationArguments args) {
        registry.forget();
        if (!registry.current().providers().isEmpty()) {
            return;
        }
        String provider = registry.createProvider("test", new LlmRegistry.ProviderDraft(modelType, modelType, null),
                LlmRegistry.CredentialsChange.KEEP);
        registry.createModel("test", new LlmRegistry.ModelDraft(provider, model, model, null, null));
    }
}
