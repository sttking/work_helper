package com.daquv.quviagent.nativeapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.nativeapp.NativeLinks.From;
import com.daquv.quviagent.nativeapp.NativeLinks.NetTag;

/**
 * boundary — what the server and the desktop app say to each other to carry a connection through the person's PC: the open
 * the app is asked for (host, port, which conversation, who opens it), its answer, the bytes both ways as numbered binary frames, a
 * close from either side, and the end of everything when the link ends.
 *
 * Rule: SHL-C8
 */
class NetChannelsTest {

    private static final NetTag TAG = new NetTag("conv-1", "Quarterly numbers", From.SANDBOX);

    private final NativeLinks links = new NativeLinks(300);
    private final LoginSessions sessions = mock(LoginSessions.class);
    private final Accounts accounts = mock(Accounts.class);
    private final NativeRelaySocket socket = new NativeRelaySocket(links, sessions, accounts, 60_000, 3_600_000);

    NetChannelsTest() {
        when(sessions.peek("cookie")).thenReturn(Optional.of("user1"));
        when(accounts.usable("user1")).thenReturn(Optional.of(mock(Account.class)));
    }

    @AfterEach
    void stop() {
        socket.stop();
        links.closeAll();
    }

    private WebSocketSession linkedApp() throws Exception {
        Map<String, Object> attributes = new HashMap<>();
        attributes.put(NativeRelaySocket.USER, "user1");
        attributes.put(NativeRelaySocket.COOKIE, "cookie");
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getAttributes()).thenReturn(attributes);
        when(session.isOpen()).thenReturn(true);
        when(session.getUri()).thenReturn(URI.create("ws://agent/native/relay"));
        socket.afterConnectionEstablished(session);
        socket.handleMessage(session, new TextMessage("{\"type\":\"hello\",\"device\":\"pc\",\"version\":\"1.0.0\"}"));
        return session;
    }

    private List<WebSocketMessage<?>> sent(WebSocketSession session) throws IOException {
        ArgumentCaptor<WebSocketMessage<?>> all = ArgumentCaptor.forClass(WebSocketMessage.class);
        verify(session, atLeastOnce()).sendMessage(all.capture());
        return all.getAllValues();
    }

    private String lastText(WebSocketSession session) throws IOException {
        List<WebSocketMessage<?>> messages = sent(session);
        for (int i = messages.size() - 1; i >= 0; i--) {
            if (messages.get(i) instanceof TextMessage t) {
                return t.getPayload();
            }
        }
        return null;
    }

    private static BinaryMessage frame(int channel, String payload) {
        byte[] bytes = payload.getBytes();
        ByteBuffer b = ByteBuffer.allocate(4 + bytes.length);
        b.putInt(channel).put(bytes).flip();
        return new BinaryMessage(b);
    }

    @Test
    void theAppIsAskedToOpenAHostAndPortForAConversationAndTheConnectionIsOurs() throws Exception {
        WebSocketSession app = linkedApp();

        CompletableFuture<NetChannel> opening = links.openNet("user1", null, "db.internal", 5432, TAG, 1024);

        String open = lastText(app);
        assertThat(open).contains("\"type\":\"open\"", "\"channel\":1", "\"host\":\"db.internal\"", "\"port\":5432", "\"domain\":\"\"")
                .contains("\"net\":{\"session\":\"conv-1\",\"title\":\"Quarterly numbers\",\"from\":\"sandbox\"}");
        assertThat(opening).isNotDone();

        socket.handleMessage(app, new TextMessage("{\"type\":\"opened\",\"channel\":1}"));

        assertThat(opening.get(1, TimeUnit.SECONDS).isOpen()).isTrue();
    }

    @Test
    void bytesGoBothWaysAsNumberedFramesAndAnEndFromEitherSideEndsIt() throws Exception {
        WebSocketSession app = linkedApp();
        CompletableFuture<NetChannel> opening = links.openNet("user1", null, "h", 1, TAG, 1024);
        socket.handleMessage(app, new TextMessage("{\"type\":\"opened\",\"channel\":1}"));
        NetChannel channel = opening.get(1, TimeUnit.SECONDS);

        channel.write("ping".getBytes(), 0, 4);
        BinaryMessage out = (BinaryMessage) sent(app).stream().filter(m -> m instanceof BinaryMessage).findFirst().orElseThrow();
        assertThat(out.getPayload().getInt(0)).isEqualTo(1);
        byte[] body = new byte[4];
        out.getPayload().position(4);
        out.getPayload().get(body);
        assertThat(new String(body)).isEqualTo("ping");

        socket.handleMessage(app, frame(1, "pong"));
        assertThat(new String(channel.input().readNBytes(4))).isEqualTo("pong");

        socket.handleMessage(app, new TextMessage("{\"type\":\"close\",\"channel\":1}"));
        assertThat(channel.input().read()).isEqualTo(-1);
        assertThat(channel.isOpen()).isFalse();
        assertThatThrownBy(() -> channel.write(new byte[] {1}, 0, 1)).isInstanceOf(IOException.class);
    }

    @Test
    void closingFromOurSideTellsTheApp() throws Exception {
        WebSocketSession app = linkedApp();
        CompletableFuture<NetChannel> opening = links.openNet("user1", null, "h", 1, TAG, 1024);
        socket.handleMessage(app, new TextMessage("{\"type\":\"opened\",\"channel\":1}"));

        opening.get(1, TimeUnit.SECONDS).close();

        assertThat(lastText(app)).isEqualTo("{\"type\":\"close\",\"channel\":1}");
    }

    @Test
    void anAppThatDoesNotOpenItFailsWithItsOwnWords() throws Exception {
        WebSocketSession app = linkedApp();
        CompletableFuture<NetChannel> opening = links.openNet("user1", null, "h", 1, TAG, 1024);

        socket.handleMessage(app, new TextMessage("{\"type\":\"open_failed\",\"channel\":1,\"reason\":\"the person did not approve\"}"));

        assertThatThrownBy(() -> opening.get(1, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
                .hasMessageContaining("the person did not approve");
    }

    @Test
    void anOpenThatTheAppAnswersTooLateIsClosedAgain() throws Exception {
        WebSocketSession app = linkedApp();
        CompletableFuture<NetChannel> opening = links.openNet("user1", null, "h", 1, TAG, 1024);
        assertThatThrownBy(() -> opening.get(2, TimeUnit.SECONDS)).hasMessageContaining("did not open");

        socket.handleMessage(app, new TextMessage("{\"type\":\"opened\",\"channel\":1}"));

        assertThat(lastText(app)).isEqualTo("{\"type\":\"close\",\"channel\":1}");
    }

    @Test
    void moreUnreadBytesThanTheCapEndTheConnection() throws Exception {
        WebSocketSession app = linkedApp();
        CompletableFuture<NetChannel> opening = links.openNet("user1", null, "h", 1, TAG, 8);
        socket.handleMessage(app, new TextMessage("{\"type\":\"opened\",\"channel\":1}"));
        NetChannel channel = opening.get(1, TimeUnit.SECONDS);

        socket.handleMessage(app, frame(1, "123456789"));

        assertThat(channel.isOpen()).isFalse();
        assertThat(lastText(app)).isEqualTo("{\"type\":\"close\",\"channel\":1}");
    }

    @Test
    void whenTheLinkEndsEveryWaitingOpenFailsAndEveryConnectionEnds() throws Exception {
        WebSocketSession app = linkedApp();
        CompletableFuture<NetChannel> first = links.openNet("user1", null, "h", 1, TAG, 1024);
        socket.handleMessage(app, new TextMessage("{\"type\":\"opened\",\"channel\":1}"));
        NetChannel open = first.get(1, TimeUnit.SECONDS);
        CompletableFuture<NetChannel> waiting = links.openNet("user1", null, "h", 2, TAG, 1024);

        socket.afterConnectionClosed(app, CloseStatus.NORMAL);

        assertThat(open.input().read()).isEqualTo(-1);
        assertThat(waiting).isCompletedExceptionally();
    }

    @Test
    void withNoAppLinkedTheOpenFailsAtOnceAndAFrameForNoConnectionIsDropped() throws Exception {
        assertThat(links.openNet("user1", null, "h", 1, TAG, 1024)).isCompletedExceptionally();
        WebSocketSession app = linkedApp();

        socket.handleMessage(app, frame(99, "stray"));
        socket.handleMessage(app, new TextMessage("{\"type\":\"close\",\"channel\":99}"));

        assertThat(links.devices("user1")).hasSize(1);
        verify(app, org.mockito.Mockito.never()).close(any(CloseStatus.class));
    }
}
