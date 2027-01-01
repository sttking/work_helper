package com.daquv.quviagent.nativeapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.ops.DesktopLogs;

/**
 * invariant — an instance that no longer opens turns keeps a person's app exactly as long as something here needs it, however long that
 * is, and then closes it as a restart does; only an app that said it can hold two links is told that a second one is wanted; an
 * instance that holds the place closes nothing.
 *
 * Rule: SHL-C20
 */
class LinkDrainTest {

    private static final String READY = "{\"type\":\"ready\",\"user\":\"maker\",\"instance\":\"a\",\"takes\":[\"restarting\",\"update_waits\"],\"follows\":true}";
    private static final String DRAINING = "{\"type\":\"draining\"}";

    private final NativeLinks links = new NativeLinks();
    private final LoginSessions sessions = mock(LoginSessions.class);
    private final Accounts accounts = mock(Accounts.class);
    private final Set<String> running = new HashSet<>();
    private final Set<String> calling = new HashSet<>();
    private boolean opensTurns = true;
    private final LinkDrain drain = new LinkDrain(links, "a", () -> opensTurns, () -> running, () -> List.of(calling::contains), 0);
    private final NativeRelaySocket socket = new NativeRelaySocket(links, sessions, accounts,
            new StaticListableBeanFactory().getBeanProvider(LinkCalls.class),
            new StaticListableBeanFactory().getBeanProvider(LinkWorkSpace.class),
            new StaticListableBeanFactory().getBeanProvider(DesktopLogs.class),
            new StaticListableBeanFactory().getBeanProvider(AppUpdateNotices.class), drain, 60_000, 3_600_000);

    private final class App {
        final List<String> got = new CopyOnWriteArrayList<>();
        final AtomicReference<CloseStatus> closed = new AtomicReference<>();

        App(boolean handover) throws Exception {
            when(sessions.peek("cookie")).thenReturn(Optional.of("maker"));
            when(accounts.usable("maker")).thenReturn(Optional.of(mock(Account.class)));
            Map<String, Object> attributes = new HashMap<>();
            attributes.put(NativeRelaySocket.USER, "maker");
            attributes.put(NativeRelaySocket.COOKIE, "cookie");
            WebSocketSession session = mock(WebSocketSession.class);
            when(session.getAttributes()).thenReturn(attributes);
            when(session.getUri()).thenReturn(URI.create("ws://agent/native/relay"));
            when(session.isOpen()).thenAnswer(i -> closed.get() == null);
            Mockito.doAnswer(i -> got.add(((TextMessage) i.getArgument(0)).getPayload())).when(session).sendMessage(Mockito.any());
            Mockito.doAnswer(i -> closed.compareAndSet(null, i.getArgument(0))).when(session).close(Mockito.any());
            socket.afterConnectionEstablished(session);
            socket.handleMessage(session, new TextMessage("{\"type\":\"hello\",\"device\":\"" + (handover ? "new" : "old") + "\",\"version\":\"1.0.0\""
                    + (handover ? ",\"handover\":true" : "") + "}"));
        }
    }

    private void looks(int times) {
        for (int i = 0; i < times; i++) {
            drain.look();
        }
    }

    @AfterEach
    void stop() {
        socket.stop();
    }

    @Test
    void anAppThatCanHoldTwoLinksIsToldOnce_andOneOfBeforeIsNotTold() throws Exception {
        App able = new App(true);
        App old = new App(false);
        running.add("maker");
        looks(3);
        assertThat(able.got).as("while it opens turns").containsExactly(READY);

        opensTurns = false;
        looks(3);

        assertThat(able.got).containsExactly(READY, DRAINING);
        assertThat(old.got).containsExactly(READY);
    }

    @Test
    void anAppThatLinksToADrainingInstanceIsToldRightAfterReady() throws Exception {
        opensTurns = false;

        assertThat(new App(true).got).containsExactly(READY, DRAINING);
    }

    @Test
    void theLinkStaysWhileATurnOrACallHereNeedsIt_andIsThenClosedAsARestart() throws Exception {
        App app = new App(false);
        opensTurns = false;
        running.add("maker");
        looks(5_000);
        assertThat(app.closed.get()).as("hours of a running turn").isNull();

        running.clear();
        calling.add("maker");
        looks(2);
        assertThat(app.closed.get()).as("a call still out").isNull();

        calling.clear();
        looks(1);
        assertThat(app.closed.get()).isEqualTo(CloseStatus.SERVICE_RESTARTED);
        assertThat(links.isLinked("maker")).isFalse();
    }

    @Test
    void aPlaceThatComesBackKeepsTheLinks_andLeavingAgainTellsAgain() throws Exception {
        App app = new App(true);
        opensTurns = false;
        looks(1);
        opensTurns = true;
        looks(3);
        assertThat(app.closed.get()).isNull();

        running.add("maker");
        opensTurns = false;
        looks(2);

        assertThat(app.got).containsExactly(READY, DRAINING, DRAINING);
        assertThat(app.closed.get()).isNull();
    }

    @Test
    void whenTheStateCannotBeReadNothingIsClosed() throws Exception {
        LinkDrain blind = new LinkDrain(links, "a", () -> {
            throw new IllegalStateException("db away");
        }, () -> running, List::of, 0);
        App app = new App(false);

        blind.look();
        blind.look();

        assertThat(app.closed.get()).isNull();
    }
}
