package com.daquv.quviagent.nativeapp;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;

import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.Words;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The connections one app's link carries. A connection is a channel number the server picks; the app answers {@code opened} or
 * {@code open_failed}, bytes ride binary frames {@code [u32 big-endian channel][payload]}, and {@code close} ends one from either side.
 *
 * <p>Contract: an {@code opened} that comes after its wait ran out is closed again. A frame for a channel nobody holds is dropped.
 * When the link ends every waiting open fails and every connection ends.
 */
final class LinkChannels implements NetChannel.Carrier {

    /** The app could not open the connection asked for — its own words, or that it did not answer in time. */
    static final class OpenFailed extends IOException {
        OpenFailed(String message) {
            super(message);
        }
    }

    private static final int HIGH_WATER_BYTES = 1024 * 1024;
    private static final long DRAIN_WAIT_MS = 30_000;
    private static final long DRAIN_POLL_MS = 10;

    private record Opening(CompletableFuture<NetChannel> done, long readCap) {
    }

    private final WebSocketSession session;
    private final ScheduledExecutorService timers;
    private final AtomicInteger next = new AtomicInteger(1);
    private final Map<Integer, Opening> opening = new ConcurrentHashMap<>();
    private final Map<Integer, NetChannel> open = new ConcurrentHashMap<>();
    // Channels whose wait ended before the app opened them.
    private final Set<Integer> late = ConcurrentHashMap.newKeySet();
    private volatile boolean ended;

    LinkChannels(WebSocketSession session, ScheduledExecutorService timers) {
        this.session = session;
        this.timers = timers;
    }

    CompletableFuture<NetChannel> openNet(String host, int port, NativeLinks.NetTag tag, long readCap, long waitMs) {
        ObjectNode net = JsonMappers.DEFAULT.createObjectNode();
        net.put("session", tag.session());
        if (tag.title() == null) {
            net.putNull("title");
        } else {
            net.put("title", tag.title());
        }
        net.put("from", tag.from().name().toLowerCase(Locale.ROOT));
        return open("", host, port, net, readCap, waitMs, "the app did not open " + host + ":" + port + " in time");
    }

    /** A connection to an address the app pinned for {@code domain} — the app refuses any other. */
    CompletableFuture<NetChannel> openDomain(String domain, String host, int port, long readCap, long waitMs) {
        return open(domain, host, port, null, readCap, waitMs,
                Words.say("link.openLate", "host", host, "port", port, "seconds", waitMs / 1000));
    }

    private CompletableFuture<NetChannel> open(String domain, String host, int port, ObjectNode net, long readCap, long waitMs, String late) {
        CompletableFuture<NetChannel> done = new CompletableFuture<>();
        if (ended) {
            done.completeExceptionally(new IOException("the desktop app is no longer linked"));
            return done;
        }
        int channel = next.getAndIncrement();
        opening.put(channel, new Opening(done, readCap));
        timers.schedule(() -> {
            if (opening.remove(channel) != null) {
                this.late.add(channel);
                done.completeExceptionally(new OpenFailed(late));
            }
        }, waitMs, TimeUnit.MILLISECONDS);
        ObjectNode message = JsonMappers.DEFAULT.createObjectNode().put("type", "open").put("channel", channel).put("domain", domain)
                .put("host", host).put("port", port);
        if (net != null) {
            message.set("net", net);
        }
        try {
            session.sendMessage(new TextMessage(message.toString()));
        } catch (IOException | RuntimeException e) {
            if (opening.remove(channel) != null) {
                done.completeExceptionally(new IOException("the open could not be sent to the app", e));
            }
        }
        return done;
    }

    /** A message about channels — false when it is not one. */
    boolean handle(JsonNode message) {
        String type = message.path("type").asText("");
        if (!message.path("channel").canConvertToInt() || !message.path("channel").isIntegralNumber()) {
            return false;
        }
        int channel = message.path("channel").asInt();
        switch (type) {
            case "opened" -> {
                Opening waiting = opening.remove(channel);
                if (waiting == null) {
                    if (late.remove(channel)) {
                        sendClose(channel);
                    }
                    return true;
                }
                NetChannel c = new NetChannel(channel, this, waiting.readCap());
                open.put(channel, c);
                waiting.done().complete(c);
                return true;
            }
            case "open_failed" -> {
                Opening waiting = opening.remove(channel);
                if (waiting != null) {
                    String reason = message.path("reason").asText("");
                    waiting.done().completeExceptionally(new OpenFailed(reason.isBlank() ? "the app could not open the connection" : reason));
                }
                return true;
            }
            case "close" -> {
                NetChannel c = open.remove(channel);
                if (c != null) {
                    c.remoteEnded();
                }
                return true;
            }
            default -> {
                return false;
            }
        }
    }

    /** One binary frame from the app: the channel number, then its bytes. */
    void data(ByteBuffer frame) {
        if (frame.remaining() < 4) {
            return;
        }
        int channel = frame.getInt();
        byte[] bytes = new byte[frame.remaining()];
        frame.get(bytes);
        NetChannel c = open.get(channel);
        if (c != null) {
            c.remoteData(bytes);
        }
    }

    /** Bytes toward the app, after waiting for its link to take more. */
    @Override
    public void send(int channel, byte[] bytes, int off, int len) throws IOException {
        if (ended) {
            throw new IOException("the desktop app is no longer linked");
        }
        waitDrained();
        ByteBuffer frame = ByteBuffer.allocate(4 + len);
        frame.putInt(channel).put(bytes, off, len).flip();
        try {
            session.sendMessage(new BinaryMessage(frame));
        } catch (RuntimeException e) {
            throw new IOException("the link could not take the bytes", e);
        }
    }

    void waitDrained() throws IOException {
        if (!(session instanceof ConcurrentWebSocketSessionDecorator decorator)) {
            return;
        }
        long until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(DRAIN_WAIT_MS);
        while (decorator.getBufferSize() > HIGH_WATER_BYTES) {
            if (ended || System.nanoTime() > until) {
                throw new IOException("the link is too slow to take more");
            }
            try {
                Thread.sleep(DRAIN_POLL_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted while waiting for the link", e);
            }
        }
    }

    @Override
    public void release(int channel, boolean tellApp) {
        open.remove(channel);
        if (tellApp) {
            sendClose(channel);
        }
    }

    private void sendClose(int channel) {
        if (ended) {
            return;
        }
        try {
            session.sendMessage(new TextMessage(JsonMappers.DEFAULT.createObjectNode().put("type", "close").put("channel", channel).toString()));
        } catch (IOException | RuntimeException e) {
            // The link is going away; its end closes the channel.
        }
    }

    /** Whether a connection through this link is open or being opened. */
    boolean inUse() {
        return !open.isEmpty() || !opening.isEmpty();
    }

    /** The link ended: every waiting open fails and every connection ends. */
    void ended() {
        ended = true;
        opening.values().forEach(o -> o.done().completeExceptionally(new IOException("the desktop app is no longer linked")));
        opening.clear();
        open.values().forEach(NetChannel::remoteEnded);
        open.clear();
    }
}
