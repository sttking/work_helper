package com.daquv.quviagent.llm.vertex;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Date;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.llm.auth.ApplicationDefaultCredentials;
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.config.LlmCredentialsLoader;
import com.daquv.quviagent.llm.config.LlmCredentialsLoader.LlmCredentials;
import com.daquv.quviagent.llm.gemini.GeminiClient;
import com.daquv.quviagent.support.JsonMappers;
import com.google.auth.oauth2.AccessToken;
import com.google.auth.oauth2.GoogleCredentials;

/**
 * Purpose: invariant — the server's own account (ADC) issues the Vertex AI token only when the key-file entry says
 * {@code "type": "adc"} with a {@code project}; that project goes into the URL, and nothing else falls back to it.
 *
 * Rule: LLM-A3
 */
class VertexApplicationDefaultCredentialsTest {

    private static final LlmHttpTransport TX = new LlmHttpTransport();

    @TempDir
    Path dir;

    private LlmCredentials load(String provider, Map<String, Object> entry) {
        return LlmCredentialsLoader.fromEntry(entry, provider);
    }

    private static LlmConfig vertexConfig(LlmCredentials creds) {
        return LlmConfig.builder()
                .url("").modelName("google/gemini-2.5-flash").modelType("vertex").temperature(0.1).maxTokens(1000)
                .jsonKeyFile(creds.getJsonKeyFile())
                .applicationDefaultCredentials(creds.isApplicationDefaultCredentials())
                .googleCloudProject(creds.getGoogleCloudProject())
                .vertexLocation(creds.getVertexLocation())
                .build();
    }

    private static GoogleCredentials tokenOnly(String token) {
        return GoogleCredentials.create(new AccessToken(token, new Date(System.currentTimeMillis() + 3_600_000)));
    }

    @Test
    void adcEntryWithProjectIssuesTheTokenFromTheServerAccountAndPutsTheProjectInTheUrl() throws IOException {
        LlmCredentials creds = load("vertex", Map.of("type", "adc", "project", "proj-a", "location", "us-central1"));
        LlmConfig config = vertexConfig(creds);
        assertThat(config.getAuthType()).isEqualTo(LlmConfig.AuthType.ADC);

        VertexClient client = new VertexClient(config, TX, VertexCredentialsProvider.applicationDefault(
                () -> tokenOnly("server-account-token"), config.getGoogleCloudProject()));

        assertThat(client.buildRequestUrl()).isEqualTo("https://us-central1-aiplatform.googleapis.com/v1/projects/proj-a"
                + "/locations/us-central1/endpoints/openapi/chat/completions");
        assertThat(client.buildHeaders(false)).containsEntry("Authorization", "Bearer server-account-token");
    }

    @Test
    void adcEntryWithoutProjectHasNoCredentials() throws IOException {
        LlmCredentials creds = load("vertex", Map.of("type", "adc", "location", "us-central1"));

        assertThat(creds.isApplicationDefaultCredentials()).isFalse();
        assertThat(vertexConfig(creds).getAuthType()).isEqualTo(LlmConfig.AuthType.NONE);
    }

    @Test
    void adcIsNotAcceptedForAProviderThatDoesNotGoToVertexAi() throws IOException {
        LlmCredentials creds = load("openai", Map.of("type", "adc", "project", "proj-a"));

        assertThat(creds.isApplicationDefaultCredentials()).isFalse();
    }

    @Test
    void keyFileEntryNeverConsultsTheServerAccount() throws IOException {
        LlmCredentials creds = load("vertex", Map.of("json_key_file", "/missing/sa.json", "location", "us-central1"));

        assertThat(creds.isApplicationDefaultCredentials()).isFalse();
        assertThat(vertexConfig(creds).getAuthType()).isEqualTo(LlmConfig.AuthType.SERVICE_ACCOUNT);
    }

    @Test
    void missingProjectFailsBeforeLookingForTheServerAccount() {
        AtomicInteger lookups = new AtomicInteger();
        ApplicationDefaultCredentials.Source source = () -> {
            lookups.incrementAndGet();
            return tokenOnly("t");
        };

        assertThatThrownBy(() -> VertexCredentialsProvider.applicationDefault(source, "").projectId())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("project");
        assertThat(lookups).hasValue(0);
    }

    @Test
    void lookupFailureDoesNotCarryItsCauseIntoTheMessage() {
        ApplicationDefaultCredentials.Source source = () -> {
            throw new IOException("/var/run/secret/path-from-the-host");
        };

        assertThatThrownBy(() -> VertexCredentialsProvider.applicationDefault(source, "proj-a").accessToken())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining("/var/run");
    }

    @Test
    void geminiAdcEntryWithoutProjectIsRefusedWhenTheClientIsBuilt() {
        LlmConfig config = LlmConfig.builder()
                .url("").modelName("gemini-2.5-flash").modelType("gemini").temperature(0.1).maxTokens(1000)
                .applicationDefaultCredentials(true).googleCloudProject("")
                .build();

        assertThatThrownBy(() -> new GeminiClient(config, TX))
                .hasMessageContaining("Google Cloud project");
    }

    @Test
    void geminiAdcEntryGoesThroughTheVertexAiPath() throws IOException {
        LlmCredentials creds = load("gemini", Map.of("type", "adc", "project", "proj-a"));
        LlmConfig config = LlmConfig.builder()
                .url("").modelName("gemini-2.5-flash").modelType("gemini").temperature(0.1).maxTokens(1000)
                .applicationDefaultCredentials(creds.isApplicationDefaultCredentials())
                .googleCloudProject(creds.getGoogleCloudProject())
                .build();

        assertThat(config.usesGoogleCloudCredentials()).isTrue();
        assertThat(new GeminiClient(config, TX).supportsDecisions()).isFalse();
    }
}
