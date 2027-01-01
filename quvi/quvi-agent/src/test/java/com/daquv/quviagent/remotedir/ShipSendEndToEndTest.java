package com.daquv.quviagent.remotedir;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.contract.PcCallApi;
import com.daquv.quviagent.issuer.AuthCookies;
import com.daquv.quviagent.pccall.PcCalls;
import com.daquv.quviagent.pccall.ShipSends;
import com.daquv.quviagent.store.SessionOwners;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;

/**
 * boundary — a delivery end to end, made by a registered packager for a customer domain: the person's app reads it from the queue
 * without the package's address and approves it. On a {@code password} domain quring then reads the package from the packager, checks
 * its size and sha256, uploads it with the kept account over the bytes the app relays to a real SSH server and checks it there by
 * size and sha256, reporting each stage; a package that is not the one the call names is refused before any connection. On a
 * {@code key} domain the app reads the package from quring's own address only — quring passes the packager's answer on, a byte range
 * included, so a cut download is taken up — and the stages it reports end at a final one, which its creator reads.
 *
 * Rule: RD-I34, RD-C4, SHL-C15
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "test.mcp-server.url=http://127.0.0.1:1/mcp", "test.llm.model-type=vllm", "test.llm.model=test-model"})
class ShipSendEndToEndTest {

    private static final Path DOMAINS;
    private static final String SESSION = "s-ship-e2e";
    private static final String MAKER = "maker-ship";
    private static final String PASSWORD = "kept-pw";
    private static final String PACKAGER = "packager";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern RANGE = Pattern.compile("bytes=(\\d+)-");

    static {
        try {
            DOMAINS = Files.createTempDirectory("quring-ship-domains");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("quvi.agent.remote.domains-dir", DOMAINS::toString);
    }

    @TestConfiguration
    static class Beans {
        @Bean
        @Primary
        SessionOwners testSessionOwners() {
            return id -> SESSION.equals(id) ? Optional.of(new SessionOwners.Standing(MAKER, MAKER, SessionOwners.State.ACTIVE))
                    : Optional.empty();
        }
    }

    @LocalServerPort
    private int port;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private LoginSessions logins;
    @Autowired
    private KeptAccounts accounts;
    @Autowired
    private ShipSends ships;
    @Autowired
    private PcCalls calls;

    private final HttpClient http = HttpClient.newHttpClient();
    private final List<String> served = new CopyOnWriteArrayList<>();
    private SshTestServer server;
    private HttpServer packager;
    private Path dir;
    private String cookie;
    private TestAppLink app;
    private byte[] bytes;
    private volatile byte[] serving;
    private String sha256;

    @BeforeEach
    void setUp() throws Exception {
        for (String table : List.of("quring_pc_call", "quring_domain_account", "quring_domain_host_key", "quring_domain_session")) {
            jdbc.update("DELETE FROM " + table);
        }
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type IN ('pc_call', 'domain_account', 'domain_session')");
        jdbc.update("DELETE FROM quring_domain_user WHERE user_id = ?", MAKER);
        jdbc.update("DELETE FROM quvi_login_session WHERE user_id = ?", MAKER);
        jdbc.update("DELETE FROM quvi_user WHERE user_id = ?", MAKER);
        jdbc.update("DELETE FROM quring_mcp_server WHERE server_nm = ?", PACKAGER);
        jdbc.update("INSERT INTO quvi_user (user_id, user_pwd, user_nm, must_change_password, link_entry_allowed, ui_probe_allowed)"
                + " VALUES (?, 'x', ?, 0, 0, 0)", MAKER, MAKER);
        for (String domain : List.of("kept", "keyd")) {
            jdbc.update("INSERT INTO quring_domain_user (domain_name, user_id, added_by, added_at) VALUES (?, ?, 'root', CURRENT_TIMESTAMP)",
                    domain, MAKER);
        }
        bytes = new byte[256 * 1024 + 17];
        new Random(11).nextBytes(bytes);
        serving = bytes;
        sha256 = HexFormat.of().formatHex(ShipSends.sha256().digest(bytes));
        packager = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        packager.createContext("/files/", exchange -> {
            String range = exchange.getRequestHeaders().getFirst("Range");
            served.add(exchange.getRequestURI() + " " + range);
            byte[] body = serving;
            Matcher m = range == null ? null : RANGE.matcher(range);
            if (m != null && m.matches()) {
                int from = Integer.parseInt(m.group(1));
                exchange.getResponseHeaders().add("Content-Range", "bytes " + from + "-" + (body.length - 1) + "/" + body.length);
                body = Arrays.copyOfRange(body, from, body.length);
                exchange.sendResponseHeaders(206, body.length);
            } else {
                exchange.sendResponseHeaders(200, body.length);
            }
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        packager.start();
        jdbc.update("INSERT INTO quring_mcp_server (server_nm, address, asks_before_writes, quring_issued, registered_by, registered_at)"
                + " VALUES (?, ?, 0, 0, 'admin', ?)", PACKAGER, origin() + "/mcp", Timestamp.from(Instant.now()));
        server = SshTestServer.password(PASSWORD);
        dir = Files.createTempDirectory("quring-ship-srv").toRealPath();
        Files.writeString(DOMAINS.resolve(".env.kept"), "TARGET_HOST=ops@127.0.0.1:" + server.port() + "\nTARGET_DIR=" + dir
                + "/release\nSHIP_AUTH=password\nSHIP_AGENT_ALLOWED=true\n");
        Files.writeString(DOMAINS.resolve(".env.keyd"), "TARGET_HOST=ops@10.0.0.5:22\nTARGET_DIR=~/release\nSHIP_AGENT_ALLOWED=true\n");
        accounts.set("kept", new KeptAccounts.Input(new KeptAccounts.Leg(SshTestServer.USER, PASSWORD, null, null), null, null), "root",
                KeptAccounts.Kind.SHARED);
        cookie = logins.open(MAKER);
        app = new TestAppLink(http, port, cookie);
    }

    @AfterEach
    void tearDown() throws Exception {
        if (app != null) {
            app.close();
        }
        if (server != null) {
            server.close();
        }
        if (packager != null) {
            packager.stop(0);
        }
    }

    private String origin() {
        return "http://127.0.0.1:" + packager.getAddress().getPort();
    }

    /** What the packager does: it makes the call through the creator's door, which checks it first. */
    private String delivery(String domain) {
        return calls.create(ships.admit(new PcCalls.NewCall(SESSION, MAKER, PACKAGER, PcCalls.SHIP_SEND, domain,
                JsonMappers.DEFAULT.createObjectNode().put("url", origin() + "/files/p1?t=only-quring-reads-this").put("sha256", sha256)
                        .put("size", bytes.length).put("name", "release-1.2.3.tar").put("tag", "v1.2.3"),
                false, null, List.of())));
    }

    private JsonNode waiting(String caps) throws Exception {
        HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/relay/pending"))
                .header("Cookie", AuthCookies.LOGIN + "=" + cookie).header("x-quring-relay-caps", caps).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).isEqualTo(200);
        return JSON.readTree(r.body());
    }

    private HttpResponse<String> post(String path, String body) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Cookie", AuthCookies.LOGIN + "=" + cookie).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private void approve(String id) throws Exception {
        assertThat(JSON.readTree(post("/relay/" + id + "/decision", "{\"approve\":true,\"device\":\"pc\"}").body()).path("ok").asBoolean())
                .isTrue();
    }

    private PcCallApi.State state(String id) {
        return calls.state(id, PACKAGER, SESSION).orElseThrow();
    }

    @Test
    void onAPasswordDomainQuringReadsThePackageFromItsPackager_uploadsItWithTheKeptAccount_andChecksItOnTheTarget() throws Exception {
        String id = delivery("kept");

        assertThat(waiting("net,secret,seal,remote")).as("an app that does not run deliveries is not listed one").isEmpty();
        JsonNode call = waiting("net,secret,seal,remote,ship").get(0);
        assertThat(call.path("tool").asText()).isEqualTo(PcCalls.SHIP_SEND);
        assertThat(call.path("kind").asText()).isEqualTo(PACKAGER);
        assertThat(call.path("domain").asText()).isEqualTo("kept");
        assertThat(call.path("auth").asText()).isEqualTo("password");
        assertThat(call.path("auto").asBoolean()).isFalse();
        assertThat(call.path("args").toString()).doesNotContain("only-quring-reads-this").contains("\"sha256\":\"" + sha256 + "\"");
        approve(id);
        app.runCall(id);

        JsonNode run = app.result();
        assertThat(run.path("ok").asBoolean()).as(run.toString()).isTrue();
        Path landed = dir.resolve("release/release-1.2.3.tar");
        assertThat(Files.readAllBytes(landed)).isEqualTo(bytes);
        assertThat(served).as("read once, whole, from the packager").containsExactly("/files/p1?t=only-quring-reads-this null");
        assertThat(app.opens).containsExactly("kept 127.0.0.1:" + server.port());
        assertThat(server.commands).containsExactly("sha256sum -- '" + landed + "'");

        PcCallApi.State done = state(id);
        assertThat(done.status()).isEqualTo("done");
        assertThat(done.result().path("stdout").asText()).isEqualTo("v1.2.3 패키지를 127.0.0.1:" + landed + "에 올렸어요 (크기 확인, sha256 확인).");
        assertThat(done.ship().stage()).isEqualTo("DONE");
        assertThat(done.ship().remoteVerified()).isTrue();
        assertThat(done.ship().device()).isEqualTo("pc (서버)");
        assertThat(done.ship().sentBytes()).isEqualTo(bytes.length);
        assertThat(done.ship().resumedFrom()).isZero();
        String recorded = String.join("", jdbc.queryForList(
                "SELECT content FROM quring_text_store WHERE entity_type = 'domain_session' ORDER BY seq", String.class));
        assertThat(recorded).contains("\"tool\":\"ship_send\"", "\"upload\":\"" + dir + "/release/release-1.2.3.tar\"")
                .doesNotContain("only-quring-reads-this");
        assertThat(jdbc.queryForList("SELECT reason FROM quring_audit_log WHERE call_id = ? ORDER BY logged_at", String.class, id))
                .containsExactly("created", "approved", "done");
    }

    @Test
    void aPackageThatIsNotTheOneTheCallNamesIsRefused_beforeAnythingReachesTheTarget() throws Exception {
        byte[] other = bytes.clone();
        other[100] ^= 1;
        serving = other;
        String id = delivery("kept");
        approve(id);
        app.runCall(id);

        JsonNode run = app.result();
        assertThat(run.path("ok").asBoolean()).isFalse();
        assertThat(run.path("error").asText()).startsWith("받은 패키지의 해시가 맞지 않아요");
        assertThat(app.opens).as("no connection was made").isEmpty();
        assertThat(Files.exists(dir.resolve("release"))).isFalse();
        PcCallApi.State failed = state(id);
        assertThat(failed.status()).isEqualTo("failed");
        assertThat(failed.ship().stage()).isEqualTo("FAILED");
        assertThat(failed.ship().error()).startsWith("받은 패키지의 해시가 맞지 않아요");
    }

    @Test
    void onAKeyDomainTheAppReadsThePackageFromQuringOnly_takingUpACutDownload_andItsStagesEndAtAFinalOne() throws Exception {
        String id = delivery("keyd");
        JsonNode call = waiting("net,secret,seal,remote,ship").get(0);
        assertThat(call.path("auth").asText()).isEqualTo("key");
        assertThat(call.path("target").toString()).isEqualTo("{\"host\":\"ops@10.0.0.5\",\"dir\":\"~/release\",\"jumpHost\":null}");
        HttpRequest.Builder read = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/relay/" + id + "/package"))
                .header("Cookie", AuthCookies.LOGIN + "=" + cookie);
        assertThat(http.send(read.GET().build(), HttpResponse.BodyHandlers.ofByteArray()).statusCode()).as("not before the approval")
                .isEqualTo(404);
        approve(id);

        HttpResponse<byte[]> whole = http.send(read.GET().build(), HttpResponse.BodyHandlers.ofByteArray());
        assertThat(whole.statusCode()).isEqualTo(200);
        assertThat(whole.body()).isEqualTo(bytes);
        HttpResponse<byte[]> rest = http.send(read.copy().header("Range", "bytes=1000-").GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertThat(rest.statusCode()).isEqualTo(206);
        assertThat(rest.headers().firstValue("Content-Range")).contains("bytes 1000-" + (bytes.length - 1) + "/" + bytes.length);
        assertThat(rest.body()).isEqualTo(Arrays.copyOfRange(bytes, 1000, bytes.length));

        for (String stage : List.of("DOWNLOADING", "DOWNLOADED", "UPLOADING", "VERIFYING")) {
            assertThat(post("/relay/" + id + "/report", "{\"stage\":\"" + stage + "\",\"device\":\"pc\"}").statusCode()).isEqualTo(200);
        }
        HttpResponse<String> last = post("/relay/" + id + "/report", "{\"stage\":\"DONE\",\"device\":\"pc\",\"remoteVerified\":true}");
        assertThat(JSON.readTree(last.body()).path("final").asBoolean()).isTrue();
        assertThat(post("/relay/" + id + "/report", "{\"stage\":\"FAILED\",\"device\":\"pc\"}").statusCode()).isEqualTo(409);
        assertThat(post("/relay/" + id + "/result", "{\"ok\":true,\"stdout\":\"sent\"}").statusCode()).isEqualTo(200);

        PcCallApi.State done = state(id);
        assertThat(done.status()).isEqualTo("done");
        assertThat(done.ship().stage()).isEqualTo("DONE");
        assertThat(done.ship().remoteVerified()).isTrue();
        assertThat(http.send(read.GET().build(), HttpResponse.BodyHandlers.ofByteArray()).statusCode()).as("not after its end")
                .isEqualTo(404);
    }
}
