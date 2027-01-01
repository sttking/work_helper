package com.daquv.quviagent.llm.gemini;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.daquv.quviagent.fixture.RefusingPort;
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.egress.EndpointHealth;
import org.junit.jupiter.api.Test;

/**
 * Purpose: invariant — 실시간 음성 연결도 서버에 닿지 못하면 같은 호출 안에서 LLM 주소에 적힌 다음 서버로 가고, 그 결과가 다른 LLM 호출과
 * 같은 판단에 남는다. 서버가 거절한 연결은 다른 서버로 보내지 않는다.
 *
 * Rule: ET-I7
 */
class GeminiLiveListedServersTest {

    @Test
    void aConnectionThatCannotReachItsServer_goesToTheNextListedServer() throws Exception {
        String down = "http://127.0.0.1:" + RefusingPort.take() + "/v1beta";
        try (Server next = new Server("101 Switching Protocols")) {
            open(down + ", " + next.url()).close();

            assertThat(next.asked).hasValue(1);
            assertThat(EndpointHealth.shared().isUp(down)).isFalse();
        }
    }

    @Test
    void aServerThatAnswers503_isMarkedDeadAndTheConnectionIsNotSentElsewhere() throws Exception {
        try (Server failing = new Server("503 Service Unavailable"); Server next = new Server("101 Switching Protocols")) {
            String listed = failing.url() + ", " + next.url();

            assertThatThrownBy(() -> open(listed)).hasRootCauseMessage("HTTP 503");
            assertThat(next.asked).hasValue(0);
            assertThat(EndpointHealth.shared().isUp(failing.url())).isFalse();

            open(listed).close();
            assertThat(next.asked).hasValue(1);
        }
    }

    @Test
    void aServerThatRefusesTheKey_staysAlive() throws Exception {
        try (Server refusing = new Server("403 Forbidden"); Server next = new Server("101 Switching Protocols")) {
            assertThatThrownBy(() -> open(refusing.url() + ", " + next.url())).hasRootCauseMessage("HTTP 403");

            assertThat(next.asked).hasValue(0);
            assertThat(EndpointHealth.shared().isUp(refusing.url())).isTrue();
        }
    }

    @Test
    void aConnectionThatOpens_marksItsServerAlive() throws Exception {
        String down = "http://127.0.0.1:" + RefusingPort.take();
        try (Server back = new Server("101 Switching Protocols")) {
            EndpointHealth.shared().order(List.of(back.url(), down));
            EndpointHealth.shared().reportFailure(back.url());
            EndpointHealth.shared().reportFailure(down);

            open(down + ", " + back.url()).close();

            assertThat(EndpointHealth.shared().isUp(back.url())).isTrue();
        }
    }

    private static GeminiLive open(String url) throws Exception {
        LlmConfig config = LlmConfig.builder().modelType("gemini").modelName("m").url(url).apiKey("k").build();
        return GeminiLive.open(config, new GeminiLive.Setup("", null, List.of()), new LlmHttpTransport(), new Silent())
                .get(15, TimeUnit.SECONDS);
    }

    /** WebSocket handshake 에 정해 둔 상태로 답하는 서버. {@code asked} 는 handshake 만 센다 — 후보 점검(/health)도 이리 온다. */
    private static final class Server implements AutoCloseable {
        final AtomicInteger asked = new AtomicInteger();
        private final ServerSocket socket = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        private final String status;

        Server(String status) throws IOException {
            this.status = status;
            Thread thread = new Thread(this::serve, "fake-live-server");
            thread.setDaemon(true);
            thread.start();
        }

        String url() {
            return "http://127.0.0.1:" + socket.getLocalPort() + "/v1beta";
        }

        private void serve() {
            while (!socket.isClosed()) {
                try {
                    answer(socket.accept());
                } catch (Exception e) {
                    // 닫힌 서버이거나 끊긴 연결이다
                }
            }
        }

        private void answer(Socket from) throws Exception {
            BufferedReader in = new BufferedReader(new InputStreamReader(from.getInputStream(), StandardCharsets.US_ASCII));
            String key = null;
            for (String line = in.readLine(); line != null && !line.isEmpty(); line = in.readLine()) {
                if (line.toLowerCase().startsWith("sec-websocket-key:")) {
                    key = line.substring(line.indexOf(':') + 1).trim();
                }
            }
            String head;
            if (key == null) {
                head = "HTTP/1.1 " + (status.startsWith("5") ? status : "404 Not Found") + "\r\nContent-Length: 0\r\n";
            } else {
                asked.incrementAndGet();
                head = "HTTP/1.1 " + status + "\r\n" + (status.startsWith("101")
                        ? "Upgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: " + accept(key) + "\r\n"
                        : "Content-Length: 0\r\n");
            }
            from.getOutputStream().write((head + "\r\n").getBytes(StandardCharsets.US_ASCII));
            from.getOutputStream().flush();
        }

        private static String accept(String key) throws Exception {
            return Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1")
                    .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.US_ASCII)));
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }

    private static final class Silent implements GeminiLive.Listener {
        @Override
        public void ready() {
        }

        @Override
        public void audio(byte[] pcm) {
        }

        @Override
        public void heard(String text) {
        }

        @Override
        public void said(String text) {
        }

        @Override
        public void toolCalls(List<GeminiLive.ToolCall> calls) {
        }

        @Override
        public void toolCallsCancelled(List<String> ids) {
        }

        @Override
        public void interrupted() {
        }

        @Override
        public void turnEnd() {
        }

        @Override
        public void goAway(String timeLeft) {
        }

        @Override
        public void usage(int prompt, int response, int total) {
        }

        @Override
        public void closed(int code, String reason) {
        }
    }
}
