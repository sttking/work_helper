package com.daquv.quviagent.remotedir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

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
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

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
import com.daquv.quviagent.fixture.RefusingPort;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.issuer.AuthCookies;
import com.daquv.quviagent.nativeapp.LinkedPeople;
import com.daquv.quviagent.nativeapp.NativeLinks;
import com.daquv.quviagent.pccall.PcCalls;
import com.daquv.quviagent.settings.UserSettingService;
import com.daquv.quviagent.store.SessionOwners;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * boundary — the sandbox's own {@code ssh} (the script the standard image carries) against this server: its command becomes one PC
 * call on the queue with the command rules' judgement, the maker's app reads it from {@code /relay/pending}, decides it and posts
 * its result, and the command prints the output and exits with the status as its own — or with the person's words when they refuse.
 * Another participant's turn makes no call. Each step leaves an Audit Log line that carries neither the command nor its output.
 * The sandbox's own {@code scp} pulls a file into the sandbox and pushes one onto the server byte for byte, through this process alone
 * and never through the database, and a file over 20 MB is refused before any call by the command and by the door. A directory
 * attached or taken off while the turn runs is what the next command acts on, whatever the command was given when it started.
 * A command whose call was taken by an instance that has just been stopped still prints its output, and makes no second call.
 *
 * Rule: RD-A10, RD-I8, RD-I11, RD-I33, RD-C2, RD-C4, SBX-I18
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "test.mcp-server.url=http://127.0.0.1:1/mcp", "test.llm.model-type=vllm", "test.llm.model=test-model",
        "spring.datasource.url=jdbc:h2:mem:remoteshim;DB_CLOSE_DELAY=-1", "quvi.agent.instance-id=here",
        "quvi.agent.instance-address=http://here:8020", "quvi.agent.instance-key=the-instance-key"})
class RemoteShimEndToEndTest {

    private static final Path SHIM = Path.of("sandbox", "remote-shim", "ssh.mjs").toAbsolutePath().normalize();
    private static final Path SCP = Path.of("sandbox", "remote-shim", "scp.mjs").toAbsolutePath().normalize();
    private static final int MB20 = 20 * 1024 * 1024;
    private static final Path DOMAINS;
    private static final String SESSION = "s-remote-e2e";
    private static final String MAKER = "maker-e2e";
    private static final ObjectMapper JSON = new ObjectMapper();

    static {
        try {
            DOMAINS = Files.createTempDirectory("quring-domains");
            Files.writeString(DOMAINS.resolve(".env.acme"), "TARGET_HOST=192.0.2.50\nTARGET_DIR=/srv/acme\nSHIP_AGENT_ALLOWED=true\n");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("quvi.agent.remote.domains-dir", DOMAINS::toString);
    }

    // who started the running turn, and whether the maker's app is linked, are the two things this test sets; no mock, so no agent
    // is attached to the JVM that serves the shim
    private static final AtomicReference<String> ASKER = new AtomicReference<>(MAKER);

    @TestConfiguration
    static class Beans {
        @Bean
        @Primary
        SessionOwners testSessionOwners() {
            return id -> SESSION.equals(id) ? Optional.of(new SessionOwners.Standing(MAKER, ASKER.get(), SessionOwners.State.ACTIVE))
                    : Optional.empty();
        }

        @Bean
        @Primary
        NativeLinks testNativeLinks() {
            return new LinkedPeople().link(MAKER);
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
    private PcCalls calls;
    @Autowired
    private UserSettingService settings;

    private final HttpClient http = HttpClient.newHttpClient();
    private String cookie;

    @BeforeEach
    void setUp() {
        assumeTrue(Files.isRegularFile(SHIM) && nodeExists(), "node and the shim are needed");
        jdbc.update("DELETE FROM quring_pc_call");
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type = 'pc_call'");
        jdbc.update("DELETE FROM quring_session_remote_dir WHERE session_id = ?", SESSION);
        jdbc.update("DELETE FROM quring_domain_user WHERE user_id = ?", MAKER);
        jdbc.update("DELETE FROM quvi_login_session WHERE user_id = ?", MAKER);
        jdbc.update("DELETE FROM quvi_user WHERE user_id = ?", MAKER);
        jdbc.update("INSERT INTO quvi_user (user_id, user_pwd, user_nm, must_change_password, link_entry_allowed, ui_probe_allowed)"
                + " VALUES (?, 'x', ?, 0, 0, 0)", MAKER, MAKER);
        jdbc.update("INSERT INTO quring_domain_user (domain_name, user_id, added_by, added_at) VALUES ('acme', ?, 'root', CURRENT_TIMESTAMP)",
                MAKER);
        rows.save(new QuringSessionRemoteDir(SESSION, "web1", "acme", "/srv/acme", LocalDateTime.now(ZoneOffset.UTC)));
        ASKER.set(MAKER);
        cookie = logins.open(MAKER);
    }

    private static final String NODE = node();

    // The interpreter itself, not a version manager's shim in front of it — a shim may write its own lines on stderr.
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

    private static boolean nodeExists() {
        return NODE != null;
    }

    private record Run(int code, String stdout, String stderr) {
    }

    private Process ssh(String... args) throws IOException {
        return shim(SHIM, args);
    }

    private Process scp(String... args) throws IOException {
        return shim(SCP, args);
    }

    private Process shim(Path script, String... args) throws IOException {
        List<String> command = new ArrayList<>(List.of(NODE, "--no-warnings", script.toString()));
        command.addAll(List.of(args));
        ProcessBuilder builder = new ProcessBuilder(command);
        Map<String, String> env = builder.environment();
        env.put("QUVI_REMOTE_URL", "http://127.0.0.1:" + port);
        env.put("QUVI_REMOTE_TOKEN", tokens.of(SESSION));
        env.put("QUVI_REMOTE_DIRS", "[{\"alias\":\"web1\",\"host\":\"acme\",\"dir\":\"/srv/acme\"}]");
        return builder.start();
    }

    private static Run finish(Process p) throws Exception {
        p.getOutputStream().close();
        assertThat(p.waitFor(60, TimeUnit.SECONDS)).as("the command ended").isTrue();
        return new Run(p.exitValue(), new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8),
                new String(p.getErrorStream().readAllBytes(), StandardCharsets.UTF_8));
    }

    // ---- the maker's desktop app, as the shell speaks to the queue ----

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

    private JsonNode post(String path, String body) throws Exception {
        HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Cookie", AuthCookies.LOGIN + "=" + cookie).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).as(path + " " + r.body()).isEqualTo(200);
        return JSON.readTree(r.body());
    }

    @Test
    void aCommandReadsItsResultWhenTheInstanceThatTookItsCallWasStopped() throws Exception {
        Process p = ssh("web1", "touch", "restarted");
        String id = waiting().path("id").asText();
        jdbc.update("DELETE FROM quring_instance WHERE instance_id = 'gone'");
        jdbc.update("INSERT INTO quring_instance (instance_id, boot_id, started_at, seen_at, address) VALUES "
                + "('gone', 'boot-gone', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, ?)", "http://127.0.0.1:" + RefusingPort.take());
        jdbc.update("UPDATE quring_pc_call SET owner_instance = 'gone', owner_boot_id = 'boot-gone' WHERE call_id = ?", id);
        calls.decide(id, MAKER, true, "pc", null);
        calls.result(id, MAKER, new PcCallApi.Result(true, 0, "done once\n", null, null));

        Run r = finish(p);

        assertThat(r.stdout()).as(r.stderr()).contains("done once");
        assertThat(r.code()).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_pc_call", Integer.class)).as("it ran once").isEqualTo(1);
    }

    @Test
    void aReadRunsOnTheAppAndItsOutputAndExitStatusAreTheCommandsOwn() throws Exception {
        Process p = ssh("-T", "web1", "cat", "app.log", "|", "grep", "ERROR");

        JsonNode call = waiting();
        assertThat(call.path("kind").asText()).isEqualTo("ship");
        assertThat(call.path("domain").asText()).isEqualTo("acme");
        assertThat(call.path("tool").asText()).isEqualTo("remote_exec");
        assertThat(call.path("args").toString()).isEqualTo("{\"command\":\"cat app.log | grep ERROR\",\"dir\":\"/srv/acme\",\"alias\":\"web1\"}");
        assertThat(call.path("auto").asBoolean()).as("a line of reads runs at once").isTrue();
        assertThat(call.path("judgement").path("verdict").asText()).isEqualTo("auto");
        assertThat(call.path("conversation").path("id").asText()).isEqualTo(SESSION);
        assertThat(call.path("target").toString()).isEqualTo("{\"host\":\"192.0.2.50\",\"dir\":\"/srv/acme\",\"jumpHost\":null}");
        assertThat(call.path("auth").asText()).isEqualTo("key");
        String id = call.path("id").asText();

        assertThat(post("/relay/" + id + "/decision", "{\"approve\":true,\"device\":\"pc\"}").path("ok").asBoolean()).isTrue();
        post("/relay/" + id + "/result", "{\"ok\":false,\"exitCode\":3,\"stdout\":\"ERROR one\\n\",\"stderr\":\"grep: warn\\n\"}");

        Run run = finish(p);
        assertThat(run.code()).isEqualTo(3);
        assertThat(run.stdout()).isEqualTo("ERROR one\n");
        assertThat(run.stderr()).isEqualTo("grep: warn\n⟦remote " + id + " auto failed⟧\n");

        List<Map<String, Object>> lines = jdbc.queryForList("SELECT * FROM quring_audit_log WHERE call_id = ?", id);
        assertThat(lines).hasSizeGreaterThanOrEqualTo(3);
        assertThat(lines.toString()).doesNotContain("app.log").doesNotContain("ERROR one");
    }

    @Test
    void aDirectoryAttachedOrTakenOffWhileTheTurnRunsIsWhatTheNextCommandSees() throws Exception {
        // The command's env lists web1 alone, as when the command started.
        rows.save(new QuringSessionRemoteDir(SESSION, "web2", "acme", "/srv/acme/b", LocalDateTime.now(ZoneOffset.UTC)));
        Run listed = finish(ssh());
        assertThat(listed.stderr()).contains("  web2  acme:/srv/acme/b");

        Process p = ssh("web2", "ls");
        JsonNode call = waiting();
        assertThat(call.path("args").path("alias").asText()).isEqualTo("web2");
        assertThat(call.path("args").path("dir").asText()).isEqualTo("/srv/acme/b");
        String id = call.path("id").asText();
        post("/relay/" + id + "/decision", "{\"approve\":true,\"device\":\"pc\"}");
        post("/relay/" + id + "/result", "{\"ok\":true,\"exitCode\":0,\"stdout\":\"a\\n\"}");
        assertThat(finish(p).code()).isZero();

        rows.deleteById(new QuringSessionRemoteDir.Key(SESSION, "web1"));
        Run refused = finish(ssh("web1", "ls"));
        assertThat(refused.code()).isEqualTo(255);
        assertThat(refused.stderr()).contains("'web1' 라는 원격 서버가 없어요");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_pc_call", Integer.class)).as("no call for it").isEqualTo(1);
    }

    @Test
    void anAskedCommandWaitsForThePersonAndTheirRefusalIsTheCommandsEnd() throws Exception {
        Process p = ssh("web1", "rm -f app.log");

        JsonNode call = waiting();
        assertThat(call.path("auto").asBoolean()).isFalse();
        assertThat(call.path("judgement").path("verdict").asText()).isEqualTo("ask");
        String id = call.path("id").asText();
        Thread.sleep(1500); // the command has read its call as asked at least once
        post("/relay/" + id + "/decision", "{\"approve\":false,\"device\":\"pc\",\"reason\":\"운영 중이라 안 돼요\"}");

        Run run = finish(p);
        assertThat(run.code()).isEqualTo(255);
        assertThat(run.stdout()).isEmpty();
        List<String> lines = List.of(run.stderr().split("\n"));
        assertThat(lines.stream().filter(l -> l.contains("앱에서 승인을 기다려요"))).hasSize(1);
        assertThat(lines).contains("[remote] 사람이 거절했어요: 운영 중이라 안 돼요");
        assertThat(lines.get(lines.size() - 1)).isEqualTo("⟦remote " + id + " ask rejected⟧");
    }

    private byte[] content(String id) throws Exception {
        HttpResponse<byte[]> r = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/relay/" + id + "/content"))
                .header("Cookie", AuthCookies.LOGIN + "=" + cookie).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.headers().firstValue("Content-Type")).contains("application/octet-stream");
        return r.body();
    }

    private static byte[] bytes(int size) {
        byte[] b = new byte[size];
        new Random(7).nextBytes(b);
        return b;
    }

    @Test
    void aPulledFileLandsInTheSandboxAsTheServerHadItAndIsNotKeptAfter() throws Exception {
        Path into = Files.createTempDirectory("quring-scp-pull");
        byte[] file = bytes(3 * 1024 * 1024 + 17);
        Process p = scp("web1:logs/app.log", into.toString() + "/");

        JsonNode call = waiting();
        assertThat(call.path("tool").asText()).isEqualTo("remote_pull");
        assertThat(call.path("args").toString()).isEqualTo("{\"path\":\"/srv/acme/logs/app.log\",\"dir\":\"/srv/acme\",\"alias\":\"web1\"}");
        assertThat(call.path("auto").asBoolean()).as("a pull is a read").isTrue();
        String id = call.path("id").asText();
        post("/relay/" + id + "/decision", "{\"approve\":true,\"device\":\"pc\"}");
        post("/relay/" + id + "/result", "{\"ok\":true,\"contentBase64\":\"" + Base64.getEncoder().encodeToString(file) + "\"}");

        Run run = finish(p);
        assertThat(run.code()).as(run.stderr()).isZero();
        assertThat(Files.readAllBytes(into.resolve("app.log"))).isEqualTo(file);
        assertThat(run.stderr()).endsWith("⟦remote " + id + " auto done⟧\n");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_text_store WHERE entity_type = 'pc_call' AND content LIKE ?",
                Integer.class, "%" + Base64.getEncoder().encodeToString(Arrays.copyOf(file, 30)) + "%"))
                .as("the file never reaches the database").isZero();
        assertThat(calls.takePulled(id)).as("collected, so gone").isEmpty();
    }

    @Test
    void aPushedFileIsAskedThenReadByTheAppByteForByteAndTheCommandEndsWithTheAppsResult() throws Exception {
        Path local = Files.createTempFile("quring-scp-push", ".bin");
        byte[] file = bytes(5 * 1024 * 1024 + 3);
        Files.write(local, file);
        Process p = scp(local.toString(), "web1:upload/");

        JsonNode call = waiting();
        assertThat(call.path("tool").asText()).isEqualTo("remote_push");
        assertThat(call.path("auto").asBoolean()).as("a push on a customer's server is always asked").isFalse();
        assertThat(call.path("args").path("path").asText()).isEqualTo("/srv/acme/upload/" + local.getFileName());
        assertThat(call.path("args").path("size").asInt()).isEqualTo(file.length);
        String id = call.path("id").asText();
        post("/relay/" + id + "/decision", "{\"approve\":true,\"device\":\"pc\"}");
        assertThat(content(id)).isEqualTo(file);
        post("/relay/" + id + "/result", "{\"ok\":true,\"stdout\":\"/srv/acme/upload/x에 " + file.length + " bytes를 썼어요.\"}");

        Run run = finish(p);
        assertThat(run.code()).as(run.stderr()).isZero();
        assertThat(run.stdout()).contains(file.length + " bytes를 썼어요");
        assertThat(run.stderr()).endsWith("⟦remote " + id + " ask done⟧\n");
        HttpResponse<String> after = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/relay/" + id + "/content"))
                .header("Cookie", AuthCookies.LOGIN + "=" + cookie).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(after.statusCode()).as("the call is over, so its file is gone").isEqualTo(404);
    }

    @Test
    void aFileOver20MbIsRefusedBeforeAnyCallByTheCommandAndByTheDoor() throws Exception {
        Path local = Files.createTempFile("quring-scp-big", ".bin");
        Files.write(local, new byte[MB20 + 1]);

        Run run = finish(scp(local.toString(), "web1:big.bin"));
        assertThat(run.code()).isEqualTo(255);
        assertThat(run.stderr()).startsWith("[remote] ").contains("20 MB 까지");

        String body = "{\"alias\":\"web1\",\"path\":\"big.bin\",\"contentBase64\":\"" + Base64.getEncoder().encodeToString(new byte[MB20 + 1])
                + "\"}";
        HttpResponse<String> door = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/remote/push"))
                .header("Authorization", "Bearer " + tokens.of(SESSION)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(door.statusCode()).isEqualTo(403);
        assertThat(JSON.readTree(door.body()).path("refused").asText()).isEqualTo(RemoteCalls.bigFile());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_pc_call", Integer.class)).isZero();
    }

    @Test
    void theCommandsOwnSentencesAreInTheMakersLanguage() throws Exception {
        assertThat(finish(ssh("web9", "uptime")).stderr()).startsWith("[remote] 'web9' 라는 원격 서버가 없어요.");
        settings.save(new PersonKey(MAKER), Map.of(UserSettingService.LANGUAGE, "en"));
        try {
            Run unknown = finish(ssh("web9", "uptime"));
            assertThat(unknown.code()).isEqualTo(255);
            assertThat(unknown.stderr()).isEqualTo("[remote] There is no remote server 'web9'.\n"
                    + "[remote] This conversation's remote servers:\n  web1  acme:/srv/acme\n");
        } finally {
            settings.save(new PersonKey(MAKER), Map.of(UserSettingService.LANGUAGE, "ko"));
        }
    }

    @Test
    void anotherParticipantsTurnMakesNoCallAndTheCommandSaysWhy() throws Exception {
        ASKER.set("guest");

        Run run = finish(ssh("web1", "uptime"));

        assertThat(run.code()).isEqualTo(255);
        assertThat(run.stderr()).startsWith("[remote] ").contains("대화를 만든 사람의 것");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_pc_call", Integer.class)).isZero();
    }
}
