package com.daquv.quviagent.nativeapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.issuer.IssuerSettings;
import com.daquv.quviagent.ops.DesktopLogs;

import jakarta.servlet.http.Cookie;

/**
 * invariant — the desktop app's socket is opened only by the app of a signed-in person on this site's own origin; it is a link
 * only after a valid hello; a newer link of a device replaces its older one unless the app says it holds both; a link does not outlive the sign-in it was opened with; and why it ended is kept as whoever ended it
 * said, not as the close that followed.
 *
 * Rule: SHL-C8, SHL-C19
 */
class NativeRelaySocketTest {

    private final NativeLinks links = new NativeLinks();
    private final LoginSessions sessions = mock(LoginSessions.class);
    private final Accounts accounts = mock(Accounts.class);
    private final DesktopLogs logs = mock(DesktopLogs.class);
    private final List<AppUpdateNotices.Waits> told = new ArrayList<>();
    private final NativeRelaySocket socket = new NativeRelaySocket(links, sessions, accounts,
            new StaticListableBeanFactory().getBeanProvider(LinkCalls.class),
            new StaticListableBeanFactory(Map.of("desktopLogs", logs)).getBeanProvider(DesktopLogs.class),
            new StaticListableBeanFactory(Map.of("notices", (AppUpdateNotices) told::add)).getBeanProvider(AppUpdateNotices.class), 60_000, 3_600_000);
    private final NativeRelayConfig.Gate gate = new NativeRelayConfig.Gate(sessions, accounts,
            IssuerSettings.of("https://quring.example", "", Duration.ofMinutes(5), Duration.ofMinutes(5), Duration.ofMinutes(5), Duration.ofDays(30)));

    NativeRelaySocketTest() {
        when(sessions.peek("cookie")).thenReturn(Optional.of("user1"));
        when(accounts.usable("user1")).thenReturn(Optional.of(mock(Account.class)));
    }

    @AfterEach
    void stop() {
        socket.stop();
    }

    private HandshakeResult handshake(String origin, String cookie) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/native/relay");
        if (origin != null) {
            request.addHeader("Origin", origin);
        }
        if (cookie != null) {
            request.setCookies(new Cookie("quvi_login", cookie));
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        Map<String, Object> attributes = new HashMap<>();
        boolean ok = gate.beforeHandshake(new ServletServerHttpRequest(request), new ServletServerHttpResponse(response), null, attributes);
        return new HandshakeResult(ok, response.getStatus(), attributes);
    }

    private record HandshakeResult(boolean ok, int status, Map<String, Object> attributes) {
    }

    private WebSocketSession open(Map<String, Object> attributes) {
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getAttributes()).thenReturn(attributes);
        when(session.isOpen()).thenReturn(true);
        when(session.getUri()).thenReturn(URI.create("ws://agent/native/relay"));
        socket.afterConnectionEstablished(session);
        return session;
    }

    private WebSocketSession linked(String device) throws Exception {
        return linked(device, "");
    }

    private WebSocketSession linked(String device, String more) throws Exception {
        WebSocketSession session = open(handshake("https://quring.example", "cookie").attributes());
        socket.handleMessage(session, new TextMessage("{\"type\":\"hello\",\"device\":\"" + device + "\",\"version\":\"1.0.0\"" + more + "}"));
        return session;
    }

    @Test
    void onlyTheAppOfASignedInPersonOnThisSitesOriginGetsThrough() {
        assertThat(handshake(null, "cookie").status()).as("no origin").isEqualTo(HttpStatus.FORBIDDEN.value());
        assertThat(handshake("https://evil.example", "cookie").ok()).as("another site").isFalse();
        assertThat(handshake("https://quring.example", null).status()).as("no sign-in").isEqualTo(HttpStatus.UNAUTHORIZED.value());
        assertThat(handshake("https://quring.example", "other").status()).as("a sign-in that is not live").isEqualTo(401);

        HandshakeResult ok = handshake("https://quring.example", "cookie");

        assertThat(ok.ok()).isTrue();
        assertThat(ok.attributes()).containsEntry(NativeRelaySocket.USER, "user1");
    }

    @Test
    void anAppThatRestartsIntoANewVersionIsWaitedForUntilItLinksAgain() throws Exception {
        WebSocketSession session = linked("Work PC");
        assertThat(links.isComingBack("user1")).as("linked, and nothing said").isFalse();

        socket.handleMessage(session, new TextMessage("{\"type\":\"restarting\"}"));
        socket.afterConnectionClosed(session, CloseStatus.NORMAL);
        assertThat(links.isLinked("user1")).isFalse();
        assertThat(links.isComingBack("user1")).isTrue();
        assertThat(links.isReachable("user1")).as("a call made meanwhile waits for it").isTrue();

        WebSocketSession again = linked("Work PC");
        assertThat(links.isComingBack("user1")).isFalse();
        socket.afterConnectionClosed(again, CloseStatus.NORMAL);
        assertThat(links.isComingBack("user1")).as("a quit of its own is not waited for").isFalse();
        assertThat(links.isReachable("user1")).isFalse();
    }

    @Test
    void aVersionThatWaitsIsRecordedAndTold() throws Exception {
        WebSocketSession session = linked("Work PC");

        socket.handleMessage(session, new TextMessage("{\"type\":\"update_waits\",\"version\":\"2.0.0\",\"since\":\"yesterday\",\"why\":\"열린 터미널\"}"));
        assertThat(told).as("a time that is none").isEmpty();

        socket.handleMessage(session, new TextMessage(
                "{\"type\":\"update_waits\",\"version\":\"2.0.0\",\"since\":\"2027-01-04T00:00:00Z\",\"why\":\"열린\\n터미널\"}"));
        assertThat(told).containsExactly(new AppUpdateNotices.Waits("user1", "Work PC", "1.0.0", "2.0.0",
                Instant.parse("2027-01-04T00:00:00Z"), "열린 터미널"));
    }

    @Test
    void aClosedAccountIsRefusedEvenWithALiveSession() {
        when(accounts.usable("user1")).thenReturn(Optional.empty());

        assertThat(handshake("https://quring.example", "cookie").status()).isEqualTo(401);
    }

    @Test
    void aValidHelloMakesTheLinkAndIsAnsweredReady() throws Exception {
        WebSocketSession session = linked("Work PC");

        verify(session).sendMessage(argThat(m -> m instanceof TextMessage t && t.getPayload().equals("{\"type\":\"ready\",\"user\":\"user1\",\"takes\":[\"restarting\",\"update_waits\"],\"follows\":true}")));
        assertThat(links.isLinked("user1")).isTrue();
        assertThat(links.devices("user1")).extracting(NativeLinks.Device::device).containsExactly("Work PC");
    }

    @Test
    void anythingButAValidHelloFirstClosesTheSocketAndLinksNothing() throws Exception {
        for (String first : new String[] {"{\"type\":\"open\"}", "not json", "{\"type\":\"hello\",\"device\":\"\",\"version\":\"1\"}",
                "{\"type\":\"hello\",\"device\":\"pc\",\"version\":\"<script>\"}"}) {
            WebSocketSession session = open(handshake("https://quring.example", "cookie").attributes());

            socket.handleMessage(session, new TextMessage(first));

            verify(session).close(CloseStatus.POLICY_VIOLATION);
        }
        assertThat(links.isLinked("user1")).isFalse();
    }

    @Test
    void aMessageNobodyActsOnIsAnsweredErrorAndChangesNothing() throws Exception {
        WebSocketSession session = linked("pc");

        socket.handleMessage(session, new TextMessage("{\"type\":\"surprise\"}"));

        verify(session).sendMessage(argThat(m -> m instanceof TextMessage t && t.getPayload().contains("\"type\":\"error\"")));
        assertThat(links.devices("user1")).hasSize(1);
    }

    @Test
    void aNewLinkOfTheSameDeviceReplacesTheOldOne() throws Exception {
        WebSocketSession first = linked("pc");
        WebSocketSession second = linked("pc");
        WebSocketSession other = linked("laptop");

        verify(first).close(argThat(s -> s.getCode() == 1008));
        verify(second, never()).close(any(CloseStatus.class));
        assertThat(links.devices("user1")).extracting(NativeLinks.Device::device).containsExactlyInAnyOrder("pc", "laptop");
        socket.afterConnectionClosed(other, CloseStatus.NORMAL);
        assertThat(links.devices("user1")).extracting(NativeLinks.Device::device).containsExactly("pc");
    }

    @Test
    void aLinkTheAppHoldsBesideItsOlderOneClosesNothingAndTheOlderIsStillTheOneAsked() throws Exception {
        WebSocketSession first = linked("pc");
        WebSocketSession second = linked("pc", ",\"beside\":true");

        verify(first, never()).close(any(CloseStatus.class));
        assertThat(links.devices("user1")).extracting(NativeLinks.Device::device).containsExactly("pc");
        links.send("user1", null, "{\"type\":\"x\"}");
        verify(first).sendMessage(argThat(m -> m instanceof TextMessage t && t.getPayload().equals("{\"type\":\"x\"}")));
        verify(second, never()).sendMessage(argThat(m -> m instanceof TextMessage t && t.getPayload().equals("{\"type\":\"x\"}")));

        socket.afterConnectionClosed(first, CloseStatus.SERVICE_RESTARTED);

        assertThat(links.isLinked("user1")).isTrue();
        assertThat(links.send("user1", "pc", "{\"type\":\"y\"}")).isTrue();
        verify(second).sendMessage(argThat(m -> m instanceof TextMessage t && t.getPayload().equals("{\"type\":\"y\"}")));
    }

    @Test
    void aLinkEndsWhenItsSignInDoesNotLiveAnyMore() throws Exception {
        WebSocketSession session = linked("pc");
        when(sessions.peek("cookie")).thenReturn(Optional.empty());

        socket.recheck();

        verify(session).close(CloseStatus.POLICY_VIOLATION);
        assertThat(links.isLinked("user1")).isFalse();
    }

    // The container reports a close the server asked for before close() returns.
    private void reportsItsCloseAtOnce(WebSocketSession session) throws Exception {
        doAnswer(call -> {
            socket.afterConnectionClosed(session, call.getArgument(0));
            return null;
        }).when(session).close(any(CloseStatus.class));
    }

    @Test
    void aLinkEndedWithItsSignInIsKeptAsThatAndOnce() throws Exception {
        reportsItsCloseAtOnce(linked("pc"));
        when(sessions.peek("cookie")).thenReturn(Optional.empty());

        socket.recheck();

        verify(logs).linkEvent("user1", "pc", "app unlinked — the sign-in ended");
        verify(logs, never()).linkEvent(any(), any(), contains("socket closed"));
    }

    @Test
    void aLinkReplacedByANewerOneIsKeptAsThat() throws Exception {
        reportsItsCloseAtOnce(linked("pc"));

        linked("pc");

        verify(logs).linkEvent("user1", "pc", "app unlinked — replaced by a newer link of this device");
        verify(logs, never()).linkEvent(any(), any(), contains("socket closed"));
    }

    @Test
    void aLinkThatReplacesThePersonsOnlyOneIsKnownAndEndsWithItsSignIn() throws Exception {
        reportsItsCloseAtOnce(linked("pc"));

        WebSocketSession second = linked("pc");

        assertThat(links.isLinked("user1")).isTrue();
        assertThat(links.send("user1", "pc", "{\"type\":\"x\"}")).isTrue();
        verify(second).sendMessage(argThat(m -> m instanceof TextMessage t && t.getPayload().equals("{\"type\":\"x\"}")));

        when(sessions.peek("cookie")).thenReturn(Optional.empty());
        socket.recheck();
        verify(second).close(CloseStatus.POLICY_VIOLATION);
    }

    @Test
    void aSocketThatClosedByItselfIsKeptWithItsCode() throws Exception {
        socket.afterConnectionClosed(linked("pc"), new CloseStatus(1006));

        verify(logs).linkEvent("user1", "pc", "app unlinked — socket closed (1006)");
    }

    @Test
    void aMessageGoesToTheNamedDeviceOrTheNewest() throws Exception {
        WebSocketSession pc = linked("pc");
        WebSocketSession laptop = linked("laptop");

        assertThat(links.send("user1", "pc", "{\"type\":\"x\"}")).isTrue();
        assertThat(links.send("user1", null, "{\"type\":\"y\"}")).isTrue();
        assertThat(links.send("user1", "gone", "{}")).isFalse();
        assertThat(links.send("nobody", null, "{}")).isFalse();

        verify(pc).sendMessage(argThat(m -> m instanceof TextMessage t && t.getPayload().equals("{\"type\":\"x\"}")));
        verify(laptop).sendMessage(argThat(m -> m instanceof TextMessage t && t.getPayload().equals("{\"type\":\"y\"}")));
    }
}
