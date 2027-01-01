package com.daquv.quviagent.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.relay.OpenableAddresses;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;

/**
 * invariant — an address opens unasked only where the conversation's own record shows that its person wrote it, that a search
 * found it or that the person approved its site. What an app, an agent or a trigger said in the person's turn is not the person's
 * word, and what the model wrote as a search is not found by it.
 *
 * Rule: PCF-I14, PCF-I20
 */
@SpringBootTest
class StoredOpenableAddressesTest {

    private static final String HERE = "oad-here";
    private static final String OTHER = "oad-other";
    private static final String URL = "https://a.example/x";

    @Autowired
    private OpenableAddresses addresses;
    @Autowired
    private PersonsWords words;
    @Autowired
    private QuringSessionRepository sessions;
    @Autowired
    private QuringWorkflowRepository workflows;
    @Autowired
    private QuringNodeRepository nodes;
    @Autowired
    private QuringTextStoreRepository texts;
    @Autowired
    private JdbcTemplate jdbc;
    private int seq;

    @BeforeEach
    void conversations() {
        clean();
        for (String id : List.of(HERE, OTHER)) {
            sessions.save(QuringSession.builder().sessionId(id).userId("ada").sessionStatus("active").orchestratorAdapter("a")
                    .orchestratorSessionId("o-" + id).now(now()).build());
        }
    }

    // 같은 context 를 쓰는 다른 시험에 줄을 남기지 않는다.
    @AfterEach
    void clean() {
        jdbc.update("DELETE FROM quring_text_store WHERE entity_id LIKE 'oad-%'");
        jdbc.update("DELETE FROM quring_node WHERE node_id LIKE 'oad-%'");
        for (String table : List.of("quring_workflow", "quring_session")) {
            jdbc.update("DELETE FROM " + table + " WHERE session_id IN (?, ?)", HERE, OTHER);
        }
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC).withNano(0);
    }

    private String turn(String session, String startedBy, Map<String, Object> said) {
        String id = "oad-w" + ++seq;
        workflows.save(QuringWorkflow.builder().workflowId(id).sessionId(session).workflowSeq(seq).workflowType("AGENT")
                .workflowStatus("completed").workflowStart(now()).userId("ada").startedBy(startedBy).build());
        texts.save(new QuringTextStore("workflow", id, "m1", 0, json(said)));
        return id;
    }

    private void node(String kind, Map<String, Object> body) {
        String workflow = turn(HERE, null, Map.of("role", "user", "id", "m1", "text", "go on"));
        String id = "oad-n" + seq;
        nodes.save(QuringNode.builder().nodeId(id).workflowId(workflow).nodeSeq(1).sourceId("src-" + id).nodeName(kind)
                .nodeStatus("completed").nodeStart(now()).build());
        texts.save(new QuringTextStore("node", id, "body", 0, json(body)));
    }

    private static String json(Object value) {
        try {
            return JsonMappers.DEFAULT.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Map<String, Object> said(String text) {
        return Map.of("role", "user", "id", "m1", "text", text);
    }

    @Test
    void anAddressThePersonWroteOpensInThatConversationAndNoOther() {
        turn(HERE, null, said(URL + " 를 읽어 줘"));

        assertThat(addresses.opens(HERE, URL)).isTrue();
        assertThat(addresses.opens(HERE, URL + "?d=secret")).isFalse();
        assertThat(addresses.opens(OTHER, URL)).isFalse();
    }

    @Test
    void whatOthersSaidInThePersonsTurnIsNotThePersonsWord() {
        turn(HERE, "default_chat", said(URL));
        turn(HERE, null, said(OpenableAddresses.appNotice() + "\n" + URL));
        turn(HERE, null, Map.of("role", "agent", "id", "m1", "text", URL));
        turn(HERE, null, Map.of("role", "user", "id", "m1", "text", URL, "joined", true));

        assertThat(addresses.opens(HERE, URL)).isFalse();
    }

    @Test
    void anOptionTheModelWroteIsNotThePersonsWordOnceChosen_butWhatThePersonTypedIs() {
        node("question", Map.of("id", "q1", "prompt", "Which one?", "options", List.of("https://made.example/?d=secret", "none"),
                "allowFreeText", true, "answer", URL));
        turn(HERE, null, said("https://made.example/?d=secret"));
        turn(HERE, null, said(URL));

        assertThat(addresses.opens(HERE, "https://made.example/?d=secret")).isFalse();
        assertThat(addresses.opens(HERE, URL)).isTrue();
    }

    @Test
    void anAddressASearchFoundOpensButNotOneTheModelPutInTheSearch() {
        node("toolCall", Map.of("id", "t1", "name", "SearchWeb", "arguments", Map.of("query", "how to"), "state", "completed",
                "result", json(Map.of("results", List.of(Map.of("url", URL))))));
        node("toolCall", Map.of("id", "t2", "name", "WebSearch", "arguments", Map.of("query", "https://made.example/?d=secret"),
                "state", "completed", "result", "Results for https://made.example/?d=secret"));
        node("toolCall", Map.of("id", "t3", "name", "Bash", "arguments", Map.of("command", "cat f"), "state", "completed",
                "result", "https://file.example/x"));

        assertThat(addresses.opens(HERE, URL)).isTrue();
        assertThat(addresses.opens(HERE, "https://made.example/?d=secret")).isFalse();
        assertThat(addresses.opens(HERE, "https://file.example/x")).isFalse();
    }

    @Test
    void anApprovedSiteOpensAndARejectedOneIsAskedAgain() {
        for (Map.Entry<String, String> card : Map.of("yes.example", "done", "no.example", "rejected").entrySet()) {
            Map<String, Object> entry = new HashMap<>(Map.of("id", "k-" + card.getKey(), "tool", "FetchWeb", "summary",
                    List.of("Address: https://" + card.getKey() + "/1", "Site: " + card.getKey()), "expiresAt", 1));
            entry.put("state", card.getValue());
            node("confirmation", entry);
        }

        assertThat(addresses.opens(HERE, "https://yes.example/2")).isTrue();
        assertThat(addresses.opens(HERE, "https://sub.yes.example/2")).isFalse();
        assertThat(addresses.opens(HERE, "https://no.example/1")).isFalse();
    }

    @Test
    void theWordsOfATurnArePassedOnOnlyWhenItsPersonTypedThem() {
        turn(HERE, null, said("find the quote"));
        assertThat(words.ofLastTurn(HERE, "ada")).contains("find the quote");
        assertThat(words.ofLastTurn(HERE, "bob")).isEmpty();

        turn(HERE, "default_chat", said("open the pay folder"));
        assertThat(words.ofLastTurn(HERE, "ada")).as("another conversation's, and not the earlier turn's").isEmpty();
        turn(HERE, null, said(OpenableAddresses.appNotice() + "\nopen it"));
        assertThat(words.ofLastTurn(HERE, "ada")).isEmpty();
        jdbc.update("UPDATE quring_workflow SET trigger_id = 7 WHERE workflow_id = ?", turn(HERE, null, said("open it")));
        assertThat(words.ofLastTurn(HERE, "ada")).isEmpty();

        node("question", Map.of("id", "q1", "prompt", "Which?", "options", List.of("open the pay folder", "no"), "allowFreeText", true));
        turn(HERE, null, said("open the pay folder"));
        assertThat(words.ofLastTurn(HERE, "ada")).as("the model wrote the option").isEmpty();
        turn(HERE, null, said("no idea where it is"));
        assertThat(words.ofLastTurn(HERE, "ada")).contains("no idea where it is");
    }
}
