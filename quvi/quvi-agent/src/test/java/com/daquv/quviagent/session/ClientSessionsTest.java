package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.adapter.McpEntry;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.relay.ClientConfirmation;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — another quring opens a conversation here, talks in it and reads it as the person who signed in, each time words
 * are sent only after the person accepted the card that shows them. A conversation opened so meets no door of any quring, whenever it is
 * opened again, while one the person opened does; and words are taken only by the former, so two qurings never call each other
 * in a circle. Another person's conversation is not there.
 *
 * Rule: AGH-I41
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "test.mcp-server.url=https://data.example/mcp/data", "test.llm.model-type=vllm",
        "test.llm.model=test-model"})
class ClientSessionsTest {

    @TestConfiguration
    static class Beans {
        @Bean
        @Primary
        StubAdapter stubAdapter(SessionStore store) {
            return new StubAdapter(store);
        }
    }

    @Autowired
    private SessionService sessions;
    @Autowired
    private ClientTools tools;
    @Autowired
    private Accounts accounts;
    @Autowired
    private StubAdapter adapter;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void anotherQuringIsRegisteredHereToo() {
        adapter.drain();
        adapter.opened.clear();
        TestPermissions.clear(jdbc);
        TestPermissions.account(jdbc, "ada");
        TestPermissions.account(jdbc, "bob");
        register("peer", "https://peer.example/mcp/quring");
    }

    @AfterEach
    void remove() {
        jdbc.update("DELETE FROM quring_mcp_server WHERE server_nm IN ('peer', 'late')");
    }

    private void register(String name, String address) {
        jdbc.update("INSERT INTO quring_mcp_server (server_nm, address, asks_before_writes, quring_issued,"
                + " registered_by, registered_at) VALUES (?, ?, 1, 0, 'admin', ?)", name, address, Timestamp.from(Instant.now()));
    }

    private String call(String person, String tool, Map<String, Object> args, ClientConfirmation confirmation) {
        return tools.of(accounts.usable(person).orElseThrow(), "client-1", tool, confirmation).call("c1", tool, args);
    }

    private JsonNode confirmed(String person, Map<String, Object> args) throws Exception {
        ClientConfirmation asked = ClientConfirmation.asking(true);
        call(person, "EditSessions", args, asked);
        assertThat(asked.message()).contains((String) args.get("text"));
        return JsonMappers.DEFAULT.readTree(call(person, "EditSessions", args,
                ClientConfirmation.approved(asked.digest(), () -> true)));
    }

    private JsonNode read(String person, Map<String, Object> args) throws Exception {
        return JsonMappers.DEFAULT.readTree(call(person, "ReadSessions", args, ClientConfirmation.asking(false)));
    }

    private void finishTurn(String id) throws InterruptedException {
        adapter.step(3);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        // The turn stops running before its end is written; what is read next needs both.
        while (!"idle".equals(sessions.find(id, "ada").orElseThrow().state())) {
            assertThat(System.nanoTime()).isLessThan(deadline);
            Thread.sleep(25);
        }
    }

    private List<String> serversOf(String id) {
        return adapter.opened.stream().filter(r -> r.sessionId().equals(id)).reduce((a, b) -> b).orElseThrow().servers()
                .stream().map(McpEntry::name).toList();
    }

    private String openedByClient(String id) {
        return jdbc.queryForObject("SELECT opened_by_client FROM quring_session WHERE session_id = ?", String.class, id);
    }

    @Test
    void itOpensTalksAndReadsAndNeverMeetsAQuringsDoor() throws Exception {
        String id = confirmed("ada", Map.of("operation", "open", "text", "how many orders")).at("/data/sessionId").asText();
        assertThat(read("ada", Map.of("sessionId", id)).at("/data/state").asText()).isEqualTo("running");
        finishTurn(id);

        JsonNode there = read("ada", Map.of("sessionId", id)).path("data");
        assertThat(there.path("state").asText()).isEqualTo("idle");
        assertThat(there.at("/turns/0/question").asText()).isEqualTo("how many orders");
        assertThat(there.at("/turns/0/answer").asText()).isNotBlank();
        assertThat(read("ada", Map.of("query", "orders")).at("/data/sessions/0/sessionId").asText()).isEqualTo(id);
        assertThat(serversOf(id)).containsExactly("quvi-data");
        assertThat(openedByClient(id)).isEqualTo("client-1");

        register("late", "https://late.example/mcp/quring/");
        assertThat(confirmed("ada", Map.of("operation", "say", "sessionId", id, "text", "and returns")).path("success").asBoolean())
                .isTrue();
        finishTurn(id);
        assertThat(adapter.opened).as("the list changed, so it was opened again").hasSize(2);
        assertThat(serversOf(id)).containsExactly("quvi-data");
    }

    @Test
    void nothingIsSaidBeforeThePersonAccepts() {
        ClientConfirmation asked = ClientConfirmation.asking(true);
        call("ada", "EditSessions", Map.of("operation", "open", "text", "hello"), asked);

        assertThat(asked.message()).contains("hello");
        assertThat(adapter.opened).isEmpty();
    }

    @Test
    void aConversationThePersonOpenedIsReadAndNotSpokenTo_andAnothersIsNotThere() throws Exception {
        String own = sessions.create("ada", "Ada", null, null, null, null).id();
        sessions.say(own, "ada", "hi", null);
        finishTurn(own);
        assertThat(serversOf(own)).contains("peer");
        assertThat(openedByClient(own)).isNull();

        assertThat(read("ada", Map.of("sessionId", own)).at("/data/turns/0/question").asText()).isEqualTo("hi");
        ClientConfirmation asked = ClientConfirmation.asking(true);
        String refused = call("ada", "EditSessions", Map.of("operation", "say", "sessionId", own, "text", "more"), asked);
        assertThat(refused).contains("read only from here");
        assertThat(asked.message()).isNull();

        assertThat(read("bob", Map.of("sessionId", own)).path("success").asBoolean()).isFalse();
        assertThat(read("bob", Map.of()).at("/data/sessions")).isEmpty();
    }
}
