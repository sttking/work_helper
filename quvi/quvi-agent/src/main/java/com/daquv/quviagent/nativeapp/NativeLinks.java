package com.daquv.quviagent.nativeapp;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;

/**
 * The desktop apps linked to this server now, by person. A link is the app's one socket ({@link NativeRelaySocket}); what the
 * rest of quring may ask is whether a person's app is linked and to send it a message.
 *
 * <p>Contract: state lives in this process. A person's link on another instance is not seen here (a deployment runs one agent).
 */
@Slf4j
@Component
public class NativeLinks {

    /** One linked app. {@code device} is the name the app gave itself. */
    public record Device(String userId, String device, String version, Instant since) {
    }

    /** What a connection through the PC is for, as the PC tells the person: the conversation, its title, and what opens it. */
    public record NetTag(String session, String title, From from) {
    }

    /** Who opens a connection through the PC: the sandbox, a registered MCP server, or quvi-data. */
    public enum From { SANDBOX, MCP, QUVI }

    /** What the registry holds per link — the socket and what the app said of itself. */
    static final class Link implements AppLink {
        // A domain's connection keeps at most this many bytes the app sent and nobody read yet — the SSH session reads them as they
        // come, so this bounds this process's memory, not a transfer.
        private static final long DOMAIN_READ_CAP = 8L * 1024 * 1024;

        final Device device;
        // What a message is sent on (it waits its turn), and the socket the container knows it by.
        final WebSocketSession session;
        final WebSocketSession raw;
        // Checked on a timer: the sign-in this link was opened with.
        final String loginCookie;
        final LinkChannels channels;
        final LinkQuestions questions;
        /** The app said that it tells what its own windows ask ({@link AppAsks}). */
        volatile boolean tellsAsks;
        private final List<Runnable> onEnd = new CopyOnWriteArrayList<>();
        private volatile boolean ended;
        private String endCause;

        Link(Device device, WebSocketSession session, WebSocketSession raw, String loginCookie, LinkChannels channels) {
            this.device = device;
            this.session = session;
            this.raw = raw;
            this.loginCookie = loginCookie;
            this.channels = channels;
            this.questions = new LinkQuestions(session, ANSWER_WAIT_MS);
        }

        @Override
        public String userId() {
            return device.userId();
        }

        @Override
        public String device() {
            return device.device();
        }

        @Override
        public boolean isOpen() {
            return !ended;
        }

        @Override
        public CompletableFuture<NetChannel> openDomain(String domain, String host, int port) {
            return channels.openDomain(domain, host, port, DOMAIN_READ_CAP, DOMAIN_OPEN_WAIT_MS);
        }

        @Override
        public boolean confirmHostKey(String domain, String host, String fingerprint) throws WaitExpired, InterruptedException {
            return questions.confirmHostKey(domain, host, fingerprint);
        }

        @Override
        public Optional<List<String>> prompt(String domain, String title, List<Prompt> prompts) throws WaitExpired, InterruptedException {
            return questions.prompt(domain, title, prompts);
        }

        @Override
        public boolean send(String json) {
            if (ended) {
                return false;
            }
            try {
                session.sendMessage(new TextMessage(json));
                return true;
            } catch (IOException | RuntimeException e) {
                return false;
            }
        }

        @Override
        public boolean sendWhenDrained(String json) {
            try {
                channels.waitDrained();
            } catch (IOException e) {
                return false;
            }
            return send(json);
        }

        @Override
        public Runnable whenEnded(Runnable fn) {
            onEnd.add(fn);
            if (ended && onEnd.remove(fn)) {
                fn.run();
            }
            return () -> onEnd.remove(fn);
        }

        /**
         * Why the link ends, for the record the person reads. The first cause stays: closing the socket reports its own close, on the
         * same thread, before the one who closed it goes on.
         */
        synchronized void endsBecause(String cause) {
            if (endCause == null) {
                endCause = cause;
            }
        }

        synchronized String endCause() {
            return endCause == null ? "socket closed" : endCause;
        }

        /** The socket ended: its connections, its questions and what runs over it end with it. */
        void ended() {
            ended = true;
            channels.ended();
            questions.ended();
            for (Runnable fn : onEnd) {
                if (onEnd.remove(fn)) {
                    try {
                        fn.run();
                    } catch (RuntimeException e) {
                        log.debug("a link's end listener failed: {}", e.getClass().getSimpleName());
                    }
                }
            }
        }
    }

    // The installer takes up to a minute, and the app then signs in and links again.
    static final Duration RESTART_WAIT = Duration.ofMinutes(3);

    private final Map<String, List<Link>> byPerson = new ConcurrentHashMap<>();
    private final Map<String, Instant> restarting = new ConcurrentHashMap<>();
    private final long openWaitMs;
    private final OtherLinks others;
    private final ScheduledExecutorService timers = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "native-links");
        t.setDaemon(true);
        return t;
    });

    /** @param openWaitMs how long the app has to open a connection — the person may be asked to approve it first */
    @Autowired
    NativeLinks(@Value("${quvi.agent.native.net-open-wait-ms:120000}") long openWaitMs, OtherLinks others) {
        this.openWaitMs = openWaitMs;
        this.others = others;
    }

    NativeLinks(long openWaitMs) {
        this(openWaitMs, OtherLinks.NONE);
    }

    NativeLinks() {
        this(120_000);
    }

    /** A link of a device that said hello. */
    Link newLink(Device device, WebSocketSession session, WebSocketSession raw, String loginCookie) {
        return new Link(device, session, raw, loginCookie, new LinkChannels(session, timers));
    }

    /**
     * One connection from the person's PC to {@code host:port}, opened by their newest linked app (or the one named {@code device}).
     * The app opens it only where it may and the person approved for that conversation; the future fails with the app's own words
     * when it does not, or when no app of the person is linked.
     *
     * @param readCap the most unread bytes from the app the connection keeps before it ends
     */
    public CompletableFuture<NetChannel> openNet(String userId, String device, String host, int port, NetTag tag, long readCap) {
        Link link = newest(userId, device);
        if (link == null) {
            return CompletableFuture.failedFuture(new IOException("no desktop app of this person is linked"));
        }
        return link.channels.openNet(host, port, tag, readCap, openWaitMs);
    }

    /** {@link #openNet} by the person's newest app, or by one linked to the other instance when none is linked here. */
    public CompletableFuture<NetChannel> openNetAnywhere(String userId, String host, int port, NetTag tag, long readCap) {
        Optional<CompletableFuture<NetChannel>> there = isLinked(userId) ? Optional.empty()
                : others.openNet(userId, host, port, tag, readCap);
        return there.orElseGet(() -> openNet(userId, null, host, port, tag, readCap));
    }

    /** The person's link of {@code device}, the newest of them — empty when that app is not linked to this instance. */
    public Optional<AppLink> link(String userId, String device) {
        return Optional.ofNullable(newest(userId, device));
    }

    // The person's newest link, or the newest of {@code device} when it is not null.
    Link newest(String userId, String device) {
        Link newest = null;
        for (Link l : byPerson.getOrDefault(userId, List.of())) {
            if (device == null || l.device.device().equals(device)) {
                newest = l;
            }
        }
        return newest;
    }

    /** Whether the person has an app linked to this instance. */
    public boolean isLinked(String userId) {
        List<Link> links = byPerson.get(userId);
        return links != null && !links.isEmpty();
    }

    /**
     * Whether the person's app said it restarts into a new version and is not back yet. A PC call made now waits for it as for any
     * app; past {@link #RESTART_WAIT} the app is taken to be gone.
     */
    public boolean isComingBack(String userId) {
        Instant left = restarting.get(userId);
        if (left == null || isLinked(userId)) {
            return false;
        }
        if (Instant.now().isBefore(left.plus(RESTART_WAIT))) {
            return true;
        }
        restarting.remove(userId, left);
        return false;
    }

    /**
     * Whether a PC call made here now reaches the person's app: linked here or to the other instance, or on its way back. An app that
     * restarted while this instance is being replaced links to the other one, and the turns that run here go on using it.
     */
    public boolean isReachable(String userId) {
        return isLinked(userId) || isComingBack(userId) || isLinkedAnywhere(userId);
    }

    /** The app of this link is about to end for its own restart. */
    void restarts(Link link) {
        restarting.put(link.device.userId(), Instant.now());
    }

    /** Whether the person has an app linked to this instance or to the other. */
    public boolean isLinkedAnywhere(String userId) {
        return isLinked(userId) || !others.devices(userId).isEmpty();
    }

    /** The apps linked here, or those linked to the other instance when none is. */
    public List<Device> devicesAnywhere(String userId) {
        List<Device> here = devices(userId);
        return here.isEmpty() ? others.devices(userId) : here;
    }

    /** The person's apps linked to this instance, oldest first; an app that holds two links is named once. */
    public List<Device> devices(String userId) {
        List<Link> links = byPerson.getOrDefault(userId, List.of());
        List<Device> out = new ArrayList<>();
        for (Link l : links) {
            out.removeIf(d -> d.device().equals(l.device.device()));
            out.add(l.device);
        }
        return out;
    }

    /**
     * One JSON text frame to the person's app named {@code device}, or to their newest when it is null.
     *
     * @return false when there is no such link or the send failed
     */
    public boolean send(String userId, String device, String json) {
        Link link = newest(userId, device);
        if (link == null) {
            return false;
        }
        try {
            link.session.sendMessage(new TextMessage(json));
            return true;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    /**
     * A new link. The same person's older link of the same device name is replaced and closed — unless the app says it holds both
     * ({@code beside}), its older one having been told that this server is being replaced: what runs over that one goes on, and it
     * stays the one asked.
     */
    void add(Link link, boolean beside) {
        restarting.remove(link.device.userId());
        List<Link> replaced = new ArrayList<>();
        // One step per person: an entry left empty is dropped, and a link put into a dropped entry is known to nobody.
        byPerson.compute(link.device.userId(), (k, held) -> {
            List<Link> links = held == null ? new CopyOnWriteArrayList<>() : held;
            for (Link old : links) {
                if (!old.device.device().equals(link.device.device())) {
                    continue;
                }
                if (beside) {
                    // The app closes the newer at once when it, too, is told of the replacement: a connection asked over it would be lost.
                    links.add(links.indexOf(old), link);
                    return links;
                }
                replaced.add(old);
            }
            links.add(link);
            links.removeAll(replaced);
            return links;
        });
        // After the step: a close reports itself on this thread and comes back to remove().
        for (Link old : replaced) {
            old.endsBecause("replaced by a newer link of this device");
            old.ended();
            close(old, new CloseStatus(CloseStatus.POLICY_VIOLATION.getCode(), "replaced by a newer link of this device"));
        }
    }

    void remove(WebSocketSession session) {
        List<Link> gone = new ArrayList<>();
        for (String userId : byPerson.keySet()) {
            byPerson.computeIfPresent(userId, (k, links) -> {
                links.stream().filter(l -> l.raw == session).forEach(gone::add);
                links.removeAll(gone);
                return links.isEmpty() ? null : links;
            });
        }
        gone.forEach(Link::ended);
    }

    List<Link> all() {
        List<Link> out = new ArrayList<>();
        byPerson.values().forEach(out::addAll);
        return out;
    }

    static void close(Link link, CloseStatus status) {
        try {
            link.session.close(status);
        } catch (IOException | RuntimeException e) {
            // Already closed.
        }
    }

    /** A deploy or restart: every app is told to come back (1012) and does, after its reconnect delay. */
    @PreDestroy
    void closeAll() {
        all().forEach(l -> {
            l.endsBecause("the server is stopping or restarting");
            l.ended();
            close(l, CloseStatus.SERVICE_RESTARTED);
        });
        timers.shutdownNow();
    }
}
