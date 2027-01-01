package com.daquv.quviagent.nativeapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockito.ArgumentCaptor;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.nativeapp.NetRelayAdmission.Admitted;

/**
 * boundary — one connection of a sandbox over its socket: the sandbox's bytes wait until the app has opened the connection and then
 * reach it in order, the app's bytes reach the sandbox, an app that does not open it closes the socket with 1008 and its own words, and
 * either side ending ends the other.
 *
 * <p>Only the app's bytes and its close reach the sandbox on a thread of their own: a test takes them from {@link #toSandbox} when they
 * come, however long a loaded machine takes. All else is done when the call returns. The bounds below only end a test that hangs.
 *
 * Rule: SHL-C10, SBX-I14
 */
@Timeout(120)
class NetRelaySocketTest {

    private final NativeLinks links = new NativeLinks(120_000);
    /** What the sandbox's socket was told, in order: the {@link WebSocketMessage}s sent and the {@link CloseStatus} it was closed with. */
    private final BlockingQueue<Object> toSandbox = new LinkedBlockingQueue<>();
    private final LoginSessions loginSessions = mock(LoginSessions.class);
    private final Accounts accounts = mock(Accounts.class);
    private final NativeRelaySocket appSocket = new NativeRelaySocket(links, loginSessions, accounts, 60_000, 3_600_000);
    private final NetRelaySocket socket = new NetRelaySocket(links);

    NetRelaySocketTest() {
        when(loginSessions.peek("cookie")).thenReturn(Optional.of("maker"));
        when(accounts.usable("maker")).thenReturn(Optional.of(mock(Account.class)));
    }

    @AfterEach
    void stop() {
        socket.stop();
        appSocket.stop();
        links.closeAll();
    }

    private WebSocketSession app() throws Exception {
        Map<String, Object> attributes = new HashMap<>();
        attributes.put(NativeRelaySocket.USER, "maker");
        attributes.put(NativeRelaySocket.COOKIE, "cookie");
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getAttributes()).thenReturn(attributes);
        when(session.isOpen()).thenReturn(true);
        when(session.getUri()).thenReturn(URI.create("ws://agent/native/relay"));
        appSocket.afterConnectionEstablished(session);
        appSocket.handleMessage(session, new TextMessage("{\"type\":\"hello\",\"device\":\"pc\",\"version\":\"1.0.0\"}"));
        return session;
    }

    private WebSocketSession sandbox() throws Exception {
        Map<String, Object> attributes = new HashMap<>();
        attributes.put(NetRelaySocket.ADMITTED, new Admitted("s1", "maker", "Q4 numbers", "db.corp", 5432));
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getAttributes()).thenReturn(attributes);
        when(session.isOpen()).thenReturn(true);
        doAnswer(told -> toSandbox.add(told.getArgument(0))).when(session).sendMessage(any());
        doAnswer(told -> toSandbox.add(told.getArgument(0))).when(session).close(any());
        return session;
    }

    private static BinaryMessage frame(int channel, String payload) {
        byte[] bytes = payload.getBytes();
        ByteBuffer b = ByteBuffer.allocate(4 + bytes.length);
        b.putInt(channel).put(bytes).flip();
        return new BinaryMessage(b);
    }

    private static String text(WebSocketMessage<?> m) {
        return m instanceof TextMessage t ? t.getPayload() : null;
    }

    @Test
    void whatTheSandboxSendsBeforeTheAppOpensItWaitsAndThenGoesInOrderAndTheAppsBytesComeBack() throws Exception {
        WebSocketSession app = app();
        WebSocketSession sandbox = sandbox();

        socket.afterConnectionEstablished(sandbox);
        socket.handleMessage(sandbox, new BinaryMessage("hello ".getBytes()));
        ArgumentCaptor<WebSocketMessage<?>> sent = ArgumentCaptor.forClass(WebSocketMessage.class);
        verify(app, atLeastOnce()).sendMessage(sent.capture());
        String open = sent.getAllValues().stream().map(NetRelaySocketTest::text).filter(t -> t != null && t.contains("\"type\":\"open\"")).findFirst().orElseThrow();
        assertThat(open).contains("\"host\":\"db.corp\"", "\"port\":5432")
                .contains("\"net\":{\"session\":\"s1\",\"title\":\"Q4 numbers\",\"from\":\"sandbox\"}");
        assertThat(sent.getAllValues()).as("nothing of the sandbox's reached the app yet").noneMatch(m -> m instanceof BinaryMessage);

        appSocket.handleMessage(app, new TextMessage("{\"type\":\"opened\",\"channel\":1}"));
        socket.handleMessage(sandbox, new BinaryMessage("world".getBytes()));
        ArgumentCaptor<WebSocketMessage<?>> after = ArgumentCaptor.forClass(WebSocketMessage.class);
        verify(app, atLeast(4)).sendMessage(after.capture());
        String bytes = after.getAllValues().stream().filter(m -> m instanceof BinaryMessage).map(m -> {
            ByteBuffer p = ((BinaryMessage) m).getPayload().duplicate();
            p.position(4);
            byte[] b = new byte[p.remaining()];
            p.get(b);
            return new String(b);
        }).reduce("", String::concat);
        assertThat(bytes).isEqualTo("hello world");

        appSocket.handleMessage(app, frame(1, "reply"));
        assertThat(toSandbox.take()).isInstanceOfSatisfying(BinaryMessage.class, m -> assertThat(new String(m.getPayload().array())).isEqualTo("reply"));
    }

    @Test
    void anAppThatDoesNotOpenItClosesTheSandboxsSocketWithItsOwnWords() throws Exception {
        WebSocketSession app = app();
        WebSocketSession sandbox = sandbox();
        socket.afterConnectionEstablished(sandbox);

        appSocket.handleMessage(app, new TextMessage("{\"type\":\"open_failed\",\"channel\":1,\"reason\":\"the person did not approve\"}"));

        assertThat(toSandbox).containsExactly(new CloseStatus(1008, "the person did not approve"));
    }

    @Test
    void eitherSideEndingEndsTheOther() throws Exception {
        WebSocketSession app = app();
        WebSocketSession sandbox = sandbox();
        socket.afterConnectionEstablished(sandbox);
        appSocket.handleMessage(app, new TextMessage("{\"type\":\"opened\",\"channel\":1}"));
        verify(app, atLeastOnce()).sendMessage(any());

        appSocket.handleMessage(app, new TextMessage("{\"type\":\"close\",\"channel\":1}"));
        assertThat(toSandbox.take()).isEqualTo(CloseStatus.NORMAL);

        WebSocketSession second = sandbox();
        socket.afterConnectionEstablished(second);
        appSocket.handleMessage(app, new TextMessage("{\"type\":\"opened\",\"channel\":2}"));
        verify(app, atLeastOnce()).sendMessage(any());
        socket.afterConnectionClosed(second, CloseStatus.NORMAL);
        ArgumentCaptor<WebSocketMessage<?>> sent = ArgumentCaptor.forClass(WebSocketMessage.class);
        verify(app, atLeastOnce()).sendMessage(sent.capture());
        assertThat(sent.getAllValues().stream().map(NetRelaySocketTest::text)).contains("{\"type\":\"close\",\"channel\":2}");
    }

    @Test
    void theClosingWordsAreCutToWhatACloseFrameHoldsOnACharactersEdge() {
        String reason = NetRelaySocket.reasonOf(new java.io.IOException("가".repeat(100)));

        assertThat(reason.getBytes(java.nio.charset.StandardCharsets.UTF_8).length).isLessThanOrEqualTo(123);
        assertThat(reason).matches("가+");
        assertThat(NetRelaySocket.reasonOf(new java.io.IOException(""))).isEqualTo("the desktop app did not open this connection");
    }
}
