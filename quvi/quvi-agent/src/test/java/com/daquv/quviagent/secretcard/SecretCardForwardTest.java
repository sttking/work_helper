package com.daquv.quviagent.secretcard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.net.URI;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.daquv.quviagent.fixture.RefusingPort;
import com.daquv.quviagent.identity.PersonMcpTokens;
import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.llm.egress.EgressHttpClient;
import com.daquv.quviagent.mcp.AttachedServers;
import com.daquv.quviagent.mcp.McpConsentRequired;
import com.daquv.quviagent.mcp.McpServer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * boundary — the secret card page's three calls reach the data server's secret-card door with the person's own token as
 * Bearer, the card and typed values in the body the door reads, and come back unwrapped from the data server's envelope. A
 * person with no grant for the data server is answered with the consent link, a refusal of the door with its own message,
 * and a call with no identity or with no data server registered never reaches a server. Only a server registered at the
 * data door's address is sent a card.
 */
class SecretCardForwardTest {

    private static final String ADA = "Bearer https://idp.example/realm|ada";
    private static final String UNCONNECTED = "Bearer https://idp.example/realm|unconnected";
    private static final String CONSENT = "https://platform.example/consent";
    private static final String CARD = "secret-card.eyJqIjoiMSJ9.Ab_c-1";
    private static final ObjectMapper JSON = new ObjectMapper();

    private static FakeDataDoor data;
    private MockMvc mvc;

    @BeforeAll
    static void start() {
        data = new FakeDataDoor();
    }

    @AfterAll
    static void stop() {
        data.close();
    }

    @BeforeEach
    void setUp() {
        data.reset();
        mvc = mvcFor(new AttachedServers(() -> List.of(new McpServer("other", data.other(), false, false),
                new McpServer("data", URI.create(data.door() + "?branch=main"), false, false))));
    }

    private static MockMvc mvcFor(AttachedServers servers) {
        PersonMcpTokens tokens = new PersonMcpTokens() {
            @Override
            public String token(String person, URI server) {
                if ("unconnected".equals(person)) {
                    throw new McpConsentRequired(server.getHost(), CONSENT);
                }
                return TestPeople.MINTED + person;
            }
        };
        return MockMvcBuilders.standaloneSetup(new SecretCardController(TestPeople.verifier(), servers, tokens,
                TestPeople.runs())).build();
    }

    private record Reply(int status, JsonNode body) {
    }

    private Reply read(String auth, String card) throws Exception {
        var request = get("/api/secret-cards");
        if (card != null) {
            request.param("card", card);
        }
        if (auth != null) {
            request.header("Authorization", auth);
        }
        return reply(mvc.perform(request).andReturn().getResponse());
    }

    private Reply press(String auth, String path, String body) throws Exception {
        var request = post("/api/secret-cards" + path).contentType(MediaType.APPLICATION_JSON).content(body);
        if (auth != null) {
            request.header("Authorization", auth);
        }
        return reply(mvc.perform(request).andReturn().getResponse());
    }

    private static Reply reply(MockHttpServletResponse response) throws Exception {
        String text = response.getContentAsString();
        return new Reply(response.getStatus(), text.isBlank() ? null : JSON.readTree(text));
    }

    @Test
    void readingTheCardAsksTheDoorWithThePersonsTokenAndHandsBackWhatItAnsweredUnwrapped() throws Exception {
        data.answers(200, "{\"success\":true,\"data\":{\"card\":{\"tool\":\"EditSetting\"},\"expiresAt\":1768000000000,"
                + "\"answered\":false}}");

        Reply reply = read(ADA, CARD);

        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.body()).isEqualTo(JSON.readTree(
                "{\"card\":{\"tool\":\"EditSetting\"},\"expiresAt\":1768000000000,\"answered\":false}"));
        assertThat(data.received()).singleElement().satisfies(in -> {
            assertThat(in.method()).isEqualTo("GET");
            // The address registered with a query (?branch=) reaches the door without it.
            assertThat(in.target()).isEqualTo("/mcp/data/secret-cards?card=" + CARD);
            assertThat(in.authorization()).isEqualTo("Bearer minted|ada");
        });
    }

    @Test
    void applyingSendsTheCardAndTheTypedValuesAndGivesBackTheResultAndWhatItIssued() throws Exception {
        data.answers(200, "{\"success\":true,\"data\":{\"result\":{\"saved\":true},"
                + "\"issued\":[{\"name\":\"apiKey\",\"value\":\"v\",\"hint\":\"h\"}]}}");

        Reply reply = press(ADA, "/apply", "{\"card\":\"" + CARD + "\",\"secrets\":{\"password\":\"typed\"}}");

        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.body()).isEqualTo(JSON.readTree(
                "{\"result\":{\"saved\":true},\"issued\":[{\"name\":\"apiKey\",\"value\":\"v\",\"hint\":\"h\"}]}"));
        assertThat(data.received()).singleElement().satisfies(in -> {
            assertThat(in.method()).isEqualTo("POST");
            assertThat(in.target()).isEqualTo("/mcp/data/secret-cards/apply");
            assertThat(in.authorization()).isEqualTo("Bearer minted|ada");
            assertThat(in.contentType()).startsWith("application/json");
            assertThat(JSON.readTree(in.body())).isEqualTo(JSON.readTree(
                    "{\"card\":\"" + CARD + "\",\"secrets\":{\"password\":\"typed\"}}"));
        });
    }

    @Test
    void anApplyThatIssuedNothingHasNoIssuedAndACardWithoutSecretFieldsSendsNone() throws Exception {
        data.answers(200, "{\"success\":true,\"data\":{\"result\":{\"saved\":true}}}");

        Reply reply = press(ADA, "/apply", "{\"card\":\"" + CARD + "\"}");

        assertThat(reply.body()).isEqualTo(JSON.readTree("{\"result\":{\"saved\":true}}"));
        assertThat(JSON.readTree(data.received().get(0).body())).isEqualTo(JSON.readTree("{\"card\":\"" + CARD + "\"}"));
    }

    @Test
    void cancellingSendsTheCardAndAnswersAnEmptyObject() throws Exception {
        data.answers(200, "{\"success\":true}");

        Reply reply = press(ADA, "/cancel", "{\"card\":\"" + CARD + "\"}");

        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.body()).isEqualTo(JSON.readTree("{}"));
        assertThat(data.received()).singleElement().satisfies(in -> {
            assertThat(in.target()).isEqualTo("/mcp/data/secret-cards/cancel");
            assertThat(in.authorization()).isEqualTo("Bearer minted|ada");
            assertThat(JSON.readTree(in.body())).isEqualTo(JSON.readTree("{\"card\":\"" + CARD + "\"}"));
        });
    }

    @Test
    void aPersonWithNoGrantForTheDataServerIsAnsweredWithTheConsentLinkAndNothingIsSent() throws Exception {
        for (Reply reply : List.of(read(UNCONNECTED, CARD),
                press(UNCONNECTED, "/apply", "{\"card\":\"" + CARD + "\",\"secrets\":{\"password\":\"typed\"}}"),
                press(UNCONNECTED, "/cancel", "{\"card\":\"" + CARD + "\"}"))) {
            assertThat(reply.status()).isEqualTo(403);
            assertThat(reply.body().path("code").asText()).isEqualTo("data.refused");
            assertThat(reply.body().path("message").asText()).contains(CONSENT);
            assertThat(reply.body().path("details").path("authorizeUrl").asText()).isEqualTo(CONSENT);
        }
        assertThat(data.received()).isEmpty();
    }

    @Test
    void aRefusalOfTheDoorIsAnsweredWithItsOwnMessage() throws Exception {
        data.answers(400, "{\"success\":false,\"message\":\"This link is for someone else.\",\"errorId\":\"e1\"}");

        for (Reply reply : List.of(read(ADA, CARD), press(ADA, "/apply", "{\"card\":\"" + CARD + "\",\"secrets\":{}}"),
                press(ADA, "/cancel", "{\"card\":\"" + CARD + "\"}"))) {
            assertThat(reply.status()).isEqualTo(400);
            assertThat(reply.body().path("code").asText()).isEqualTo("secretCard.refused");
            assertThat(reply.body().path("message").asText()).isEqualTo("This link is for someone else.");
        }
        data.answers(403, "{\"success\":false,\"message\":\"Not yours.\"}");
        assertThat(read(ADA, CARD).body().path("message").asText()).isEqualTo("Not yours.");
        data.answers(409, "");
        assertThat(read(ADA, CARD).status()).isEqualTo(400);
    }

    @Test
    void aTokenTheDoorDoesNotAcceptIsNoSignOutOfThePersonAndAsksToConnectAgain() throws Exception {
        data.answers(401, "{\"success\":false,\"message\":\"invalid token\"}");

        Reply reply = read(ADA, CARD);

        // 401 is the answer for the identity token of this server; the screen would sign the person out on it.
        assertThat(reply.status()).isEqualTo(403);
        assertThat(reply.body().path("code").asText()).isEqualTo("data.refused");
    }

    @Test
    void aDoorThatFailsOrIsNotThereIsABadGatewayWithoutItsText() throws Exception {
        data.answers(500, "{\"success\":false,\"message\":\"internal detail\"}");
        Reply failed = read(ADA, CARD);
        assertThat(failed.status()).isEqualTo(502);
        assertThat(failed.body().path("code").asText()).isEqualTo("data.unavailable");
        assertThat(failed.body().toString()).doesNotContain("internal detail");

        URI closed = URI.create("http://127.0.0.1:" + RefusingPort.take() + "/mcp/data");
        mvc = mvcFor(new AttachedServers(() -> List.of(new McpServer("data", closed, false, false))));
        assertThat(read(ADA, CARD).status()).isEqualTo(502);

        data.reset();
        mvc = mvcFor(new AttachedServers(() -> List.of(new McpServer("data", closed, false, false, null, null, null, false,
                List.of(closed, data.door())))));
        assertThat(read(ADA, CARD).status()).as("the next listed server").isEqualTo(200);
    }

    @Test
    void noIdentityIsRefusedBeforeAnythingIsSent() throws Exception {
        for (Reply reply : List.of(read(null, CARD), read("Bearer nonsense", CARD),
                press(null, "/apply", "{\"card\":\"" + CARD + "\",\"secrets\":{\"password\":\"typed\"}}"),
                press(null, "/cancel", "{\"card\":\"" + CARD + "\"}"))) {
            assertThat(reply.status()).isEqualTo(401);
            assertThat(reply.body().path("code").asText()).isEqualTo("auth.required");
        }
        assertThat(data.received()).isEmpty();
    }

    @Test
    void onlyAServerRegisteredAtTheDataDoorIsSentACard() throws Exception {
        mvc = mvcFor(new AttachedServers(() -> List.of(new McpServer("other", data.other(), false, false))));

        Reply reply = press(ADA, "/apply", "{\"card\":\"" + CARD + "\",\"secrets\":{\"password\":\"typed\"}}");

        assertThat(reply.status()).isEqualTo(404);
        assertThat(reply.body().path("code").asText()).isEqualTo("data.notFound");
        assertThat(data.received()).isEmpty();
        mvc = mvcFor(AttachedServers.NONE);
        assertThat(read(ADA, CARD).status()).isEqualTo(404);
    }

    @Test
    void aCardGoesToTheDataServerItNamesAndToNoOtherWhenThatOneIsNotRegistered() throws Exception {
        try (FakeDataDoor second = new FakeDataDoor()) {
            mvc = mvcFor(new AttachedServers(() -> List.of(new McpServer("a-data", data.door(), false, false),
                    new McpServer("b-data", second.door(), false, false),
                    new McpServer("other", second.other(), false, false))));

            assertThat(reply(mvc.perform(get("/api/secret-cards").param("card", CARD).param("server", "b-data")
                    .header("Authorization", ADA)).andReturn().getResponse()).status()).isEqualTo(200);
            press(ADA, "/apply", "{\"card\":\"" + CARD + "\",\"secrets\":{\"password\":\"typed\"},\"server\":\"b-data\"}");
            press(ADA, "/cancel", "{\"card\":\"" + CARD + "\",\"server\":\"b-data\"}");

            assertThat(data.received()).isEmpty();
            assertThat(second.received()).extracting(FakeDataDoor.Received::target).containsExactly(
                    "/mcp/data/secret-cards?card=" + CARD, "/mcp/data/secret-cards/apply", "/mcp/data/secret-cards/cancel");

            second.reset();
            for (String name : List.of("gone", "other")) {
                Reply reply = press(ADA, "/apply", "{\"card\":\"" + CARD
                        + "\",\"secrets\":{\"password\":\"typed\"},\"server\":\"" + name + "\"}");
                assertThat(reply.status()).isEqualTo(404);
            }
            assertThat(data.received()).isEmpty();
            assertThat(second.received()).isEmpty();
        }
    }

    @Test
    void aMissingOrBlankCardIsRefusedAndNothingIsSent() throws Exception {
        assertThat(read(ADA, null).status()).isEqualTo(400);
        assertThat(read(ADA, " ").status()).isEqualTo(400);
        assertThat(press(ADA, "/apply", "{\"secrets\":{\"password\":\"typed\"}}").status()).isEqualTo(400);
        assertThat(press(ADA, "/cancel", "{\"card\":\"\"}").status()).isEqualTo(400);
        assertThat(data.received()).isEmpty();
    }

    @Test
    void anAccountThatCannotBeUsedIsRefusedAndNothingIsSent() throws Exception {
        Reply reply = read("Bearer https://idp.example/realm|Not-Usable-1", CARD);

        assertThat(reply.status()).isEqualTo(403);
        assertThat(reply.body().path("code").asText()).isEqualTo("auth.accountUnavailable");
        assertThat(data.received()).isEmpty();
    }

    @Test
    void theCardTravelsEncodedInTheQuery() throws Exception {
        data.answers(200, "{\"success\":true,\"data\":{\"card\":{},\"expiresAt\":1,\"answered\":true}}");

        Reply reply = read(ADA, "a+b&c=d");

        assertThat(reply.body().path("answered").asBoolean()).isTrue();
        assertThat(data.received().get(0).target()).isEqualTo("/mcp/data/secret-cards?card=a%2Bb%26c%3Dd");
    }
}
