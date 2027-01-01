package com.daquv.quviagent.nativeapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.llm.egress.SocketHttpExchange;
import com.daquv.quviagent.mcp.HttpMcpClient;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.mcp.PcRoute;
import com.daquv.quviagent.mcp.PcRouteUnavailable;
import com.daquv.quviagent.mcp.PcRouteUnavailable.Reason;
import com.daquv.quviagent.store.SessionOwners;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;

/**
 * boundary — a conversation's call to an MCP Server only a PC can reach goes over the link to the app of the person who made the
 * conversation: the app is asked to open that host and port for that conversation as an MCP server's connection, and HTTP and TLS are
 * made with the server itself over the bytes it carries. Nothing is asked of the app while the conversation cannot run, its switch is
 * off, the address is not the PC's to open or no app is linked, and an address it refused is not asked for again within a
 * minute, by that person's later turns in the conversation either.
 * A person who did not make the conversation has no token sent through that PC in the clear.
 *
 * Rule: SHL-C10, SHL-C17, PID-I36
 */
class ConversationPcRoutesTest {

    private volatile long now;
    private final NativeLinks links = new NativeLinks(5_000);
    private final LoginSessions logins = mock(LoginSessions.class);
    private final Accounts accounts = mock(Accounts.class);
    private final NativeRelaySocket relay = new NativeRelaySocket(links, logins, accounts, 60_000, 3_600_000);
    private final SessionOwners owners = mock(SessionOwners.class);
    private final SessionStore sessions = mock(SessionStore.class);
    private final SessionPcNets nets = mock(SessionPcNets.class);
    private final ConversationPcRoutes routes = new ConversationPcRoutes(owners, sessions, nets, links, ConversationPcRoutesTest::resolve,
            () -> now);
    private final List<JsonNode> opens = new CopyOnWriteArrayList<>();
    private final List<String> authorizations = new CopyOnWriteArrayList<>();
    private volatile String refusal;
    private HttpServer server;
    private String description = "opens a ticket";

    private static List<InetAddress> resolve(String host) {
        try {
            return host.equals("public.example") ? List.of(InetAddress.getByName("8.8.8.8")) : List.of();
        } catch (UnknownHostException e) {
            throw new IllegalStateException(e);
        }
    }

    @BeforeEach
    void maker() throws Exception {
        when(logins.peek("cookie")).thenReturn(Optional.of("maker"));
        when(accounts.usable("maker")).thenReturn(Optional.of(mock(Account.class)));
        when(owners.of("s1")).thenReturn(Optional.of(new SessionOwners.Standing("maker", null, SessionOwners.State.ACTIVE)));
        when(nets.isOn("s1")).thenReturn(true);
        when(sessions.find("s1", "maker")).thenReturn(
                Optional.of(new SessionStore.SessionInfo("s1", "idle", 0, "0", "maker", "Q4 numbers", 0, null, null, false)));
        serve(HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0));
    }

    @AfterEach
    void stop() {
        relay.stop();
        links.closeAll();
        server.stop(0);
    }

    private void serve(HttpServer made) {
        if (server != null) {
            server.stop(0);
        }
        server = made;
        server.createContext("/mcp", exchange -> {
            authorizations.add(exchange.getRequestHeaders().getFirst("Authorization"));
            JsonNode request = JsonMappers.DEFAULT.readTree(exchange.getRequestBody());
            byte[] reply = JsonMappers.DEFAULT.writeValueAsBytes(Map.of("jsonrpc", "2.0", "id", request.path("id"), "result",
                    Map.of("tools", List.of(Map.of("name", "OpenTicket", "description", description, "inputSchema", Map.of())))));
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            // 0 = the length is not said, so the body comes in chunks
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write(reply);
            exchange.close();
        });
        server.start();
    }

    /** The maker's app: opens every address at the test server, whatever its name — a name only this PC resolves. */
    private void linkApp() throws Exception {
        Map<String, Object> attributes = new HashMap<>();
        attributes.put(NativeRelaySocket.USER, "maker");
        attributes.put(NativeRelaySocket.COOKIE, "cookie");
        WebSocketSession app = mock(WebSocketSession.class);
        when(app.getAttributes()).thenReturn(attributes);
        when(app.isOpen()).thenReturn(true);
        when(app.getUri()).thenReturn(URI.create("ws://agent/native/relay"));
        Map<Integer, Socket> open = new ConcurrentHashMap<>();
        doAnswer(i -> {
            if (i.getArgument(0) instanceof BinaryMessage frame) {
                ByteBuffer bytes = frame.getPayload().duplicate();
                Socket to = open.get(bytes.getInt());
                byte[] data = new byte[bytes.remaining()];
                bytes.get(data);
                to.getOutputStream().write(data);
            } else if (i.getArgument(0) instanceof TextMessage text) {
                JsonNode message = JsonMappers.DEFAULT.readTree(text.getPayload());
                int channel = message.path("channel").asInt();
                if ("open".equals(message.path("type").asText())) {
                    opens.add(message);
                    Thread pc = new Thread(() -> answerOpen(app, open, channel), "pc-" + channel);
                    pc.setDaemon(true);
                    pc.start();
                } else if ("close".equals(message.path("type").asText()) && open.containsKey(channel)) {
                    open.remove(channel).close();
                }
            }
            return null;
        }).when(app).sendMessage(any());
        relay.afterConnectionEstablished(app);
        relay.handleMessage(app, new TextMessage("{\"type\":\"hello\",\"device\":\"pc\",\"version\":\"1.0.0\"}"));
    }

    private void answerOpen(WebSocketSession app, Map<Integer, Socket> open, int channel) {
        try {
            if (refusal != null) {
                relay.handleMessage(app, new TextMessage("{\"type\":\"open_failed\",\"channel\":" + channel + ",\"reason\":\"" + refusal + "\"}"));
                return;
            }
            Socket socket = new Socket(InetAddress.getLoopbackAddress(), server.getAddress().getPort());
            open.put(channel, socket);
            relay.handleMessage(app, new TextMessage("{\"type\":\"opened\",\"channel\":" + channel + "}"));
            InputStream in = socket.getInputStream();
            byte[] chunk = new byte[32 * 1024];
            for (int n = in.read(chunk); n >= 0; n = in.read(chunk)) {
                relay.handleMessage(app, new BinaryMessage(ByteBuffer.allocate(4 + n).putInt(channel).put(chunk, 0, n).flip()));
            }
            relay.handleMessage(app, new TextMessage("{\"type\":\"close\",\"channel\":" + channel + "}"));
        } catch (Exception e) {
            // the other end closed first
        }
    }

    private static HttpMcpClient client(String address, PcRoute route) {
        return HttpMcpClient.stateless(URI.create(address), () -> "token-1", route);
    }

    private static Reason whyNot(PcRoute route, String address) {
        try {
            client(address, route).listTools();
            return null;
        } catch (PcRouteUnavailable e) {
            return e.reason();
        }
    }

    @Test
    void aCallReachesTheServerOverTheMakersAppWithThePersonsToken() throws Exception {
        linkApp();
        description = "x".repeat(3 * 1024 * 1024);

        List<McpToolSpec> tools = client("http://mcp.corp:8080/mcp", routes.of("s1", "maker")).listTools();

        assertThat(tools).singleElement().satisfies(t -> {
            assertThat(t.name()).isEqualTo("OpenTicket");
            assertThat(t.description()).hasSize(description.length());
        });
        assertThat(authorizations).containsExactly("Bearer token-1");
        assertThat(opens).singleElement().satisfies(o -> {
            assertThat(o.path("host").asText()).isEqualTo("mcp.corp");
            assertThat(o.path("port").asInt()).isEqualTo(8080);
            assertThat(o.path("net").toString()).isEqualTo("{\"session\":\"s1\",\"title\":\"Q4 numbers\",\"from\":\"mcp\"}");
        });
    }

    @Test
    void nothingIsAskedOfTheAppWhileTheWayIsNotOpen() throws Exception {
        String address = "https://mcp.corp/mcp";
        assertThat(whyNot(routes.of("s1", "maker"), address)).isEqualTo(Reason.NOT_LINKED);
        linkApp();
        assertThat(whyNot(routes.of("s1", "maker"), "http://127.0.0.1:1/mcp")).isEqualTo(Reason.LOCAL_ADDRESS);
        assertThat(whyNot(routes.of("s1", "maker").as("guest"), "http://mcp.corp/mcp"))
                .as("a guest's token in the clear through the maker's PC").isEqualTo(Reason.OTHERS_TOKEN);
        when(nets.isOn("s1")).thenReturn(false);
        assertThat(whyNot(routes.of("s1", "maker"), address)).isEqualTo(Reason.SWITCH_OFF);
        when(owners.of("s1")).thenReturn(Optional.of(new SessionOwners.Standing("maker", null, SessionOwners.State.ENDED)));
        assertThat(whyNot(routes.of("s1", "maker"), address)).isEqualTo(Reason.ENDED);

        assertThat(opens).isEmpty();
        assertThat(authorizations).isEmpty();
    }

    @Test
    void aPublicAddressIsReachedDirectly() throws Exception {
        linkApp();

        assertThat(routes.of("s1", "maker").open(URI.create("https://public.example/token"))).isNull();
        assertThat(opens).isEmpty();
    }

    @Test
    void anAddressTheAppRefusedIsNotAskedForAgainWithinAMinute_inTheSamePersonsNextTurnsEither() throws Exception {
        linkApp();
        when(owners.of("s2")).thenReturn(Optional.of(new SessionOwners.Standing("maker", null, SessionOwners.State.ACTIVE)));
        when(nets.isOn("s2")).thenReturn(true);
        refusal = "the person did not approve";
        String address = "https://mcp.corp/mcp";
        PcRoute turn = routes.of("s1", "maker");

        for (PcRoute way : List.of(turn, turn, turn.as("maker"), routes.of("s1", "maker"))) {
            assertThatThrownBy(() -> client(address, way).listTools()).isInstanceOf(PcRouteUnavailable.class)
                    .hasMessageContaining("the person did not approve");
        }
        assertThat(opens).hasSize(1);

        assertThat(whyNot(turn, "https://mcp.corp:8443/mcp")).isEqualTo(Reason.NOT_OPENED);
        assertThat(opens).as("another port").hasSize(2);
        assertThat(whyNot(turn.as("guest"), address)).isEqualTo(Reason.NOT_OPENED);
        assertThat(opens).as("another person").hasSize(3);
        assertThat(whyNot(routes.of("s2", "maker"), address)).isEqualTo(Reason.NOT_OPENED);
        assertThat(opens).as("another conversation").hasSize(4);

        refusal = null;
        now += TimeUnit.SECONDS.toNanos(59);
        assertThat(whyNot(routes.of("s1", "maker"), address)).isEqualTo(Reason.NOT_OPENED);
        assertThat(opens).hasSize(4);
        now += TimeUnit.SECONDS.toNanos(1);
        assertThat(client("http://mcp.corp:443/mcp", routes.of("s1", "maker")).listTools()).hasSize(1);
        assertThat(opens).as("a minute later").hasSize(5);
    }

    @Test
    void tlsIsMadeWithTheServerItselfAndACertificateNotTrustedForItsNameIsRefused(@TempDir Path dir) throws Exception {
        linkApp();
        HttpsServer secured = HttpsServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        secured.setHttpsConfigurator(new HttpsConfigurator(selfSigned(dir)));
        serve(secured);
        URI address = URI.create("https://mcp.corp/mcp");
        byte[] body = "{\"id\":1}".getBytes(StandardCharsets.UTF_8);

        HttpResponse<String> reply = SocketHttpExchange.send(routes.of("s1", "maker").open(address), "POST", address, Map.of(), body,
                false, 10_000, true, 1024 * 1024);
        assertThat(reply.statusCode()).isEqualTo(200);
        assertThat(reply.body()).contains("OpenTicket");
        int served = authorizations.size();

        assertThatThrownBy(() -> client(address.toString(), routes.of("s1", "maker")).listTools())
                .hasRootCauseInstanceOf(Exception.class).cause().isInstanceOf(SSLException.class);
        assertThat(authorizations).as("no token was sent").hasSize(served);
    }

    private static SSLContext selfSigned(Path dir) throws Exception {
        Path store = dir.resolve("server.p12");
        Process keytool = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(), "-genkeypair",
                "-alias", "s", "-keyalg", "EC", "-dname", "CN=mcp.corp", "-storetype", "PKCS12", "-keystore", store.toString(),
                "-storepass", "changeit").redirectErrorStream(true).start();
        if (!keytool.waitFor(30, TimeUnit.SECONDS) || keytool.exitValue() != 0) {
            throw new IOException("keytool: " + new String(keytool.getInputStream().readAllBytes()));
        }
        KeyStore keys = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(store)) {
            keys.load(in, "changeit".toCharArray());
        }
        KeyManagerFactory managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        managers.init(keys, "changeit".toCharArray());
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(managers.getKeyManagers(), null, null);
        return context;
    }
}
