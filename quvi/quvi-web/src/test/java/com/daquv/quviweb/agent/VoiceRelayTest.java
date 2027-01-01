package com.daquv.quviweb.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * boundary — the browser's voice socket at {@code /api/voice} is joined to the agent's: words and sound go both ways as they were,
 * the sign-in cookie does not go along, and the agent closing closes the browser's. A browser that offers compression is not given
 * it, and a long sound after words reaches it in one frame.
 *
 * Rule: AGH-I46
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class VoiceRelayTest {

    private static final FakeNativeAgent AGENT = new FakeNativeAgent();

    @DynamicPropertySource
    static void agent(DynamicPropertyRegistry registry) {
        registry.add("quvi.web.agent-url", AGENT::url);
    }

    @AfterAll
    static void stopAgent() {
        AGENT.close();
    }

    @LocalServerPort
    private int port;

    @Test
    void wordsAndSoundGoBothWaysWithoutTheCookieAndTheAgentsCloseIsTheBrowsers() throws Exception {
        BlockingQueue<String> texts = new LinkedBlockingQueue<>();
        BlockingQueue<byte[]> sound = new LinkedBlockingQueue<>();
        BlockingQueue<Integer> closed = new LinkedBlockingQueue<>();
        WebSocket browser = HttpClient.newHttpClient().newWebSocketBuilder().header("Cookie", "quvi_login=good")
                .buildAsync(URI.create("ws://127.0.0.1:" + port + "/api/voice"), new WebSocket.Listener() {
                    @Override
                    public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
                        texts.add(data.toString());
                        ws.request(1);
                        return null;
                    }

                    @Override
                    public CompletionStage<?> onBinary(WebSocket ws, ByteBuffer data, boolean last) {
                        byte[] bytes = new byte[data.remaining()];
                        data.get(bytes);
                        sound.add(bytes);
                        ws.request(1);
                        return null;
                    }

                    @Override
                    public CompletionStage<?> onClose(WebSocket ws, int code, String reason) {
                        closed.add(code);
                        return null;
                    }
                }).get(10, TimeUnit.SECONDS);

        browser.sendText("{\"op\":\"start\"}", true).get(5, TimeUnit.SECONDS);
        assertThat(texts.poll(10, TimeUnit.SECONDS)).isEqualTo("cookie=null {\"op\":\"start\"}");
        browser.sendBinary(ByteBuffer.wrap(new byte[] {1, 2, 3}), true).get(5, TimeUnit.SECONDS);
        assertThat(sound.poll(10, TimeUnit.SECONDS)).containsExactly(1, 2, 3);
        browser.sendText("bye", true).get(5, TimeUnit.SECONDS);
        assertThat(closed.poll(10, TimeUnit.SECONDS)).isEqualTo(1000);
    }

    // incident 2026-12-30: on an iPhone the voice was cut off as it began to answer. Safari ends a compressed connection when a sound
    // in several frames follows a text. A raw socket, since the JDK's client offers no extension and hides the frames.
    @Test
    void theSoundIsNotCompressedForABrowserThatOffersIt() throws Exception {
        try (Socket browser = new Socket("127.0.0.1", port)) {
            browser.setSoTimeout(10_000);
            browser.getOutputStream().write(("GET /api/voice HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\nConnection: Upgrade\r\n"
                    + "Upgrade: websocket\r\nSec-WebSocket-Version: 13\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n"
                    + "Sec-WebSocket-Extensions: permessage-deflate\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            DataInputStream in = new DataInputStream(new BufferedInputStream(browser.getInputStream()));
            assertThat(head(in)).startsWith("http/1.1 101").doesNotContain("sec-websocket-extensions");

            // A text frame of a browser, masked with zeros.
            byte[] words = "speak".getBytes(StandardCharsets.US_ASCII);
            browser.getOutputStream().write(ByteBuffer.allocate(6 + words.length).put((byte) 0x81).put((byte) (0x80 | words.length))
                    .putInt(0).put(words).array());

            assertThat(in.readUnsignedByte()).as("a whole text, not compressed").isEqualTo(0x81);
            assertThat(payload(in)).isEqualTo("words".getBytes(StandardCharsets.US_ASCII));
            assertThat(in.readUnsignedByte()).as("a whole sound, not compressed").isEqualTo(0x82);
            assertThat(payload(in)).isEqualTo(FakeNativeAgent.LONG_SOUND);
        }
    }

    private static String head(DataInputStream in) throws IOException {
        StringBuilder head = new StringBuilder();
        while (head.indexOf("\r\n\r\n") < 0) {
            head.append((char) in.readUnsignedByte());
        }
        return head.toString().toLowerCase(Locale.ROOT);
    }

    private static byte[] payload(DataInputStream in) throws IOException {
        int length = in.readUnsignedByte();
        return in.readNBytes(length == 126 ? in.readUnsignedShort() : length);
    }
}
