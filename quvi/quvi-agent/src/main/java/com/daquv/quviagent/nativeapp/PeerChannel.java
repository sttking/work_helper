package com.daquv.quviagent.nativeapp;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.daquv.quviagent.nativeapp.LinkChannels.OpenFailed;
import com.daquv.quviagent.nativeapp.NativeLinks.NetTag;
import com.daquv.quviagent.support.JsonMappers;

/**
 * A connection through an app linked to the other instance: its bytes ride a WebSocket to that instance, which opened it from the
 * person's PC. The first frame says what to open; the answer is one text frame, {@link #OPENED} or {@link #FAILED} and the app's words.
 */
final class PeerChannel implements WebSocket.Listener, NetChannel.Carrier {

    static final String OPENED = "opened";
    static final String FAILED = "failed ";
    private static final long SEND_WAIT_SECONDS = 30;
    // Longer than any instance waits for its app, so the app's own answer comes first.
    private static final long OPEN_WAIT_SECONDS = 600;

    /** What the other instance is asked to open. */
    record Ask(String user, String host, int port, NetTag tag, long readCap) {
    }

    private final CompletableFuture<NetChannel> opened = new CompletableFuture<>();
    // The answer can overtake the end of the question's send, and until that end the socket refuses the next one.
    private final CompletableFuture<Void> asked = new CompletableFuture<>();
    private final NetChannel channel;
    private final StringBuilder text = new StringBuilder();
    private volatile WebSocket socket;

    private PeerChannel(long readCap) {
        this.channel = new NetChannel(0, this, readCap);
    }

    static CompletableFuture<NetChannel> open(HttpClient http, URI uri, String authorization, Ask ask) {
        PeerChannel peer = new PeerChannel(ask.readCap());
        http.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(5)).header("Authorization", authorization).buildAsync(uri, peer)
                .thenCompose(ws -> ws.sendText(JsonMappers.DEFAULT.valueToTree(ask).toString(), true))
                .whenComplete((ws, failure) -> {
                    if (failure != null) {
                        peer.ends(new IOException("the instance that holds the desktop app's link did not take the connection", failure));
                    } else {
                        peer.asked.complete(null);
                    }
                });
        peer.opened.orTimeout(OPEN_WAIT_SECONDS, TimeUnit.SECONDS).whenComplete((c, failure) -> {
            if (failure != null) {
                peer.abort();
            }
        });
        return peer.opened;
    }

    private void abort() {
        WebSocket ws = socket;
        if (ws != null) {
            ws.abort();
        }
    }

    private void ends(IOException why) {
        opened.completeExceptionally(why);
        channel.remoteEnded();
    }

    @Override
    public void onOpen(WebSocket ws) {
        socket = ws;
        ws.request(1);
    }

    @Override
    public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
        text.append(data);
        if (last) {
            String said = text.toString();
            text.setLength(0);
            if (OPENED.equals(said)) {
                // Off the thread that ends the send: whoever waits for the opening may write at once, and that write needs the thread.
                asked.thenRunAsync(() -> opened.complete(channel));
            } else if (said.startsWith(FAILED)) {
                opened.completeExceptionally(new OpenFailed(said.substring(FAILED.length())));
            }
        }
        ws.request(1);
        return null;
    }

    @Override
    public CompletionStage<?> onBinary(WebSocket ws, ByteBuffer data, boolean last) {
        byte[] bytes = new byte[data.remaining()];
        data.get(bytes);
        channel.remoteData(bytes);
        ws.request(1);
        return null;
    }

    @Override
    public CompletionStage<?> onClose(WebSocket ws, int status, String reason) {
        ends(new IOException(reason == null || reason.isBlank() ? "the desktop app is no longer linked" : reason));
        return null;
    }

    @Override
    public void onError(WebSocket ws, Throwable error) {
        ends(new IOException("the connection to the instance that holds the app's link broke", error));
    }

    @Override
    public synchronized void send(int ignored, byte[] bytes, int off, int len) throws IOException {
        try {
            socket.sendBinary(ByteBuffer.wrap(Arrays.copyOfRange(bytes, off, off + len)), true).get(SEND_WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (ExecutionException | TimeoutException e) {
            throw new IOException("the link could not take the bytes", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted while waiting for the link", e);
        }
    }

    @Override
    public void release(int ignored, boolean tellApp) {
        WebSocket ws = socket;
        if (tellApp && ws != null) {
            ws.sendClose(WebSocket.NORMAL_CLOSURE, "").whenComplete((w, failure) -> {
                if (failure != null) {
                    ws.abort();
                }
            });
        }
    }
}
