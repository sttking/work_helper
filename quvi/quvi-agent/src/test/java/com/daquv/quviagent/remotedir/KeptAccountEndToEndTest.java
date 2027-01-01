package com.daquv.quviagent.remotedir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import org.apache.sshd.common.config.keys.AuthorizedKeyEntry;
import org.apache.sshd.common.config.keys.PublicKeyEntryResolver;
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
import com.daquv.quviagent.issuer.AuthCookies;
import com.daquv.quviagent.store.SessionOwners;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.KeyPair;

/**
 * boundary — a {@code password} customer domain's remote server end to end: the sandbox's own {@code ssh} and {@code scp} make a
 * call at the door, the maker's app reads it from the queue and approves it, then asks quring to run it over its link; quring opens
 * the domain's address through the app, which relays bytes it cannot read to a real SSH server, verifies the host key — asking the
 * person once, then pinned — logs in with the kept account and runs the call, and the command prints the output and exits with the
 * status as its own, with the same Audit Log lines as a call the app runs. An approved call runs once. A changed host key is refused
 * before any login, a domain whose agent switch went off runs nothing, the agent account is used where one is kept, and the kept
 * secrets are stored only sealed and never answered back. A domain on the {@code jump} route runs only at an address the reach file
 * opens there, compared without the user its settings file writes. A server reads the public key accounts are encrypted to without a sign-in.
 *
 * Rule: RD-I31, RD-I8a, RD-I24, RD-C2, RD-C4, SHL-C15
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "test.mcp-server.url=http://127.0.0.1:1/mcp", "test.llm.model-type=vllm", "test.llm.model=test-model"})
class KeptAccountEndToEndTest {

    private static final Path SSH = Path.of("sandbox", "remote-shim", "ssh.mjs").toAbsolutePath().normalize();
    private static final Path SCP = Path.of("sandbox", "remote-shim", "scp.mjs").toAbsolutePath().normalize();
    private static final Path DOMAINS;
    private static final Path REACH;
    private static final String SESSION = "s-kept-e2e";
    private static final String MAKER = "maker-kept";
    private static final String PASSWORD = "kept-pw";
    private static final ObjectMapper JSON = new ObjectMapper();

    static {
        try {
            DOMAINS = Files.createTempDirectory("quring-kept-domains");
            REACH = Files.createTempDirectory("quring-kept-reach").resolve("ssh-reach.json");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("quvi.agent.remote.domains-dir", DOMAINS::toString);
        registry.add("quvi.agent.remote.reach-file", REACH::toString);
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
    private RemoteCallToken tokens;
    @Autowired
    private QuringSessionRemoteDirRepository rows;
    @Autowired
    private KeptAccounts accounts;
    @Autowired
    private DomainHostKeys hostKeys;

    private final HttpClient http = HttpClient.newHttpClient();
    private SshTestServer server;
    private Path dir;
    private String cookie;
    private TestAppLink app;

    @BeforeEach
    void setUp() throws Exception {
        assumeTrue(Files.isRegularFile(SSH) && NODE != null, "node and the shim are needed");
        for (String table : List.of("quring_pc_call", "quring_domain_account", "quring_domain_host_key", "quring_domain_session")) {
            jdbc.update("DELETE FROM " + table);
        }
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type IN ('pc_call', 'domain_account', 'domain_session')");
        jdbc.update("DELETE FROM quring_session_remote_dir WHERE session_id = ?", SESSION);
        jdbc.update("DELETE FROM quring_domain_user WHERE user_id = ?", MAKER);
        jdbc.update("DELETE FROM quvi_login_session WHERE user_id = ?", MAKER);
        jdbc.update("DELETE FROM quvi_user WHERE user_id = ?", MAKER);
        jdbc.update("INSERT INTO quvi_user (user_id, user_pwd, user_nm, must_change_password, link_entry_allowed, ui_probe_allowed)"
                + " VALUES (?, 'x', ?, 0, 0, 0)", MAKER, MAKER);
        jdbc.update("INSERT INTO quring_domain_user (domain_name, user_id, added_by, added_at) VALUES ('kept', ?, 'root', CURRENT_TIMESTAMP)",
                MAKER);
        Files.deleteIfExists(REACH);
        server = SshTestServer.password(PASSWORD);
        dir = Files.createTempDirectory("quring-kept-srv").toRealPath();
        Files.writeString(dir.resolve("app.log"), "line one\nline two\n");
        domain(true);
        rows.save(new QuringSessionRemoteDir(SESSION, "web1", "kept", dir.toString(), LocalDateTime.now(ZoneOffset.UTC)));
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
    }

    // The user in TARGET_HOST is q-play's form; it is not the kept account's, and nothing may log in as it.
    private void domain(boolean agentAllowed) throws IOException {
        Files.writeString(DOMAINS.resolve(".env.kept"), "TARGET_HOST=ops@127.0.0.1:" + server.port() + "\nTARGET_DIR=" + dir
                + "\nSHIP_AUTH=password\nSHIP_AGENT_ALLOWED=" + agentAllowed + "\n");
    }

    @Test
    void aServerReadsTheKeyToEncryptAccountsToWithoutASignIn_andItStaysTheSame() throws Exception {
        HttpRequest get = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/servers/account-recipient")).build();
        HttpResponse<String> first = http.send(get, HttpResponse.BodyHandlers.ofString());

        assertThat(first.statusCode()).isEqualTo(200);
        assertThat(first.body().strip()).matches("age1[02-9ac-hj-np-z]{58}");
        assertThat(http.send(get, HttpResponse.BodyHandlers.ofString()).body()).isEqualTo(first.body());
    }

    // ---- the sandbox's commands ----

    private static final String NODE = node();

    private static String node() {
        try {
            Process p = new ProcessBuilder("node", "-e", "process.stdout.write(process.execPath)").start();
            String path = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
            return p.waitFor(10, TimeUnit.SECONDS) && p.exitValue() == 0 && !path.isEmpty() ? path : null;
        } catch (IOException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    private record Run(int code, String stdout, String stderr) {
    }

    private Process shim(Path script, String... args) throws IOException {
        List<String> command = new ArrayList<>(List.of(NODE, "--no-warnings", script.toString()));
        command.addAll(List.of(args));
        ProcessBuilder builder = new ProcessBuilder(command);
        Map<String, String> env = builder.environment();
        env.put("QUVI_REMOTE_URL", "http://127.0.0.1:" + port);
        env.put("QUVI_REMOTE_TOKEN", tokens.of(SESSION));
        env.put("QUVI_REMOTE_DIRS", "[{\"alias\":\"web1\",\"host\":\"kept\",\"dir\":\"" + dir + "\"}]");
        return builder.start();
    }

    private static Run finish(Process p) throws Exception {
        p.getOutputStream().close();
        assertThat(p.waitFor(60, TimeUnit.SECONDS)).as("the command ended").isTrue();
        return new Run(p.exitValue(), new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8),
                new String(p.getErrorStream().readAllBytes(), StandardCharsets.UTF_8));
    }

    // ---- the maker's app: the queue over HTTP, the run and the bytes over its link ----

    private JsonNode waiting() throws Exception {
        long until = System.currentTimeMillis() + 20_000;
        while (System.currentTimeMillis() < until) {
            HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/relay/pending"))
                    .header("Cookie", AuthCookies.LOGIN + "=" + cookie).header("x-quring-relay-caps", "net,secret,seal,remote").GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(r.statusCode()).isEqualTo(200);
            JsonNode list = JSON.readTree(r.body());
            if (list.size() > 0) {
                return list.get(0);
            }
            Thread.sleep(100);
        }
        throw new AssertionError("no call came to the app");
    }

    private void approve(String id) throws Exception {
        HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/relay/" + id + "/decision"))
                .header("Cookie", AuthCookies.LOGIN + "=" + cookie).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"approve\":true,\"device\":\"pc\"}")).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(JSON.readTree(r.body()).path("ok").asBoolean()).as(r.body()).isTrue();
    }

    private List<String> auditOf(String id) {
        return jdbc.queryForList("SELECT reason FROM quring_audit_log WHERE call_id = ? ORDER BY logged_at", String.class, id);
    }

    @Test
    void aCommandRunsInQuringWithTheKeptAccountOverTheAppsBytesAndItsOutputAndStatusAreTheCommandsOwn() throws Exception {
        Process p = shim(SSH, "web1", "cat app.log; echo warn >&2; exit 3");

        JsonNode call = waiting();
        assertThat(call.path("tool").asText()).isEqualTo("remote_exec");
        assertThat(call.path("auth").asText()).isEqualTo("password");
        assertThat(call.path("target").toString())
                .isEqualTo("{\"host\":\"127.0.0.1:" + server.port() + "\",\"dir\":\"" + dir + "\",\"jumpHost\":null}");
        String id = call.path("id").asText();
        approve(id);
        app.runCall(id);

        Run run = finish(p);
        assertThat(run.code()).isEqualTo(3);
        assertThat(run.stdout()).isEqualTo("line one\nline two\n");
        assertThat(run.stderr()).endsWith("\nwarn\n⟦remote " + id + " ask failed⟧\n");
        assertThat(app.result().toString()).isEqualTo("{\"type\":\"run_result\",\"relayCallId\":\"" + id + "\",\"ok\":false}");
        assertThat(app.opens).containsExactly("kept 127.0.0.1:" + server.port());
        assertThat(app.hostKeys).containsExactly("kept 127.0.0.1 " + server.fingerprint());
        assertThat(jdbc.queryForList("SELECT host_role || ' ' || fingerprint || ' ' || pinned_by FROM quring_domain_host_key", String.class))
                .containsExactly("target " + server.fingerprint() + " " + MAKER);
        assertThat(server.commands).containsExactly("cd -- '" + dir + "' || exit\ncat app.log; echo warn >&2; exit 3");
        assertThat(auditOf(id)).containsExactlyInAnyOrder("created", "asked:unlisted", "approved", "failed");
        assertThat(jdbc.queryForList("SELECT * FROM quring_audit_log WHERE call_id = ?", id).toString())
                .doesNotContain("app.log").doesNotContain("line one");

        Map<String, Object> session = jdbc.queryForMap("SELECT * FROM quring_domain_session WHERE call_id = ?", id);
        assertThat(session.get("user_id")).isEqualTo(MAKER);
        assertThat(session.get("device")).isEqualTo("pc");
        assertThat(session.get("end_reason")).isEqualTo("done");
        assertThat(session.get("ended_at")).isNotNull();
        String recorded = String.join("", jdbc.queryForList(
                "SELECT content FROM quring_text_store WHERE entity_type = 'domain_session' ORDER BY seq", String.class));
        assertThat(recorded).contains("\"tool\":\"remote_exec\"", "\"account\":\"shared\"", "cat app.log; echo warn >&2; exit 3")
                .doesNotContain("line one");

        app.runCall(id);
        assertThat(app.result().path("error").asText()).as("an approved call runs once").isEqualTo(KeptSessions.NOT_WAITING);
        assertThat(server.commands).hasSize(1);

        Process second = shim(SSH, "web1", "uptime");
        String next = waiting().path("id").asText();
        approve(next);
        app.runCall(next);
        assertThat(finish(second).code()).isZero();
        assertThat(app.hostKeys).as("the pinned key is not asked again").hasSize(1);
    }

    @Test
    void aFileIsPulledIntoTheSandboxAndPushedOntoTheServerThroughTheKeptAccount() throws Exception {
        Path into = Files.createTempDirectory("quring-kept-pull");
        Process pull = shim(SCP, "web1:app.log", into + "/");
        String id = waiting().path("id").asText();
        approve(id);
        app.runCall(id);
        Run pulled = finish(pull);
        assertThat(pulled.code()).as(pulled.stderr()).isZero();
        assertThat(Files.readString(into.resolve("app.log"))).isEqualTo("line one\nline two\n");

        Path local = Files.writeString(Files.createTempFile("quring-kept-push", ".txt"), "pushed through quring\n");
        Process push = shim(SCP, local.toString(), "web1:up.txt");
        JsonNode call = waiting();
        assertThat(call.path("auto").asBoolean()).as("a push is always asked").isFalse();
        approve(call.path("id").asText());
        app.runCall(call.path("id").asText());
        Run pushed = finish(push);
        assertThat(pushed.code()).as(pushed.stderr()).isZero();
        assertThat(pushed.stdout()).contains(dir + "/up.txt에 22 bytes를 썼어요.");
        assertThat(Files.readString(dir.resolve("up.txt"))).isEqualTo("pushed through quring\n");
    }

    private void jumpRoute(int openedPort) throws IOException {
        Files.writeString(REACH, """
                {"generated_at": "2026-12-27T00:00:00Z", "people": {"someone@example.com": [
                  {"host": "kept", "address": "192.0.2.9", "port": 22, "user": null, "route": "jump",
                   "targets": [{"address": "192.0.2.9", "port": 22}, {"address": "127.0.0.1", "port": %d}],
                   "jump": {"host": "jump-1", "address": "192.0.2.1", "port": 22, "user": "jump"}}]}}
                """.formatted(openedPort));
    }

    @Test
    void onTheJumpRouteACommandAndBothCopiesRunWithAKeptPrivateKeyAtTheAddressTheReachFileOpens() throws Exception {
        KeyPair pair = KeyPair.genKeyPair(new JSch(), KeyPair.RSA, 2048);
        ByteArrayOutputStream key = new ByteArrayOutputStream();
        pair.writePrivateKey(key);
        server.close();
        server = SshTestServer.publicKey(AuthorizedKeyEntry.parseAuthorizedKeyEntry(
                "ssh-rsa " + Base64.getEncoder().encodeToString(pair.getPublicKeyBlob())).resolvePublicKey(null, PublicKeyEntryResolver.IGNORING));
        domain(true);
        accounts.set("kept", new KeptAccounts.Input(new KeptAccounts.Leg(SshTestServer.USER, null, key.toString(StandardCharsets.US_ASCII),
                null), null, null), "root", KeptAccounts.Kind.SHARED);
        jumpRoute(server.port());

        Process exec = shim(SSH, "web1", "cat app.log");
        run(waiting());
        Run done = finish(exec);
        assertThat(done.stdout()).as(done.stderr()).isEqualTo("line one\nline two\n");
        assertThat(jdbc.queryForList("SELECT host_name || ':' || port_no FROM quring_domain_host_key", String.class))
                .containsExactly("127.0.0.1:" + server.port());

        Path into = Files.createTempDirectory("quring-kept-jump");
        Process pull = shim(SCP, "web1:app.log", into + "/");
        run(waiting());
        assertThat(finish(pull).code()).isZero();
        assertThat(into.resolve("app.log")).hasContent("line one\nline two\n");
        Process push = shim(SCP, into.resolve("app.log").toString(), "web1:copy.log");
        run(waiting());
        assertThat(finish(push).code()).isZero();
        assertThat(dir.resolve("copy.log")).hasContent("line one\nline two\n");
        assertThat(app.opens).hasSize(3).containsOnly("kept 127.0.0.1:" + server.port());
        assertThat(app.hostKeys).as("asked once, then pinned").hasSize(1);
    }

    @Test
    void onTheJumpRouteAnAddressTheReachFileDoesNotOpenIsRefusedBeforeTheAppIsAsked() throws Exception {
        jumpRoute(server.port() == 1 ? 2 : 1);
        Process p = shim(SSH, "web1", "uptime");
        run(waiting());

        assertThat(finish(p).stderr()).contains("jump 호스트에서 열어 둔 주소");
        assertThat(app.opens).isEmpty();
    }

    @Test
    void theAppIsToldTheAddressAloneForAKeptAccountAndTheLoginWithItForAKeyDomain() throws Exception {
        Path keyed = DOMAINS.resolve(".env.keyed");
        Files.writeString(keyed, "TARGET_HOST=ops@192.0.2.60:2222\nTARGET_DIR=/srv\nJUMP_HOST=hop@192.0.2.1\n");
        jdbc.update("INSERT INTO quring_domain_user (domain_name, user_id, added_by, added_at) VALUES ('keyed', ?, 'root', CURRENT_TIMESTAMP)",
                MAKER);
        try {
            JsonNode list = JSON.readTree(http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/native/ssh-domains"))
                    .header("Cookie", AuthCookies.LOGIN + "=" + cookie).build(), HttpResponse.BodyHandlers.ofString()).body()).path("domains");
            assertThat(list).hasSize(2);
            assertThat(list.get(0).path("target").path("host").asText()).isEqualTo("127.0.0.1");
            assertThat(list.get(0).path("reach").path("address").asText()).isEqualTo("127.0.0.1");
            assertThat(list.get(1).path("target").toString()).isEqualTo("{\"host\":\"ops@192.0.2.60\",\"port\":2222,\"dir\":\"/srv\"}");
            assertThat(list.get(1).path("jump").toString()).isEqualTo("{\"host\":\"hop@192.0.2.1\",\"port\":22}");
            assertThat(list.get(1).path("reach").path("address").asText()).isEqualTo("192.0.2.60");
        } finally {
            Files.delete(keyed);
        }
    }

    private void run(JsonNode call) throws Exception {
        approve(call.path("id").asText());
        app.runCall(call.path("id").asText());
    }

    @Test
    void aChangedHostKeyIsRefusedBeforeAnyLoginAndOnlyForgettingThePinLetsANewOneBeConfirmed() throws Exception {
        jdbc.update("INSERT INTO quring_domain_host_key (domain_name, host_role, host_name, port_no, fingerprint, pinned_by, pinned_at)"
                + " VALUES ('kept', 'target', '127.0.0.1', ?, 'SHA256:another', 'someone', CURRENT_TIMESTAMP)", server.port());
        Process p = shim(SSH, "web1", "uptime");
        String id = waiting().path("id").asText();
        approve(id);
        app.runCall(id);

        Run run = finish(p);
        assertThat(run.code()).as("failed with no exit status of its own").isEqualTo(1);
        assertThat(run.stderr()).contains("호스트 키(" + server.fingerprint() + ")가 고정된 키가 아니거나 확인받지 못해 접속하지 않았어요");
        assertThat(app.hostKeys).as("a changed key is not asked").isEmpty();
        assertThat(server.logins).as("no secret was sent").hasValue(0);
        assertThat(jdbc.queryForObject("SELECT end_reason FROM quring_domain_session WHERE call_id = ?", String.class, id))
                .startsWith("connect failed: ");

        assertThat(hostKeys.forget("kept", "root")).isTrue();
        Process again = shim(SSH, "web1", "uptime");
        String next = waiting().path("id").asText();
        approve(next);
        app.runCall(next);
        assertThat(finish(again).code()).isZero();
        assertThat(app.hostKeys).containsExactly("kept 127.0.0.1 " + server.fingerprint());
    }

    @Test
    void aCallWhoseDomainNoLongerAllowsTheAgentRunsNothingAndSaysWhy() throws Exception {
        Process p = shim(SSH, "web1", "uptime");
        String id = waiting().path("id").asText();
        approve(id);
        domain(false);
        app.runCall(id);

        Run run = finish(p);
        assertThat(run.code()).as("failed with no exit status of its own").isEqualTo(1);
        assertThat(run.stderr()).contains("도메인 kept이 대화 에이전트를 허용하지 않아 실행하지 않았다.");
        assertThat(app.opens).isEmpty();
        assertThat(server.commands).isEmpty();
    }

    @Test
    void theAgentAccountLogsInWhereOneIsKept() throws Exception {
        accounts.set("kept", new KeptAccounts.Input(new KeptAccounts.Leg(SshTestServer.USER, "not-the-password", null, null), null, null),
                "root", KeptAccounts.Kind.SHARED);
        accounts.set("kept", new KeptAccounts.Input(new KeptAccounts.Leg(SshTestServer.USER, PASSWORD, null, null), null, null), "root",
                KeptAccounts.Kind.AGENT);
        Process p = shim(SSH, "web1", "echo agent");
        String id = waiting().path("id").asText();
        approve(id);
        app.runCall(id);

        Run run = finish(p);
        assertThat(run.code()).as(run.stderr()).isZero();
        assertThat(run.stdout()).isEqualTo("agent\n");
        assertThat(String.join("", jdbc.queryForList("SELECT content FROM quring_text_store WHERE entity_type = 'domain_session'", String.class)))
                .contains("\"account\":\"agent\"");
    }

    @Test
    void aSecretSlotIsRefusedAtTheDoorOnADomainWhoseAccountQuringKeeps() throws Exception {
        Run run = finish(shim(SSH, "--secret", "API_KEY", "web1", "echo $API_KEY"));

        assertThat(run.code()).isEqualTo(255);
        assertThat(run.stderr()).contains("비밀값 칸을 쓸 수 없어");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_pc_call", Integer.class)).isZero();
    }

    @Test
    void theKeptSecretsAreStoredOnlySealedAndAManagerIsShownNoSecret() {
        accounts.set("kept", new KeptAccounts.Input(new KeptAccounts.Leg(" " + SshTestServer.USER + " ", PASSWORD, null, null), null,
                "sudo-secret"), "root", KeptAccounts.Kind.SHARED);

        List<String> stored = jdbc.queryForList("SELECT content FROM quring_text_store WHERE entity_type = 'domain_account'", String.class);
        assertThat(stored).hasSize(2).allMatch(s -> s.startsWith("QVS2:"));
        assertThat(String.join("", stored)).doesNotContain(PASSWORD).doesNotContain("sudo-secret");
        assertThat(jdbc.queryForList("SELECT * FROM quring_domain_account").toString()).doesNotContain(PASSWORD);
        KeptAccounts.Summary summary = accounts.summary("kept", KeptAccounts.Kind.SHARED).orElseThrow();
        assertThat(summary.username()).isEqualTo(SshTestServer.USER);
        assertThat(summary.auth()).isEqualTo("password");
        assertThat(summary.sudo()).isTrue();
        assertThat(summary.toString()).doesNotContain(PASSWORD).doesNotContain("sudo-secret");
        assertThat(accounts.open("kept", KeptAccounts.Kind.SHARED).orElseThrow().sudo()).isEqualTo("sudo-secret");

        assertThatThrownBy(() -> accounts.set("kept", new KeptAccounts.Input(new KeptAccounts.Leg("user1", "a", null, null),
                new KeptAccounts.Leg("jumper", "b", null, null), null), "root", KeptAccounts.Kind.SHARED))
                .isInstanceOf(KeptAccounts.Refused.class).hasMessage("account refused: jump-unexpected");
        assertThatThrownBy(() -> accounts.set("kept", new KeptAccounts.Input(new KeptAccounts.Leg("user1", "a", "key", null), null, null),
                "root", KeptAccounts.Kind.SHARED)).hasMessage("account refused: one-secret");
        assertThatThrownBy(() -> accounts.set("kept", new KeptAccounts.Input(new KeptAccounts.Leg("user1", null, "not a key", null), null,
                null), "root", KeptAccounts.Kind.SHARED)).hasMessage("account refused: bad-key");
        assertThatThrownBy(() -> accounts.set("nowhere", new KeptAccounts.Input(new KeptAccounts.Leg("user1", "a", null, null), null,
                null), "root", KeptAccounts.Kind.SHARED)).hasMessage("account refused: not-found");
        assertThatThrownBy(() -> accounts.set("kept", new KeptAccounts.Input(new KeptAccounts.Leg("-bad", "a", null, null), null,
                null), "root", KeptAccounts.Kind.SHARED)).hasMessage("account refused: bad-username");

        assertThat(accounts.remove("kept", "root", KeptAccounts.Kind.SHARED)).isTrue();
        assertThat(accounts.has("kept", KeptAccounts.Kind.SHARED)).isFalse();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_text_store WHERE entity_type = 'domain_account'", Integer.class)).isZero();
    }
}
