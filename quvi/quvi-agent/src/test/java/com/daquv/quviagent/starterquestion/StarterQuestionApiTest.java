package com.daquv.quviagent.starterquestion;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.apps.AppPermissions;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonMcpTokens;
import com.daquv.quviagent.identity.PersonRuns;
import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.permission.TestPermissions;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * invariant — an empty conversation offers the starters of the apps on the person's rail, in the order written and a
 * wording once; an app that is not on the rail — its roles are not the person's, or its condition is one this server does
 * not know — adds nothing. An app's list holds at most ten, each at most 200 characters and each wording once, and is
 * refused whole beyond them.
 *
 * Rule: QAP-C2
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "test.llm.model-type=vllm",
        "test.llm.model=test-model"})
class StarterQuestionApiTest {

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
    }

    private static final String ADA = "Bearer https://idp.example/realm|ada";
    private static final String BOB = "Bearer https://idp.example/realm|bob";
    private static final String ROOT = "Bearer https://idp.example/realm|root";
    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    private int port;
    @Autowired
    private JdbcTemplate jdbc;

    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM quring_audit_log");
        jdbc.update("DELETE FROM quring_app");
        jdbc.update("DELETE FROM quring_app_bundle");
        jdbc.update("DELETE FROM quring_text_store");
        jdbc.update("DELETE FROM quring_session_member");
        jdbc.update("DELETE FROM quring_session");
        TestPermissions.clear(jdbc);
        TestPermissions.grant(jdbc, TestPeople.idOf(ROOT), AppPermissions.APP_PUBLISH);
        TestPermissions.account(jdbc, TestPeople.idOf(ADA));
        TestPermissions.account(jdbc, TestPeople.idOf(BOB));
    }

    private record Reply(int status, JsonNode body) {
    }

    private Reply call(String method, String path, String auth, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
        if (auth != null) {
            request.header("Authorization", auth);
        }
        if ("POST".equals(method)) {
            request.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body));
        } else {
            request.GET();
        }
        HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        return new Reply(response.statusCode(), response.body().isBlank() ? null : JSON.readTree(response.body()));
    }

    private List<String> offered(String auth) throws Exception {
        Reply reply = call("GET", "/api/starter-questions", auth, null);
        assertThat(reply.status()).as(String.valueOf(reply.body())).isEqualTo(200);
        assertThat(reply.body().path("redrawable").asBoolean(true)).isFalse();
        List<String> out = new ArrayList<>();
        reply.body().path("questions").forEach(q -> out.add(q.path("question").asText()));
        return out;
    }

    @Test
    void readingNeedsAnIdentity() throws Exception {
        Reply reply = call("GET", "/api/starter-questions", null, null);

        assertThat(reply.status()).isEqualTo(401);
        assertThat(reply.body().path("code").asText()).isEqualTo("auth.required");
    }

    private Reply publish(String id, String starters, String needs) throws Exception {
        return call("POST", "/api/apps", ROOT, "{\"id\":\"" + id + "\",\"name\":\"" + id + "\","
                + (needs == null ? "" : "\"needs\":" + needs + ",")
                + (starters == null ? "" : "\"starters\":" + starters + ",") + "\"files\":{\"index.html\":\"<p>hi</p>\"}}");
    }

    private List<String> visibleAppIds(String auth) throws Exception {
        List<String> ids = new ArrayList<>();
        call("GET", "/api/apps", auth, null).body().path("items").forEach(a -> ids.add(a.path("id").asText()));
        return ids;
    }

    @Test
    void anAppsStartersAreOfferedOnlyWhileTheAppIsVisibleToThePerson() throws Exception {
        assertThat(publish("sales", "[\"  sales question \",\"shared\"]", null).status()).isEqualTo(200);
        // 이 서버가 모르는 보임 조건의 앱은 앱 칸에 오르지 않으므로 그 문장도 아무에게나 새지 않는다.
        assertThat(publish("hidden", "[\"hidden question\"]", "{\"role\":\"x\"}").status()).isEqualTo(200);

        // 앱 칸에 오른 앱과 그 앱들이 보탠 문장이 사람마다 같은 판정이다.
        for (String person : List.of(ADA, BOB)) {
            assertThat(visibleAppIds(person)).as("the rail").containsExactly("sales");
            assertThat(offered(person)).containsExactly("sales question", "shared");
        }

        assertThat(call("POST", "/api/apps/sales", ROOT, "{\"name\":\"Sales\",\"starters\":[\"second\"],"
                + "\"files\":{\"index.html\":\"v2\"}}").status()).isEqualTo(200);
        assertThat(offered(ADA)).containsExactly("second");

        assertThat(call("POST", "/api/apps/sales", ROOT, "{\"name\":\"Sales\",\"files\":{\"index.html\":\"v3\"}}")
                .status()).isEqualTo(200);
        assertThat(offered(ADA)).as("an app without starters adds nothing").isEmpty();

        assertThat(call("POST", "/api/apps/sales/delete", ROOT, "{}").status()).isEqualTo(204);
        assertThat(offered(ADA)).as("a removed app").isEmpty();
    }

    @Test
    void anAppsStartersFollowTheRolesThatListTheApp() throws Exception {
        TestPermissions.role(jdbc, TestPeople.idOf(ADA), "AUDITOR");
        assertThat(publish("audit", "[\"audit question\"]", "{\"anyRole\":[\"AUDITOR\",\"UNIVERSE_ADMIN\"]}").status())
                .isEqualTo(200);
        assertThat(publish("nobody", "[\"nobody question\"]", "{\"anyRole\":[\"auditor\"]}").status()).isEqualTo(200);

        assertThat(visibleAppIds(ADA)).containsExactly("audit");
        assertThat(offered(ADA)).containsExactly("audit question");
        assertThat(visibleAppIds(BOB)).isEmpty();
        assertThat(offered(BOB)).isEmpty();
    }

    @Test
    void anAppsStartersHaveTheirLimitsAndAreRefusedWholeBeyondThem() throws Exception {
        String eleven = IntStream.range(0, 11).mapToObj(i -> "\"q" + i + "\"").collect(Collectors.joining(","));
        String ten = IntStream.range(0, 10).mapToObj(i -> "\"q" + i + "\"").collect(Collectors.joining(","));

        assertThat(publish("a", "[" + eleven + "]", null).status()).isEqualTo(400);
        assertThat(publish("a", "[\"" + "x".repeat(201) + "\"]", null).status()).isEqualTo(400);
        assertThat(publish("a", "[\"same\",\" same \"]", null).status()).isEqualTo(400);
        assertThat(publish("a", "[\" \"]", null).status()).isEqualTo(400);
        assertThat(publish("a", "[1]", null).status()).isEqualTo(400);
        assertThat(publish("a", "\"one\"", null).status()).isEqualTo(400);
        assertThat(visibleAppIds(ADA)).as("a refused body stores nothing").isEmpty();

        assertThat(publish("a", "[" + ten + "]", null).status()).isEqualTo(200);
        assertThat(offered(ADA)).hasSize(10);
    }
}
