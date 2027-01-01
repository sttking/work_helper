package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.identity.PersonMcpTokens;
import com.daquv.quviagent.identity.PersonRuns;
import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.settings.UserSettingService;
import com.daquv.quviagent.store.OtherInstance;
import com.daquv.quviagent.store.SessionStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * invariant — a conversation runs on the model and effort it chose: what it opened with or chose later between turns
 * reaches its turns, the person's account choice only starts a conversation that named none, an effort outside the four
 * steps is refused, and a turn runs on the choice the database holds even when another instance changed it. A
 * conversation takes new turns only while its person reaches its Universe.
 *
 * Rule: PID-I30
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "test.mcp-server.url=http://127.0.0.1:1/mcp", "test.llm.model-type=vllm",
        "test.llm.model=test-model"})
class SessionModelChoiceTest {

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
    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    private int port;
    @Autowired
    private StubAdapter adapter;
    @Autowired
    private SessionStore store;
    @Autowired
    private ApplicationContext context;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private UserSettingService userSettings;

    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void clean() {
        adapter.drain();
        jdbc.update("DELETE FROM quring_audit_log");
        jdbc.update("DELETE FROM quring_text_store");
        jdbc.update("DELETE FROM quring_node");
        jdbc.update("DELETE FROM quring_event");
        jdbc.update("DELETE FROM quring_session_member");
        jdbc.update("DELETE FROM quring_generation");
        jdbc.update("DELETE FROM quring_workflow");
        jdbc.update("DELETE FROM quring_session");
        jdbc.update("DELETE FROM quvi_chat_user_setting");
        TestPermissions.clear(jdbc);
        TestPermissions.account(jdbc, ownerOf(ADA));
    }

    // ===== 호출 도우미 =====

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

    private Reply get(String path, String auth) throws Exception {
        return call("GET", path, auth, null);
    }

    private Reply post(String path, String auth, String body) throws Exception {
        return call("POST", path, auth, body);
    }

    private Reply open(String auth, String chosen) throws Exception {
        return post("/api/sessions", auth, "{" + (chosen == null ? "" : chosen + ",") + "\"clientRequestId\":\"r-"
                + System.nanoTime() + "\"}");
    }

    private static String ownerOf(String auth) {
        return TestPeople.idOf(auth);
    }

    // ===== 모델·effort =====

    @Test
    void theModelAndEffortAConversationChoseReachTheAdapterAndAnEffortOutsideTheFourStepsIsRefused() throws Exception {
        assertThat(open(ADA, "\"effort\":\"max\"").status()).isEqualTo(400);
        String id = open(ADA, "\"model\":\"m-2\",\"effort\":\"High\"").body().path("id").asText();

        OpenRequest opened = adapter.opened.stream().filter(r -> r.sessionId().equals(id)).findFirst().orElseThrow();
        assertThat(opened.setup().model()).isEqualTo("m-2");
        assertThat(opened.setup().effort()).isEqualTo("high");
        assertThat(store.chosen(id)).isEqualTo(new SessionStore.Chosen("m-2", "high"));
    }

    @Test
    void theSessionSaysWhatItChoseAndNothingWhenItChoseNoneAndAChoiceReplacesBoth() throws Exception {
        Reply plain = open(ADA, null);
        Reply low = open(ADA, "\"effort\":\"low\"");
        String id = low.body().path("id").asText();

        assertThat(plain.body().has("effort")).isFalse();
        assertThat(plain.body().has("model")).isFalse();
        assertThat(get("/api/sessions/" + plain.body().path("id").asText(), ADA).body().has("effort")).isFalse();
        assertThat(low.body().path("effort").asText()).isEqualTo("low");

        assertThat(post("/api/sessions/" + id + "/model", ADA, "{\"model\":\"m-3\",\"effort\":\"high\"}").status())
                .isEqualTo(200);
        JsonNode chosen = get("/api/sessions/" + id, ADA).body();
        assertThat(chosen.path("effort").asText()).isEqualTo("high");
        assertThat(chosen.path("model").asText()).isEqualTo("m-3");

        assertThat(post("/api/sessions/" + id + "/model", ADA, "{\"effort\":\"low\"}").status()).isEqualTo(200);
        JsonNode replaced = get("/api/sessions/" + id, ADA).body();
        assertThat(replaced.path("effort").asText()).isEqualTo("low");
        assertThat(replaced.has("model")).as("an absent field means the conversation chooses none").isFalse();

        assertThat(post("/api/sessions/" + id + "/model", BOB, "{}").status()).as("not the person who made it")
                .isIn(403, 404);
        assertThat(post("/api/sessions/" + id + "/model", ADA, "{\"effort\":\"max\"}").status()).isEqualTo(400);
    }

    @Test
    void theAccountChoiceStartsANewSessionOnlyWhenTheRequestNamesNone() throws Exception {
        userSettings.save(new PersonKey(ownerOf(ADA)), Map.of(UserSettingService.EFFORT, "medium"));

        Reply none = open(ADA, null);
        Reply named = open(ADA, "\"effort\":\"low\"");
        Reply modelOnly = open(ADA, "\"model\":\"m1\"");
        Reply bob = open(BOB, null);

        assertThat(none.body().path("effort").asText()).isEqualTo("medium");
        assertThat(named.body().path("effort").asText()).as("the request's effort wins").isEqualTo("low");
        assertThat(modelOnly.body().path("effort").asText()).isEqualTo("medium");
        assertThat(modelOnly.body().path("model").asText()).isEqualTo("m1");
        assertThat(bob.body().has("effort")).as("another person's account is not read").isFalse();

        String id = named.body().path("id").asText();
        assertThat(post("/api/sessions/" + id + "/model", ADA, "{}").status()).isEqualTo(200);
        assertThat(get("/api/sessions/" + id, ADA).body().has("effort"))
                .as("a later choice carries what the person chose; the account effort only starts a session")
                .isFalse();
    }

    @Test
    void theEffortAConversationChoosesLaterReachesItsNextTurn() throws Exception {
        String id = open(ADA, "\"effort\":\"low\"").body().path("id").asText();
        assertThat(post("/api/sessions/" + id + "/messages", ADA, "{\"text\":\"one\"}").status()).isEqualTo(200);
        adapter.step(10);
        waitFor(() -> "idle".equals(state(id)));

        assertThat(post("/api/sessions/" + id + "/model", ADA, "{\"effort\":\"high\"}").status()).isEqualTo(200);
        int openedBefore = adapter.opened.size();
        assertThat(post("/api/sessions/" + id + "/messages", ADA, "{\"text\":\"two\"}").status()).isEqualTo(200);
        adapter.step(10);
        waitFor(() -> "idle".equals(state(id)));

        assertThat(adapter.opened).hasSize(openedBefore + 1);
        assertThat(adapter.opened.get(openedBefore).setup().effort()).isEqualTo("high");
    }

    // ===== Universe =====

    @Test
    void aConversationTakesNewTurnsOnlyWhileItsPersonReachesItsUniverse() throws Exception {
        GroupRows.clear(jdbc);
        long seven = GroupRows.reach(jdbc, ownerOf(ADA), 7);
        String id = open(ADA, null).body().path("id").asText();
        assertThat(store.universe(id)).contains(7L);

        // 그 Universe 에 닿는 동안은 받는다.
        assertThat(post("/api/sessions/" + id + "/messages", ADA, "{\"text\":\"hi\"}").status()).isEqualTo(200);
        waitFor(() -> count("SELECT COUNT(*) FROM quring_workflow WHERE session_id = ?", id) == 1);

        // 그 Universe 에 닿는 Group 을 떠나면 새 턴은 서지 않고, 대화와 기록은 그대로다.
        GroupRows.leave(jdbc, seven, ownerOf(ADA));
        long eight = GroupRows.reach(jdbc, ownerOf(ADA), 8);
        Reply refused = post("/api/sessions/" + id + "/messages", ADA, "{\"text\":\"again\"}");
        assertThat(refused.status()).isEqualTo(409);
        assertThat(refused.body().path("code").asText()).isEqualTo("session.universeChanged");
        assertThat(count("SELECT COUNT(*) FROM quring_workflow WHERE session_id = ?", id)).isEqualTo(1);
        assertThat(get("/api/sessions/" + id, ADA).status()).isEqualTo(200);

        // Universe 에 서지 않은 대화는 누구의 턴이든 받는다.
        GroupRows.leave(jdbc, eight, ownerOf(ADA));
        String open = open(ADA, null).body().path("id").asText();
        assertThat(store.universe(open)).isEmpty();
        GroupRows.reach(jdbc, ownerOf(ADA), 9);
        assertThat(post("/api/sessions/" + open + "/messages", ADA, "{\"text\":\"hi\"}").status()).isEqualTo(200);
    }

    // ===== 이중화 =====

    @Test
    void aTurnRunsOnTheChoiceAnotherInstanceStoredNotOnTheOneThisInstanceOpenedWith() throws Exception {
        String first = open(ADA, "\"effort\":\"low\"").body().path("id").asText();
        assertThat(post("/api/sessions/" + first + "/messages", ADA, "{\"text\":\"one\"}").status()).isEqualTo(200);
        adapter.step(10);
        waitFor(() -> "idle".equals(state(first)));

        // 다른 인스턴스가 고름을 바꾼다: 저장소만 바뀌고 이 인스턴스의 열린 세션은 그대로다.
        assertThat(OtherInstance.named(context, "instance-b").choose(first, new SessionStore.Chosen("m-9", "high")))
                .isTrue();
        int openedBefore = adapter.opened.size();

        assertThat(post("/api/sessions/" + first + "/messages", ADA, "{\"text\":\"two\"}").status()).isEqualTo(200);
        adapter.step(10);
        waitFor(() -> "idle".equals(state(first)));

        assertThat(adapter.opened).hasSize(openedBefore + 1);
        assertThat(adapter.opened.get(openedBefore).sessionId()).isEqualTo(first);
        assertThat(adapter.opened.get(openedBefore).setup().model()).isEqualTo("m-9");
        assertThat(adapter.opened.get(openedBefore).setup().effort()).isEqualTo("high");

        // 고름이 그대로면 다음 턴은 세션을 다시 열지 않는다.
        assertThat(post("/api/sessions/" + first + "/messages", ADA, "{\"text\":\"three\"}").status()).isEqualTo(200);
        adapter.step(10);
        waitFor(() -> "idle".equals(state(first)));
        assertThat(adapter.opened).hasSize(openedBefore + 1);
    }

    private String state(String sessionId) {
        try {
            return get("/api/sessions/" + sessionId, ADA).body().path("state").asText();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private int count(String sql, Object... args) {
        Integer n = jdbc.queryForObject(sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    private static void waitFor(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(20);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("the condition did not hold within 20 seconds");
            }
            Thread.sleep(25);
        }
    }
}
