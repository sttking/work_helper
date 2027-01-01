package com.daquv.quviweb.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * boundary — the sandbox's own local proxy (the script in the sandbox image) against this server's door: a connection to a private
 * address goes through the door to the agent with the token and the address as asked, a public or local one leaves directly and the
 * agent is not asked, and a refusal of a plain request reaches its client as the agent's status and line.
 *
 * Rule: SBX-I14
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class NetProxyScriptTest {

    private static final Path SCRIPT = Path.of("..", "quvi-agent", "sandbox", "quring-net-proxy").toAbsolutePath().normalize();
    private static final FakeNativeAgent AGENT = new FakeNativeAgent();
    private static final FreePorts PORTS = FreePorts.pick();
    private static final int DOOR_PORT = PORTS.first();
    private static final int PROXY_PORT = PORTS.second();
    private static Process proxy;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("quvi.web.agent-url", AGENT::url);
        registry.add("quvi.web.net-relay-port", () -> DOOR_PORT);
    }

    @BeforeAll
    static void startProxy() throws Exception {
        assumeTrue(Files.isRegularFile(SCRIPT) && python3Exists(), "python3 and the proxy script are needed");
        ProcessBuilder builder = new ProcessBuilder("python3", SCRIPT.toString()).redirectErrorStream(true);
        builder.environment().put("QUVI_NET_RELAY_URL", "ws://127.0.0.1:" + DOOR_PORT);
        builder.environment().put("QUVI_NET_TOKEN", "good");
        builder.environment().put("QUVI_NET_PROXY_PORT", String.valueOf(PROXY_PORT));
        builder.environment().put("QUVI_NET_DIRECT", "");
        proxy = builder.start();
        long until = System.currentTimeMillis() + 10_000;
        while (System.currentTimeMillis() < until) {
            try (Socket s = new Socket(InetAddress.getLoopbackAddress(), PROXY_PORT)) {
                return;
            } catch (IOException e) {
                Thread.sleep(50);
            }
        }
        throw new IllegalStateException("the proxy did not start");
    }

    @AfterAll
    static void stop() {
        if (proxy != null) {
            proxy.destroy();
        }
        AGENT.close();
    }

    private static boolean python3Exists() {
        try {
            return new ProcessBuilder("python3", "--version").start().waitFor(5, TimeUnit.SECONDS);
        } catch (IOException | InterruptedException e) {
            return false;
        }
    }

    private static String readHead(InputStream in) throws IOException {
        StringBuilder head = new StringBuilder();
        while (!head.toString().endsWith("\r\n\r\n")) {
            int b = in.read();
            if (b < 0) {
                break;
            }
            head.append((char) b);
        }
        return head.toString();
    }

    private Socket client() throws IOException {
        Socket s = new Socket(InetAddress.getLoopbackAddress(), PROXY_PORT);
        s.setSoTimeout(10_000);
        return s;
    }

    @Test
    void aPrivateAddressGoesThroughTheDoorToTheAgentAndTheBytesComeBack() throws Exception {
        try (Socket s = client()) {
            s.getOutputStream().write("CONNECT 10.9.8.7:5432 HTTP/1.1\r\nHost: 10.9.8.7:5432\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            assertThat(readHead(s.getInputStream())).startsWith("HTTP/1.1 200");

            s.getOutputStream().write("ping".getBytes());
            long until = System.currentTimeMillis() + 10_000;
            while (AGENT.netBinaries.isEmpty() && System.currentTimeMillis() < until) {
                Thread.sleep(20);
            }
            assertThat(new String(AGENT.netBinaries.get(AGENT.netBinaries.size() - 1))).isEqualTo("ping");
            assertThat(AGENT.netAsked.get(AGENT.netAsked.size() - 1)).isEqualTo("host=10.9.8.7&port=5432 | Bearer good");

            AGENT.netSayBytes("pong".getBytes());
            assertThat(new String(s.getInputStream().readNBytes(4))).isEqualTo("pong");
        }
    }

    @Test
    void aLocalAddressLeavesDirectlyAndTheAgentIsNotAsked() throws Exception {
        int asked = AGENT.netAsked.size();
        try (ServerSocket target = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            Thread echo = new Thread(() -> {
                try (Socket c = target.accept()) {
                    c.getOutputStream().write("hello from the target".getBytes());
                } catch (IOException e) {
                    // The test ends it.
                }
            });
            echo.setDaemon(true);
            echo.start();
            try (Socket s = client()) {
                s.getOutputStream().write(("CONNECT 127.0.0.1:" + target.getLocalPort() + " HTTP/1.1\r\n\r\n").getBytes());
                assertThat(readHead(s.getInputStream())).startsWith("HTTP/1.1 200");
                assertThat(new String(s.getInputStream().readNBytes(21))).isEqualTo("hello from the target");
            }
        }
        assertThat(AGENT.netAsked).hasSize(asked);
    }

    @Test
    void aPlainRequestTheAgentRefusesGetsItsStatusAndLine() throws Exception {
        try (Socket s = client()) {
            // a name that does not resolve here is the PC's to resolve — so the agent is asked, and refuses this one
            s.getOutputStream().write("GET http://refuse.invalid/ HTTP/1.1\r\nHost: refuse.invalid\r\n\r\n".getBytes());
            String head = readHead(s.getInputStream());

            assertThat(head).startsWith("HTTP/1.1 403");
            assertThat(new String(s.getInputStream().readAllBytes())).contains("public addresses do not go through the PC");
        }
    }
}
