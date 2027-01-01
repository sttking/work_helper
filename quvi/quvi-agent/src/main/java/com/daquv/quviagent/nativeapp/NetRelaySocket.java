package com.daquv.quviagent.nativeapp;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.springframework.stereotype.Component;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.BinaryWebSocketHandler;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;

import com.daquv.quviagent.nativeapp.NativeLinks.From;
import com.daquv.quviagent.nativeapp.NativeLinks.NetTag;
import com.daquv.quviagent.nativeapp.NetRelayAdmission.Admitted;
import com.daquv.quviagent.support.JsonMappers;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;

/**
 * One connection of a conversation's sandbox: a socket whose binary frames are the bytes of a TCP connection the person's desktop app
 * opens from their PC. The socket is upgraded first and the connection opened after — the person may be asked to approve it, which
 * takes time — so what the sandbox sends meanwhile waits here. If the app does not open it, the socket closes with 1008 and the
 * app's own words as the reason. TLS is between the sandbox's client and the address: this side and the PC carry bytes they cannot read.
 */
@Slf4j
@Component
class NetRelaySocket extends BinaryWebSocketHandler {

    static final String PATH = "/net-relay";
    /** Where the other instance asks for a connection through an app linked here ({@link PeerChannel}). */
    static final String PEER_PATH = "/internal/instance/net";
    static final String PEER = "quring.net.peer";
    static final String ADMITTED = "quring.net.admitted";
    private static final String CONNECTION = "quring.net.connection";
    // The most bytes from the app that the sandbox has not taken yet; past it the connection ends (a bound on memory, not a policy).
    static final long READ_CAP = 8L * 1024 * 1024;
    private static final int MAX_FRAME_BYTES = 1024 * 1024;
    private static final int SEND_TIME_LIMIT_MS = 10_000;
    private static final int SEND_BUFFER_LIMIT_BYTES = 8 * 1024 * 1024;
    private static final int HIGH_WATER_BYTES = 1024 * 1024;
    private static final int CLOSE_REASON_MAX_BYTES = 123;

    private final NativeLinks links;
    private final ExecutorService readers = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "net-relay-reader");
        t.setDaemon(true);
        return t;
    });

    NetRelaySocket(NativeLinks links) {
        this.links = links;
    }

    @PreDestroy
    void stop() {
        readers.shutdownNow();
    }

    /** What one socket holds: the connection being opened or open, and the frames that came before it was. */
    private final class Connection {
        final WebSocketSession session;
        final List<byte[]> early = new ArrayList<>();
        volatile NetChannel channel;
        volatile boolean gone;
        // The other instance asked: it is told in words how the open went.
        final boolean peer;

        Connection(WebSocketSession raw, boolean peer) {
            this.peer = peer;
            this.session = new ConcurrentWebSocketSessionDecorator(raw, SEND_TIME_LIMIT_MS, SEND_BUFFER_LIMIT_BYTES);
        }

        synchronized void fromSandbox(byte[] bytes) throws IOException {
            if (channel == null) {
                early.add(bytes);
            } else {
                channel.write(bytes, 0, bytes.length);
            }
        }

        synchronized void opened(NetChannel c) {
            if (gone) {
                c.close();
                return;
            }
            channel = c;
            try {
                if (peer) {
                    session.sendMessage(new TextMessage(PeerChannel.OPENED));
                }
                for (byte[] bytes : early) {
                    c.write(bytes, 0, bytes.length);
                }
            } catch (IOException e) {
                c.close();
                end(CloseStatus.SERVER_ERROR);
                return;
            }
            early.clear();
            readers.execute(() -> pump(c));
        }

        // The app's bytes to the sandbox, held back while the sandbox's socket has too much queued.
        private void pump(NetChannel c) {
            byte[] buffer = new byte[64 * 1024];
            try (InputStream in = c.input()) {
                int n;
                while ((n = in.read(buffer)) >= 0) {
                    while (((ConcurrentWebSocketSessionDecorator) session).getBufferSize() > HIGH_WATER_BYTES && !gone) {
                        Thread.sleep(10);
                    }
                    if (gone) {
                        return;
                    }
                    session.sendMessage(new BinaryMessage(java.util.Arrays.copyOf(buffer, n)));
                }
                end(CloseStatus.NORMAL);
            } catch (IOException | RuntimeException e) {
                end(CloseStatus.SERVER_ERROR);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        void refused(Throwable failure) {
            Throwable cause = failure instanceof CompletionException && failure.getCause() != null ? failure.getCause() : failure;
            if (peer && cause instanceof LinkChannels.OpenFailed) {
                try {
                    session.sendMessage(new TextMessage(PeerChannel.FAILED + cause.getMessage()));
                } catch (IOException | RuntimeException e) {
                    // The close below says that it did not open.
                }
            }
            end(new CloseStatus(CloseStatus.POLICY_VIOLATION.getCode(), reasonOf(failure)));
        }

        void end(CloseStatus status) {
            gone = true;
            NetChannel c = channel;
            if (c != null) {
                c.close();
            }
            try {
                session.close(status);
            } catch (IOException | RuntimeException e) {
                // Already closed.
            }
        }
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession raw) {
        raw.setBinaryMessageSizeLimit(MAX_FRAME_BYTES);
        boolean peer = raw.getAttributes().containsKey(PEER);
        Connection connection = new Connection(raw, peer);
        raw.getAttributes().put(CONNECTION, connection);
        if (peer) {
            // Its first frame says what to open.
            return;
        }
        Admitted admitted = (Admitted) raw.getAttributes().get(ADMITTED);
        NetTag tag = new NetTag(admitted.sessionId(), admitted.title(), From.SANDBOX);
        answer(connection, links.openNetAnywhere(admitted.ownerId(), admitted.host(), admitted.port(), tag, READ_CAP));
    }

    @Override
    protected void handleTextMessage(WebSocketSession raw, TextMessage message) {
        Connection connection = (Connection) raw.getAttributes().get(CONNECTION);
        if (connection == null || !connection.peer || raw.getAttributes().putIfAbsent(ADMITTED, message) != null) {
            super.handleTextMessage(raw, message);
            return;
        }
        PeerChannel.Ask ask;
        try {
            ask = JsonMappers.STORED.readValue(message.getPayload(), PeerChannel.Ask.class);
        } catch (IOException e) {
            connection.end(CloseStatus.BAD_DATA);
            return;
        }
        // Only through an app linked here: the asker looked here because it is.
        answer(connection, links.openNet(ask.user(), null, ask.host(), ask.port(), ask.tag(), ask.readCap()));
    }

    private static void answer(Connection connection, CompletableFuture<NetChannel> opening) {
        opening.whenComplete((channel, failure) -> {
            if (failure != null) {
                connection.refused(failure);
            } else {
                connection.opened(channel);
            }
        });
    }

    @Override
    protected void handleBinaryMessage(WebSocketSession raw, BinaryMessage message) {
        Connection connection = (Connection) raw.getAttributes().get(CONNECTION);
        if (connection == null) {
            return;
        }
        java.nio.ByteBuffer payload = message.getPayload();
        byte[] bytes = new byte[payload.remaining()];
        payload.get(bytes);
        try {
            connection.fromSandbox(bytes);
        } catch (IOException e) {
            connection.end(CloseStatus.SERVER_ERROR);
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession raw, CloseStatus status) {
        Connection connection = (Connection) raw.getAttributes().remove(CONNECTION);
        if (connection != null) {
            connection.end(CloseStatus.NORMAL);
        }
    }

    @Override
    public void handleTransportError(WebSocketSession raw, Throwable error) {
        afterConnectionClosed(raw, CloseStatus.SERVER_ERROR);
    }

    /** The app's own words (or ours) cut to what a close frame holds, on a character's edge. */
    static String reasonOf(Throwable failure) {
        Throwable cause = failure instanceof CompletionException && failure.getCause() != null ? failure.getCause() : failure;
        String line = cause.getMessage() == null || cause.getMessage().isBlank()
                ? "the desktop app did not open this connection" : cause.getMessage().replaceAll("[\\r\\n]+", " ");
        StringBuilder out = new StringBuilder();
        int bytes = 0;
        for (int i = 0; i < line.length(); ) {
            int cp = line.codePointAt(i);
            int size = new String(Character.toChars(cp)).getBytes(StandardCharsets.UTF_8).length;
            if (bytes + size > CLOSE_REASON_MAX_BYTES) {
                break;
            }
            out.appendCodePoint(cp);
            bytes += size;
            i += Character.charCount(cp);
        }
        return out.toString();
    }

}
