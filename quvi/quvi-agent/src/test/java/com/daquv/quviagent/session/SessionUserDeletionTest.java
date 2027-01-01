package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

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
import com.daquv.quviagent.store.SessionStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * invariant — a person's "delete conversation" hides it and erases nothing. The rows, messages and workflows stay; for the
 * person it leaves the list, a direct address answers as for a conversation that is not there, and no new message attaches to
 * it. With several people it is that person leaving: the others keep it, and only when nobody is left is it hidden for all.
 * Who hid it and when stay on the conversation's row apart from its end time, and the act is an Audit Log line. Nobody deletes a
 * conversation they are not in.
 *
 * Rule: CV-I10, CNM-I20
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "test.llm.model-type=vllm",
        "test.llm.model=test-model"})
class SessionUserDeletionTest {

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
    private static final String EVE = "Bearer https://idp.example/realm|eve";
    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    private int port;
    @Autowired
    private StubAdapter adapter;
    @Autowired
    private JdbcTemplate jdbc;

    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void clean() {
        adapter.drain();
        jdbc.update("DELETE FROM quring_audit_log");
    }

    private record Reply(int status, JsonNode body) {
    }

    private Reply call(String path, String auth, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Authorization", auth);
        if (body != null) {
            request.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body));
        } else {
            request.GET();
        }
        HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        return new Reply(response.statusCode(), response.body().isBlank() ? null : JSON.readTree(response.body()));
    }

    private String create(String auth) throws Exception {
        return call("/api/sessions", auth, "{\"clientRequestId\":\"r-" + System.nanoTime() + "\"}").body().path("id")
                .asText();
    }

    /** One finished workflow — its messages and nodes are what deletion must keep. */
    private void finishWorkflow(String id, String auth) throws Exception {
        assertThat(call("/api/sessions/" + id + "/messages", auth, "{\"text\":\"how many tables?\"}").status())
                .isEqualTo(200);
        adapter.step(3);
        long deadline = System.currentTimeMillis() + 20_000;
        while (count("SELECT COUNT(*) FROM quring_workflow WHERE session_id = ? AND workflow_status = 'completed'",
                id) == 0 && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
    }

    private List<String> listed(String auth) throws Exception {
        return call("/api/sessions", auth, null).body().path("items").findValuesAsText("id");
    }

    private int count(String sql, Object... args) {
        Integer n = jdbc.queryForObject(sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    @Test
    void aDeletedConversationLeavesTheListButItsRowsStay() throws Exception {
        String id = create(ADA);
        finishWorkflow(id, ADA);
        int workflows = count("SELECT COUNT(*) FROM quring_workflow WHERE session_id = ?", id);
        int events = count("SELECT COUNT(*) FROM quring_event WHERE session_id = ?", id);

        assertThat(call("/api/sessions/" + id + "/delete", ADA, "{}").status()).isEqualTo(200);

        assertThat(listed(ADA)).doesNotContain(id);
        assertThat(count("SELECT COUNT(*) FROM quring_session WHERE session_id = ?", id)).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM quring_workflow WHERE session_id = ?", id)).isEqualTo(workflows)
                .isPositive();
        assertThat(count("SELECT COUNT(*) FROM quring_event WHERE session_id = ?", id)).isEqualTo(events);
        assertThat(count("SELECT COUNT(*) FROM quring_text_store t JOIN quring_workflow w"
                + " ON t.entity_id = w.workflow_id WHERE w.session_id = ?", id)).isPositive();
    }

    @Test
    void aDeletedConversationCannotBeOpenedOrContinued() throws Exception {
        String id = create(ADA);
        call("/api/sessions/" + id + "/delete", ADA, "{}");

        assertThat(call("/api/sessions/" + id, ADA, null).status()).isEqualTo(404);
        assertThat(call("/api/sessions/" + id + "/entries", ADA, null).status()).isEqualTo(404);
        assertThat(call("/api/sessions/" + id + "/stream", ADA, null).status()).isEqualTo(404);
        Reply said = call("/api/sessions/" + id + "/messages", ADA, "{\"text\":\"are you there?\"}");
        assertThat(said.status()).isEqualTo(404);
        assertThat(said.body().path("code").asText()).isEqualTo("session.notFound");
        assertThat(count("SELECT COUNT(*) FROM quring_workflow WHERE session_id = ?", id)).isZero();
        assertThat(call("/api/sessions/" + id + "/delete", ADA, "{}").status())
                .as("deleting again answers as for a conversation that is not there").isEqualTo(404);
    }

    @Test
    void deletionRecordsWhoAndWhenApartFromTheEndTimeAndLeavesAnAuditLine() throws Exception {
        String id = create(ADA);

        call("/api/sessions/" + id + "/delete", ADA, "{}");

        assertThat(jdbc.queryForObject("SELECT deleted_by FROM quring_session WHERE session_id = ?", String.class,
                id)).isEqualTo("ada");
        assertThat(count("SELECT COUNT(*) FROM quring_session WHERE session_id = ? AND deleted_at IS NOT NULL"
                + " AND session_end IS NULL", id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT reason FROM quring_audit_log WHERE verb = 'SESSION_DELETED'"
                + " AND session_id = ? AND actor = 'ada'", String.class, id)).isEqualTo("HIDDEN");
    }

    @Test
    void someoneNotInTheConversationCannotDeleteIt() throws Exception {
        String id = create(ADA);

        Reply refused = call("/api/sessions/" + id + "/delete", EVE, "{}");

        assertThat(refused.status()).isEqualTo(404);
        assertThat(listed(ADA)).contains(id);
        assertThat(count("SELECT COUNT(*) FROM quring_session WHERE session_id = ? AND deleted_at IS NULL", id))
                .isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM quring_audit_log WHERE verb = 'SESSION_DELETED'")).isZero();
    }

    @Test
    void withSeveralPeopleDeletingIsLeavingAndTheLastOneHidesIt() throws Exception {
        String id = create(ADA);
        assertThat(call("/api/sessions/" + id + "/members", ADA,
                "{\"kind\":\"person\",\"personId\":\"bob\",\"name\":\"Bob\"}").status()).isEqualTo(200);

        call("/api/sessions/" + id + "/delete", ADA, "{}");

        assertThat(listed(ADA)).doesNotContain(id);
        assertThat(listed(BOB)).contains(id);
        assertThat(call("/api/sessions/" + id, BOB, null).status()).isEqualTo(200);
        assertThat(count("SELECT COUNT(*) FROM quring_session WHERE session_id = ? AND deleted_at IS NULL", id))
                .isEqualTo(1);

        call("/api/sessions/" + id + "/delete", BOB, "{}");

        assertThat(listed(BOB)).doesNotContain(id);
        assertThat(jdbc.queryForObject("SELECT deleted_by FROM quring_session WHERE session_id = ?", String.class,
                id)).isEqualTo("bob");
        assertThat(jdbc.queryForList("SELECT reason FROM quring_audit_log WHERE verb = 'SESSION_DELETED'"
                + " AND session_id = ?", String.class, id)).containsExactlyInAnyOrder("LEFT", "HIDDEN");
    }
}
