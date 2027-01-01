package com.daquv.quviagent.nativeapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import com.daquv.quviagent.coordination.InstanceKey;
import com.daquv.quviagent.coordination.InstanceRole;
import com.daquv.quviagent.nativeapp.NativeLinks.Device;
import com.daquv.quviagent.settings.PcFileSettings;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * boundary — the voice in a browser's tab learns of the windows of its own person's app and of nobody else's, also when the app is linked
 * to the other instance; an app that does not tell of them is said to be there, and nobody without a sign-in or the instance key is
 * answered.
 *
 * Rule: QAP-C36
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {"quvi.agent.instance-id=peer-a",
        "quvi.agent.instance-address=http://peer-a:8020", "quvi.agent.instance-key=the-instance-key"})
class AppAsksTest {

    private static final AppAsks.Ask READ = new AppAsks.Ask("read", null, null, null, null);

    @LocalServerPort
    private int port;
    @Autowired
    private NativeLinks links;
    @Autowired
    private AppAsks asks;
    @Autowired
    private TestRestTemplate rest;
    @Autowired
    private PcFileSettings settings;

    private final List<JsonNode> asked = new ArrayList<>();
    private NativeLinks.Link link;

    @AfterEach
    void unlink() {
        if (link != null) {
            links.remove(link.raw);
        }
    }

    private void app(boolean tells, String answer) throws Exception {
        WebSocketSession socket = mock(WebSocketSession.class);
        when(socket.isOpen()).thenReturn(true);
        link = links.newLink(new Device("maker", "work-pc", "1.0.0", Instant.EPOCH), socket, socket, "cookie");
        link.tellsAsks = tells;
        doAnswer(i -> {
            JsonNode m = JsonMappers.DEFAULT.readTree(((TextMessage) i.getArgument(0)).getPayload());
            asked.add(m);
            if (answer != null) {
                link.questions.handle(((ObjectNode) JsonMappers.DEFAULT.readTree(answer)).put("type", "asks_told").put("id", m.path("id").asText()));
            }
            return null;
        }).when(socket).sendMessage(any());
        links.add(link, false);
    }

    @Test
    void theAppOfThePersonIsAskedAndNobodyElses() throws Exception {
        app(true, "{\"windows\":[{\"id\":4,\"about\":\"Run on dev1\"}]}");

        assertThat(asks.ask("someone-else", READ)).isEqualTo(AppAsks.Answer.NO_APP);
        assertThat(asked).isEmpty();
        assertThat(asks.ask("maker", READ).windows().path(0).path("about").asText()).isEqualTo("Run on dev1");
    }

    @Test
    void anAppFromBeforeItIsNotAskedAndOneThatKeepsSilentIsStillSaidToBeThere() throws Exception {
        app(false, "{\"windows\":[]}");
        assertThat(asks.ask("maker", READ)).isEqualTo(AppAsks.Answer.TELLS_NOTHING);
        assertThat(asked).isEmpty();
        links.remove(link.raw);

        app(true, null);
        assertThat(asks.ask("maker", READ)).isEqualTo(new AppAsks.Answer(true, true, null, null));
    }

    private void hide(boolean hide) {
        settings.change("root", new PcFileSettings.Patch(null, null, null, null, null, null, null, null, null, hide, Map.of()));
    }

    // Rule: PCF-I20
    @Test
    void theNamesOfThePcAreAskedForUnlessTheDeploymentHidesThem_andThenTheAgentGetsNoReadingThatIsNotWithoutThem() throws Exception {
        AppAsks.Ask forAgent = new AppAsks.Ask("read", null, null, null, true);
        app(true, "{\"windows\":[{\"about\":\"Open a folder\"}]}");
        try {
            assertThat(asks.ask("maker", forAgent).windows()).hasSize(1);
            assertThat(asked.get(0).path("names").asBoolean()).isTrue();

            hide(true);
            assertThat(asks.ask("maker", READ).windows()).hasSize(1);
            assertThat(asked.get(1).path("names").asBoolean(true)).isFalse();
            assertThat(asks.ask("maker", forAgent).windows()).as("an app from before it").isNull();
            links.remove(link.raw);

            app(true, "{\"withoutPcNames\":true,\"windows\":[{\"about\":\"Open a folder\"}]}");
            assertThat(asks.ask("maker", forAgent).windows()).hasSize(1);
            assertThat(asked.get(3).path("agent").asBoolean()).isTrue();
        } finally {
            hide(false);
        }
    }

    @Test
    void theOtherInstanceAsksTheAppThatIsLinkedHere() throws Exception {
        app(true, "{\"did\":\"marked\"}");
        InstanceRole role = mock(InstanceRole.class);
        when(role.shared()).thenReturn(true);
        when(role.otherAddresses()).thenReturn(List.of(URI.create("http://localhost:" + port)));
        PeerLinks peers = new PeerLinks(role, new InstanceKey("the-instance-key"));
        AppAsks there = new AppAsks(new NativeLinks(5_000, peers), peers, settings);

        assertThat(there.ask("maker", new AppAsks.Ask("mark", 4L, "Run it", null, null)).did()).isEqualTo("marked");
        assertThat(asked.get(0).path("window").asLong()).isEqualTo(4);
        assertThat(asked.get(0).path("button").asText()).isEqualTo("Run it");
    }

    @Test
    void nobodyWithoutASignInOrTheInstanceKeyIsAnswered() throws Exception {
        app(true, "{\"windows\":[]}");

        assertThat(post(AppAsksController.PATH, null)).isEqualTo(401);
        assertThat(post(AppAsksController.PEER_PATH + "?user=maker", "Bearer wrong")).isEqualTo(401);
        assertThat(asked).isEmpty();
    }

    private int post(String path, String authorization) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (authorization != null) {
            headers.set(HttpHeaders.AUTHORIZATION, authorization);
        }
        return rest.postForEntity(path, new HttpEntity<>("{\"what\":\"read\"}", headers), String.class).getStatusCode().value();
    }
}
