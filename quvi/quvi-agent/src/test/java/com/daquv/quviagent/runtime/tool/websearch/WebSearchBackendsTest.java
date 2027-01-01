package com.daquv.quviagent.runtime.tool.websearch;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.function.BiFunction;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.config.LlmSettings;
import com.daquv.quviagent.llm.config.RegisteredCredentials;

/**
 * invariant — web search stands only for a backend this build knows: off, an unknown value, an MCP backend that names no
 * tool, or a provider other than the language model's with no registered provider of that kind all leave it off; the
 * language model's own provider, or any provider behind a gateway, borrows the language model connection and needs no
 * registration of its own.
 *
 * Rule: WS-I2, WS-I3
 */
class WebSearchBackendsTest {

    private static final BiFunction<String, String, LlmConfig> NONE = (kind, model) -> null;

    private static WebSearchChoice choice(String backend, String mcpTool) {
        return new WebSearchChoice(backend, null, mcpTool);
    }

    @Test
    void offUnknownOrAnMcpBackendWithoutAToolDoesNotStand() {
        assertThat(WebSearchBackends.stands(WebSearchChoice.OFF, "vllm", NONE)).isFalse();
        assertThat(WebSearchBackends.stands(choice("  ", null), "vllm", NONE)).isFalse();
        assertThat(WebSearchBackends.stands(choice("bing", null), "vllm", NONE)).isFalse();
        assertThat(WebSearchBackends.stands(choice("mcp", null), "vllm", NONE)).isFalse();
        assertThat(WebSearchBackends.stands(choice("MCP", "search"), "vllm", NONE)).isTrue();
    }

    @Test
    void theSameProviderOrAGatewayNeedsNoRegistrationOfItsOwn() {
        assertThat(WebSearchBackends.stands(choice("openai", null), "gpt", NONE)).isTrue();
        assertThat(WebSearchBackends.stands(choice("Claude", null), "vllm", NONE)).isTrue();
    }

    @Test
    void anotherProviderStandsOnlyWithARegisteredProviderOfItsKind() {
        LlmConfig openai = RegisteredCredentials.config(LlmSettings.builder().llmModelType("gpt")
                .llmUrl("https://api.example.com/v1").llmModelName("search-model").build(),
                "{\"credentials\":{\"openai\":{\"api_key\":\"k\"}}}");
        BiFunction<String, String, LlmConfig> registered = (kind, model) -> "openai".equals(kind) ? openai : null;

        assertThat(WebSearchBackends.stands(choice("openai", null), "claude", NONE)).isFalse();
        assertThat(WebSearchBackends.stands(choice("gemini", null), "claude", registered)).isFalse();
        assertThat(WebSearchBackends.stands(choice("openai", null), "claude", registered)).isTrue();
    }

    @Test
    void theChoiceIsReadOnEveryTurn() throws Exception {
        WebSearchChoice[] current = {WebSearchChoice.OFF};
        WebSearch webSearch = WebSearchBackends.deployment(() -> current[0], () -> "vllm", NONE, () -> null);

        assertThat(webSearch.on()).isFalse();
        assertThat(webSearch.backend(null, "w")).isNull();
        current[0] = choice("mcp", "search");
        assertThat(webSearch.on()).isTrue();
        assertThat(webSearch.mcpTool()).isEqualTo("search");
        assertThat(webSearch.backend(null, "w")).isInstanceOf(McpWebSearchBackend.class);
    }
}
