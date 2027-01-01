package com.daquv.quviagent.push;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/** Phones linked to one instance: each keeps what it was sent and, unless told otherwise, answers that it showed it. */
public final class TestPhones {

    private final PhoneLinks links;
    private final PhoneSocket socket;
    private final List<String> taken = new CopyOnWriteArrayList<>();
    private final List<String> frames = new CopyOnWriteArrayList<>();
    private volatile String outcome = "shown";

    private TestPhones(PhoneLinks links, PhoneStore store, Predicate<String> usable) {
        this.links = links;
        this.socket = new PhoneSocket(store, links, usable);
    }

    /** The application's own instance; its context is asked for the package's bean. */
    public static TestPhones of(org.springframework.context.ApplicationContext app) {
        return new TestPhones(app.getBean(PhoneLinks.class), app.getBean(PhoneStore.class), person -> true);
    }

    /** Another instance beside it on the same database. It looks only when {@link #taken} is read. */
    public static TestPhones besides(PhoneStore store, AtomicBoolean takesPhones, Predicate<PhoneStore.Notice> stands,
                                     Predicate<String> usable, Clock clock) {
        PhoneLinks links = new PhoneLinks(store, usable, () -> true, takesPhones::get, clock, 3_600_000);
        links.onlyWhat(stands);
        return new TestPhones(links, store, usable);
    }

    /** A key of a phone; short names stand for whole keys. */
    public static String key(String phone) {
        return phone + "-0123456789012345678901234567890123456789";
    }

    /** One link, open until closed from either side. */
    public final class Link {
        public final int status;
        private final String phone;
        private final WebSocketSession raw = mock(WebSocketSession.class);
        public volatile CloseStatus closed;

        private Link(String phone, String authorization) {
            this.phone = phone;
            MockHttpServletRequest request = new MockHttpServletRequest("GET", PhoneSocket.PATH);
            request.setQueryString("every=60");
            if (authorization != null) {
                request.addHeader("Authorization", authorization);
            }
            MockHttpServletResponse response = new MockHttpServletResponse();
            Map<String, Object> attributes = new HashMap<>();
            boolean open = socket.beforeHandshake(new ServletServerHttpRequest(request), new ServletServerHttpResponse(response),
                    null, attributes);
            status = open ? 101 : response.getStatus();
            if (!open) {
                return;
            }
            when(raw.getAttributes()).thenReturn(attributes);
            when(raw.isOpen()).thenAnswer(i -> closed == null);
            try {
                doAnswer(i -> {
                    got(((TextMessage) i.getArgument(0)).getPayload());
                    return null;
                }).when(raw).sendMessage(any());
                doAnswer(i -> {
                    closed = i.getArgument(0);
                    socket.afterConnectionClosed(raw, closed);
                    return null;
                }).when(raw).close(any(CloseStatus.class));
            } catch (IOException e) {
                throw new AssertionError(e);
            }
            socket.afterConnectionEstablished(raw);
        }

        private void got(String frame) throws Exception {
            JsonNode m = JsonMappers.DEFAULT.readTree(frame);
            frames.add(frame);
            if ("notice".equals(m.path("type").asText())) {
                taken.add(phone + " " + m.path("kind").asText() + " " + m.path("path").asText());
                if (outcome != null) {
                    say("{\"type\":\"received\",\"id\":\"" + m.path("id").asText() + "\",\"outcome\":\"" + outcome + "\"}");
                }
            }
        }

        public void say(String frame) throws Exception {
            socket.handleMessage(raw, new TextMessage(frame));
        }

        /** The phone goes away. */
        public void drop() {
            closed = CloseStatus.NO_CLOSE_FRAME;
            socket.afterConnectionClosed(raw, closed);
        }
    }

    public Link connect(String phone) {
        return new Link(phone, "Bearer " + key(phone));
    }

    public Link knock(String authorization) {
        return new Link("?", authorization);
    }

    /** What the phones say to a notice from now on; null says nothing. */
    public void answer(String outcome) {
        this.outcome = outcome;
    }

    /** What reached the phones so far. */
    public List<String> taken() {
        links.look();
        return new ArrayList<>(taken);
    }

    public List<String> frames() {
        return new ArrayList<>(frames);
    }

    public void reset() {
        links.look();
        taken.clear();
        frames.clear();
        outcome = "shown";
    }
}
