package com.daquv.quviagent.remotedir;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import com.daquv.quviagent.issuer.AuthCookies;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** The desktop app's link as the shell speaks it: hello, the domain's channels relayed to their address, the person's answers. */
final class TestAppLink implements AutoCloseable {
    final List<String> opens = new CopyOnWriteArrayList<>();
    final List<String> hostKeys = new CopyOnWriteArrayList<>();
    final BlockingQueue<JsonNode> results = new LinkedBlockingQueue<>();
    /** What came for the work space: the {@code shell_*} and {@code sftp_*} messages, in order. */
    final BlockingQueue<JsonNode> workSpace = new LinkedBlockingQueue<>();
    final AtomicReference<Boolean> acceptHostKey = new AtomicReference<>(true);
    private final Map<Integer, Socket> channels = new ConcurrentHashMap<>();
    private final BlockingQueue<String> ready = new LinkedBlockingQueue<>();
    private final WebSocket socket;

    private static final ObjectMapper JSON = new ObjectMapper();

    TestAppLink(HttpClient http, int port, String cookie) throws Exception {
        this(http, port, cookie, "pc");
    }

    TestAppLink(HttpClient http, int port, String cookie, String device) throws Exception {
        StringBuilder text = new StringBuilder();
        ByteArrayOutputStream binary = new ByteArrayOutputStream();
        socket = http.newWebSocketBuilder().header("Cookie", AuthCookies.LOGIN + "=" + cookie).header("Origin", "https://quring.example")
                .buildAsync(URI.create("ws://127.0.0.1:" + port + "/native/relay"), new WebSocket.Listener() {
                    @Override
                    public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
                        text.append(data);
                        if (last) {
                            String m = text.toString();
                            text.setLength(0);
                            onMessage(m);
                        }
                        ws.request(1);
                        return null;
                    }

                    @Override
                    public CompletionStage<?> onBinary(WebSocket ws, ByteBuffer data, boolean last) {
                        byte[] part = new byte[data.remaining()];
                        data.get(part);
                        binary.write(part, 0, part.length);
                        if (last) {
                            ByteBuffer frame = ByteBuffer.wrap(binary.toByteArray());
                            binary.reset();
                            Socket s = channels.get(frame.getInt());
                            if (s != null) {
                                try {
                                    s.getOutputStream().write(frame.array(), 4, frame.remaining());
                                } catch (IOException e) {
                                    // The address went; its close tells quring.
                                }
                            }
                        }
                        ws.request(1);
                        return null;
                    }
                }).get(10, TimeUnit.SECONDS);
        send("{\"type\":\"hello\",\"device\":\"" + device + "\",\"version\":\"1.0.0\"}");
        assertThat(ready.poll(10, TimeUnit.SECONDS)).isEqualTo("ready");
    }

    private synchronized void send(String text) {
        socket.sendText(text, true).join();
    }

    private synchronized void send(ByteBuffer frame) {
        socket.sendBinary(frame, true).join();
    }

    private void onMessage(String raw) {
        JsonNode m;
        try {
            m = JSON.readTree(raw);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        switch (m.path("type").asText()) {
            case "ready" -> ready.add("ready");
            case "open" -> new Thread(() -> open(m)).start();
            case "close" -> Optional.ofNullable(channels.remove(m.path("channel").asInt())).ifPresent(KeptSsh::quietly);
            case "hostkey_confirm" -> {
                hostKeys.add(m.path("domain").asText() + " " + m.path("host").asText() + " " + m.path("fingerprint").asText());
                send("{\"type\":\"hostkey_answer\",\"id\":\"" + m.path("id").asText() + "\",\"accept\":" + acceptHostKey.get() + "}");
            }
            case "run_result" -> results.add(m);
            default -> {
                if (m.path("type").asText().matches("(shell|sftp)_.*")) {
                    workSpace.add(m);
                }
            }
        }
    }

    void say(JsonNode m) {
        send(m.toString());
    }

    /** Ends every connection the app relays, as the customer's network going away does. */
    void dropConnections() {
        channels.values().forEach(KeptSsh::quietly);
    }

    // Only an address the app pinned for the domain — here, the domain's target as the queue named it.
    private void open(JsonNode m) {
        int channel = m.path("channel").asInt();
        String at = m.path("host").asText() + ":" + m.path("port").asInt();
        opens.add(m.path("domain").asText() + " " + at + (m.has("net") ? " net" : ""));
        Socket s;
        try {
            s = new Socket(m.path("host").asText(), m.path("port").asInt());
        } catch (IOException e) {
            send("{\"type\":\"open_failed\",\"channel\":" + channel + ",\"reason\":\"" + e.getMessage() + "\"}");
            return;
        }
        channels.put(channel, s);
        send("{\"type\":\"opened\",\"channel\":" + channel + "}");
        try (InputStream in = s.getInputStream()) {
            byte[] buf = new byte[32 * 1024];
            for (int n; (n = in.read(buf)) >= 0; ) {
                ByteBuffer frame = ByteBuffer.allocate(4 + n);
                frame.putInt(channel).put(buf, 0, n).flip();
                send(frame);
            }
        } catch (IOException e) {
            // Closed by quring.
        }
        if (channels.remove(channel) != null) {
            send("{\"type\":\"close\",\"channel\":" + channel + "}");
        }
    }

    void runCall(String id) {
        send("{\"type\":\"run_call\",\"relayCallId\":\"" + id + "\"}");
    }

    JsonNode result() throws InterruptedException {
        JsonNode r = results.poll(30, TimeUnit.SECONDS);
        assertThat(r).as("a run_result within 30 s").isNotNull();
        return r;
    }

    @Override
    public void close() {
        socket.abort();
        channels.values().forEach(KeptSsh::quietly);
    }
}
