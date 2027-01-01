package com.daquv.quviagent.nativeapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Instant;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;

import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.coordination.InstanceKey;
import com.daquv.quviagent.coordination.InstanceRole;
import com.daquv.quviagent.nativeapp.NativeLinks.Device;
import com.daquv.quviagent.nativeapp.NativeLinks.From;
import com.daquv.quviagent.nativeapp.NativeLinks.NetTag;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * boundary — an instance the person's app is not linked to finds it on the other live one and opens connections through it: every byte
 * arrives in order both ways, either side's end ends the other, the app's refusal comes back in its own words, and nobody without the
 * instance key gets in. The other instance is this application on its real port; the one that asks is made by hand.
 *
 * Rule: RD-A10, SHL-C20
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {"quvi.agent.instance-id=peer-a",
        "quvi.agent.instance-address=http://peer-a:8020", "quvi.agent.instance-key=the-instance-key"})
class PeerLinksTest {

    private static final NetTag TAG = new NetTag("s1", "Q4 숫자", From.MCP);

    @LocalServerPort
    private int port;
    @Autowired
    private NativeLinks there;
    @Autowired
    private AgentInstance instanceThere;

    private final InstanceRole role = mock(InstanceRole.class);
    // One thread: an app takes the frames of its link and answers them in the order they came.
    private final ExecutorService app = Executors.newSingleThreadExecutor();
    private NativeLinks here;
    private NativeLinks.Link link;

    @BeforeEach
    void setUp() {
        when(role.shared()).thenReturn(true);
        when(role.otherAddresses()).thenReturn(List.of(URI.create("http://localhost:" + port)));
        here = new NativeLinks(5_000, new PeerLinks(role, new InstanceKey("the-instance-key")));
    }

    @AfterEach
    void unlink() {
        if (link != null) {
            there.remove(link.raw);
        }
        here.closeAll();
        app.shutdownNow();
    }

    /** The app of {@code maker} linked to the other instance: it echoes what it is sent, refuses port 1 and hangs up on port 2's bytes. */
    private void appLinkedThere() throws Exception {
        WebSocketSession socket = mock(WebSocketSession.class);
        when(socket.isOpen()).thenReturn(true);
        link = there.newLink(new Device("maker", "work-pc", "1.0.0", Instant.parse("2026-12-25T00:00:00Z")), socket, socket, "cookie");
        doAnswer(i -> {
            WebSocketMessage<?> message = i.getArgument(0);
            app.execute(() -> answer(message));
            return null;
        }).when(socket).sendMessage(any());
        there.add(link, false);
    }

    private volatile int openPort;

    private void answer(WebSocketMessage<?> message) {
        try {
            if (message instanceof TextMessage t) {
                JsonNode m = JsonMappers.DEFAULT.readTree(t.getPayload());
                if ("open".equals(m.path("type").asText())) {
                    openPort = m.path("port").asInt();
                    link.channels.handle(JsonMappers.DEFAULT.readTree(openPort == 1
                            ? "{\"type\":\"open_failed\",\"channel\":" + m.path("channel") + ",\"reason\":\"" + "사람이 거절했어요. ".repeat(20) + "\"}"
                            : "{\"type\":\"opened\",\"channel\":" + m.path("channel") + "}"));
                }
            } else if (message instanceof BinaryMessage b) {
                ByteBuffer frame = b.getPayload().duplicate();
                link.channels.data(frame.duplicate());
                if (openPort == 2) {
                    link.channels.handle(JsonMappers.DEFAULT.readTree("{\"type\":\"close\",\"channel\":" + frame.getInt() + "}"));
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private NetChannel open(int toPort) throws Exception {
        return here.openNetAnywhere("maker", "db.corp", toPort, TAG, 8L * 1024 * 1024).get(20, TimeUnit.SECONDS);
    }

    @Test
    void theAppLinkedToTheOtherInstanceIsSeenHereOnlyThroughIt() throws Exception {
        assertThat(here.isLinkedAnywhere("maker")).isFalse();

        appLinkedThere();

        assertThat(here.isLinked("maker")).isFalse();
        assertThat(here.isLinkedAnywhere("maker")).isTrue();
        assertThat(here.isReachable("maker")).as("a call made here reaches it").isTrue();
        assertThat(here.isLinkedAnywhere("someone-else")).isFalse();
        assertThat(here.devicesAnywhere("maker")).containsExactly(link.device);
        assertThat(new PeerLinks(role, new InstanceKey("the-instance-key")).instanceOf("maker")).get()
                .extracting(AgentInstance::instanceId, AgentInstance::bootId)
                .containsExactly(instanceThere.instanceId(), instanceThere.bootId());
    }

    @Test
    void theBytesGoThroughTheOtherInstanceWholeAndInOrder() throws Exception {
        appLinkedThere();
        byte[] sent = new byte[1_000_000];
        // No two frames alike, so that two that changed places show.
        new Random(7).nextBytes(sent);
        try (NetChannel channel = open(5432)) {
            channel.write(sent, 0, sent.length);
            assertThat(channel.input().readNBytes(sent.length)).isEqualTo(sent);
            assertThat(link.channels.inUse()).as("the other instance keeps the app's link for it").isTrue();
        }
        for (int i = 0; i < 200 && link.channels.inUse(); i++) {
            Thread.sleep(25);
        }
        assertThat(link.channels.inUse()).as("closed here, closed on the PC").isFalse();
    }

    @Test
    void whatTheAppSentBeforeItHungUpStillArrives() throws Exception {
        appLinkedThere();
        try (NetChannel channel = open(2)) {
            channel.write("last words".getBytes(), 0, 10);
            assertThat(new String(channel.input().readAllBytes())).isEqualTo("last words");
        }
    }

    @Test
    void theAppsRefusalComesBackAsItsAnswerInFull() throws Exception {
        appLinkedThere();

        assertThatThrownBy(() -> open(1)).cause().isInstanceOf(LinkChannels.OpenFailed.class).hasMessage("사람이 거절했어요. ".repeat(20));
    }

    @Test
    void withoutTheKeyNobodyLearnsOrOpensAnything() throws Exception {
        appLinkedThere();
        HttpClient http = HttpClient.newHttpClient();

        assertThat(http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + PeerLinksController.PATH + "?user=maker"))
                .header("Authorization", "Bearer other").build(), HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(401);
        CompletableFuture<NetChannel> opening = PeerChannel.open(http, URI.create("ws://localhost:" + port + NetRelaySocket.PEER_PATH),
                "Bearer other", new PeerChannel.Ask("maker", "db.corp", 5432, TAG, 1024));
        assertThatThrownBy(() -> opening.get(20, TimeUnit.SECONDS)).hasMessageContaining("did not take the connection");
        assertThat(link.channels.inUse()).isFalse();
    }

    @Test
    void anInstanceThatDoesNotAnswerHoldsNoLinks() {
        when(role.otherAddresses()).thenReturn(List.of(URI.create("http://localhost:1")));

        assertThat(here.isLinkedAnywhere("maker")).isFalse();
        assertThatThrownBy(() -> open(5432)).hasMessageContaining("no desktop app of this person is linked");
    }
}
