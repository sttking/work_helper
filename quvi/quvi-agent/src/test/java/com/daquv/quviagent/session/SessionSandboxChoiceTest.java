package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonMcpTokens;
import com.daquv.quviagent.identity.PersonRuns;
import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.sandbox.SandboxProfiles;
import com.daquv.quviagent.store.SessionStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * invariant — a conversation's sandbox profile is picked by the person who made it, by a name a System Admin registered,
 * and only where the deployment runs a sandbox container; a participant who did not make it, or a person outside it, can
 * not change it; the screen's list for a person names the profiles and what they are for, never an image or a variable.
 *
 * Rule: SBX-I15
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "test.mcp-server.url=http://127.0.0.1:1/mcp", "test.llm.model-type=vllm", "test.llm.model=test-model",
        "quvi.agent.sandbox.tier=container", "quvi.agent.sandbox.docker=/nonexistent/docker",
        "quvi.agent.sandbox.user=1000:1000"})
class SessionSandboxChoiceTest {

    @TestConfiguration
    static class Beans {
        @Bean
        @Primary
        IdentityVerifier testIdentityVerifier() {
            return TestPeople.verifier();
        }

        @Bean
        @Primary
        PersonRuns testPersonRuns() {
            return TestPeople.runs();
        }

        @Bean
        @Primary
        PersonMcpTokens testPersonMcpTokens() {
            return TestPeople.mcpTokens();
        }

        @Bean
        @Primary
        StubAdapter stubAdapter(SessionStore store) {
            return new StubAdapter(store);
        }
    }

    private static final String ADA = "Bearer https://idp.example/realm|ada";
    private static final String BOB = "Bearer https://idp.example/realm|bob";
    private static final String ROOT = "Bearer https://idp.example/realm|root";
    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    private int port;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private SandboxProfiles profiles;

    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void clean() {
        for (String t : new String[] {"quring_audit_log", "quring_text_store", "quring_node", "quring_event",
                "quring_session_member", "quring_generation", "quring_workflow", "quring_session",
                "quring_sandbox_profile_choice", "quring_sandbox_profile_env", "quring_sandbox_profile"}) {
            jdbc.update("DELETE FROM " + t);
        }
        TestPermissions.clear(jdbc);
        TestPermissions.account(jdbc, "ada");
        TestPermissions.account(jdbc, "bob");
        TestPermissions.account(jdbc, "root");
        TestPermissions.role(jdbc, "root", "SYSTEM_ADMIN");
    }

    private record Reply(int status, JsonNode body) {
    }

    private Reply call(String method, String path, String auth, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Authorization", auth);
        if ("POST".equals(method)) {
            request.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body));
        } else {
            request.GET();
        }
        HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        return new Reply(response.statusCode(), response.body().isBlank() ? null : JSON.readTree(response.body()));
    }

    private String session(String auth) throws Exception {
        return call("POST", "/api/sessions", auth, "{\"clientRequestId\":\"r-" + System.nanoTime() + "\"}").body()
                .path("id").asText();
    }

    @Test
    void onlyTheOwnerPicksAndOnlyByARegisteredNameAndAPersonSeesNoImage() throws Exception {
        assertThat(call("POST", "/api/admin/sandbox-profiles", ADA,
                "{\"name\":\"java\",\"image\":\"acme/java:1\"}").status()).isEqualTo(403);
        Reply made = call("POST", "/api/admin/sandbox-profiles", ROOT,
                "{\"name\":\"java\",\"description\":\"JVM builds\",\"image\":\"acme/java:1\",\"env\":{\"A\":\"1\"}}");
        assertThat(made.status()).isEqualTo(200);
        String id = session(ADA);

        Reply seen = call("GET", "/api/sessions/" + id + "/sandbox", ADA, null);
        assertThat(seen.status()).isEqualTo(200);
        assertThat(seen.body().path("profiles").get(0).path("name").asText()).isEqualTo("java");
        assertThat(seen.body().toString()).doesNotContain("acme/java").doesNotContain("\"A\"");
        assertThat(seen.body().has("chosen")).isFalse();

        assertThat(call("POST", "/api/sessions/" + id + "/sandbox", ADA, "{\"name\":\"nope\"}").status()).isEqualTo(400);
        assertThat(call("POST", "/api/sessions/" + id + "/sandbox", BOB, "{\"name\":\"java\"}").status()).isEqualTo(404);
        assertThat(profiles.profileOf(id)).isEmpty();

        Reply chosen = call("POST", "/api/sessions/" + id + "/sandbox", ADA, "{\"name\":\"java\"}");
        assertThat(chosen.status()).isEqualTo(200);
        assertThat(chosen.body().path("chosen").asText()).isEqualTo("java");
        assertThat(profiles.profileOf(id)).get().extracting(p -> p.image()).isEqualTo("acme/java:1");

        assertThat(call("POST", "/api/sessions/" + id + "/sandbox", ADA, "{}").status()).isEqualTo(200);
        assertThat(profiles.profileOf(id)).isEmpty();
    }
}
