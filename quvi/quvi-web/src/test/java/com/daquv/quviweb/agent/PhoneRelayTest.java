package com.daquv.quviweb.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * boundary — the phone app's notification link at {@code /native/phone} is joined to the agent's with the app's key and how often it
 * wants to be written to, and nothing else of the request; a phone the agent refuses is refused with the agent's own status; the
 * code the agent closes with reaches the phone, which decides by it whether to come back.
 *
 * Rule: MOB-C8
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PhoneRelayTest {

    private static final FakeNativeAgent AGENT = new FakeNativeAgent();

    @DynamicPropertySource
    static void agent(DynamicPropertyRegistry registry) {
        registry.add("quvi.web.agent-url", AGENT::url);
    }

    @AfterAll
    static void stopAgent() {
        AGENT.close();
    }

    @LocalServerPort
    private int port;

    private final BlockingQueue<String> texts = new LinkedBlockingQueue<>();
    private final BlockingQueue<Integer> closed = new LinkedBlockingQueue<>();

    private WebSocket link(String query, String authorization) throws Exception {
        var builder = HttpClient.newHttpClient().newWebSocketBuilder().header("Cookie", "quvi_login=good");
        if (authorization != null) {
            builder.header("Authorization", authorization);
        }
        return builder.buildAsync(URI.create("ws://127.0.0.1:" + port + "/native/phone" + query), new WebSocket.Listener() {
            @Override
            public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
                texts.add(data.toString());
                ws.request(1);
                return null;
            }

            @Override
            public CompletionStage<?> onClose(WebSocket ws, int code, String reason) {
                closed.add(code);
                return null;
            }
        }).get(5, TimeUnit.SECONDS);
    }

    @Test
    void theLinkCarriesTheKeyAndTheIntervalOnlyAndTheAgentsCloseCodeReachesThePhone() throws Exception {
        WebSocket phone = link("?every=240&other=1", "Bearer " + FakeNativeAgent.PHONE_KEY);

        assertThat(AGENT.phoneAsked.get(AGENT.phoneAsked.size() - 1))
                .isEqualTo("every=240 | Bearer " + FakeNativeAgent.PHONE_KEY + " | null");

        AGENT.phoneSay("{\"type\":\"beat\"}");
        assertThat(texts.poll(5, TimeUnit.SECONDS)).isEqualTo("{\"type\":\"beat\"}");
        phone.sendText("{\"type\":\"beat\"}", true).get(5, TimeUnit.SECONDS);
        assertThat(AGENT.phoneTexts.poll(5, TimeUnit.SECONDS)).isEqualTo("{\"type\":\"beat\"}");

        AGENT.phoneHangUp(1008);
        assertThat(closed.poll(5, TimeUnit.SECONDS)).isEqualTo(1008);
    }

    @Test
    void aPhoneTheAgentRefusesGetsTheAgentsStatusAndOneWithoutAKeyNeverReachesTheAgent() throws Exception {
        assertThatThrownBy(() -> link("", "Bearer " + "x".repeat(43))).satisfies(e -> assertThat(status(e)).isEqualTo(401));

        int before = AGENT.phoneAsked.size();
        for (String none : new String[] {null, "Bearer short", "Basic " + FakeNativeAgent.PHONE_KEY}) {
            assertThatThrownBy(() -> link("", none)).satisfies(e -> assertThat(status(e)).isEqualTo(401));
        }
        assertThat(AGENT.phoneAsked).as("no key: the agent was not asked").hasSize(before);
    }

    private static int status(Throwable e) {
        Throwable t = e;
        while (t != null && !(t instanceof WebSocketHandshakeException)) {
            t = t.getCause();
        }
        return t == null ? -1 : ((WebSocketHandshakeException) t).getResponse().statusCode();
    }
}
