package com.daquv.quviagent.remotedir;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Random;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.issuer.AuthCookies;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * boundary — the work space of a {@code password} domain as the app's link speaks it: the app is told whether it can be opened, a
 * terminal and a files pane run over the app's bytes with the kept account to a real SSH server, on both routes, a file goes both
 * ways whole and is taken up where it was cut, and the record holds what was typed and done but no output, no secret and no content.
 *
 * Rule: RD-I35, RD-I31, RD-C6, RD-C8
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "test.mcp-server.url=http://127.0.0.1:1/mcp", "test.llm.model-type=vllm", "test.llm.model=test-model",
        "quvi.agent.remote.files-max-bytes=4000000"})
class KeptWorkSpaceEndToEndTest {

    private static final Path DOMAINS;
    private static final Path REACH;
    private static final String PERSON = "person-work";
    private static final String PASSWORD = "kept-pw";
    private static final ObjectMapper JSON = new ObjectMapper();

    static {
        try {
            DOMAINS = Files.createTempDirectory("quring-work-domains");
            REACH = Files.createTempDirectory("quring-work-reach").resolve("ssh-reach.json");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("quvi.agent.remote.domains-dir", DOMAINS::toString);
        registry.add("quvi.agent.remote.reach-file", REACH::toString);
    }

    @LocalServerPort
    private int port;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private LoginSessions logins;
    @Autowired
    private KeptAccounts accounts;

    private final HttpClient http = HttpClient.newHttpClient();
    private SshTestServer server;
    private Path dir;
    private String cookie;
    private TestAppLink app;
    private int refs;

    @BeforeEach
    void setUp() throws Exception {
        for (String table : List.of("quring_domain_account", "quring_domain_host_key", "quring_domain_session")) {
            jdbc.update("DELETE FROM " + table);
        }
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type IN ('domain_account', 'domain_session')");
        jdbc.update("DELETE FROM quring_domain_user WHERE user_id = ?", PERSON);
        jdbc.update("DELETE FROM quvi_login_session WHERE user_id = ?", PERSON);
        jdbc.update("DELETE FROM quvi_user WHERE user_id = ?", PERSON);
        jdbc.update("INSERT INTO quvi_user (user_id, user_pwd, user_nm, must_change_password, link_entry_allowed, ui_probe_allowed)"
                + " VALUES (?, 'x', ?, 0, 0, 0)", PERSON, PERSON);
        jdbc.update("INSERT INTO quring_domain_user (domain_name, user_id, added_by, added_at) VALUES ('work', ?, 'root', CURRENT_TIMESTAMP)",
                PERSON);
        Files.deleteIfExists(REACH);
        server = SshTestServer.password(PASSWORD);
        dir = Files.createTempDirectory("quring-work-srv").toRealPath();
        // The conversation's agent is off here: a person's own terminal does not ask that switch.
        Files.writeString(DOMAINS.resolve(".env.work"), "TARGET_HOST=ops@127.0.0.1:" + server.port() + "\nTARGET_DIR=" + dir
                + "\nSHIP_AUTH=password\nSHIP_AGENT_ALLOWED=false\n");
        keep();
        cookie = logins.open(PERSON);
        app = new TestAppLink(http, port, cookie);
    }

    @AfterEach
    void tearDown() throws Exception {
        app.close();
        server.close();
    }

    private void keep() {
        accounts.set("work", new KeptAccounts.Input(new KeptAccounts.Leg(SshTestServer.USER, PASSWORD, null, null), null, null), "root",
                KeptAccounts.Kind.SHARED);
    }

    private void jumpRoute(int openedPort) throws IOException {
        Files.writeString(REACH, """
                {"generated_at": "2026-12-27T00:00:00Z", "people": {"someone@example.com": [
                  {"host": "work", "address": "127.0.0.1", "port": %d, "user": null, "route": "jump",
                   "jump": {"host": "jump-1", "address": "192.0.2.1", "port": 22, "user": "jump"}}]}}
                """.formatted(openedPort));
    }

    private JsonNode domain() throws Exception {
        return JSON.readTree(http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/native/ssh-domains"))
                .header("Cookie", AuthCookies.LOGIN + "=" + cookie).build(), HttpResponse.BodyHandlers.ofString()).body())
                .path("domains").path(0);
    }

    private static ObjectNode message(String type) {
        return JSON.createObjectNode().put("type", type);
    }

    private JsonNode next() throws InterruptedException {
        JsonNode m = app.workSpace.poll(30, TimeUnit.SECONDS);
        assertThat(m).as("a message within 30 s").isNotNull();
        return m;
    }

    private JsonNode open(String type) throws InterruptedException {
        String ref = "r" + ++refs;
        app.say(message(type).put("domain", "work").put("cols", 100).put("rows", 40).put("ref", ref));
        JsonNode m = next();
        assertThat(m.path("ref").asText()).isEqualTo(ref);
        return m;
    }

    private void type(int shell, String keys) {
        app.say(message("shell_input").put("shell", shell).put("data", keys));
    }

    private String shownUntil(String end) throws InterruptedException {
        StringBuilder out = new StringBuilder();
        while (out.indexOf(end) < 0) {
            JsonNode m = next();
            assertThat(m.path("type").asText()).as(m.toString()).isEqualTo("shell_output");
            out.append(m.path("data").asText());
        }
        return out.toString();
    }

    private JsonNode op(int sftp, ObjectNode req) throws InterruptedException {
        String ref = "o" + ++refs;
        app.say(message("sftp_op").put("sftp", sftp).put("ref", ref).set("req", req));
        JsonNode m = next();
        assertThat(m.path("ref").asText()).as(m.toString()).isEqualTo(ref);
        return m;
    }

    private static ObjectNode req(String op, Object path) {
        ObjectNode r = JSON.createObjectNode().put("op", op);
        return path == null ? r : r.put("path", path.toString());
    }

    private static void ok(JsonNode m) {
        assertThat(m.path("ok").asBoolean()).as(m.toString()).isTrue();
    }

    // The app's own loop: a piece at a time, each answered before the next.
    private void pieces(int sftp, int handle, byte[] data, int from, int to) throws InterruptedException {
        for (int at = from; at < to; at += KeptFiles.CHUNK) {
            byte[] piece = Arrays.copyOfRange(data, at, Math.min(to, at + KeptFiles.CHUNK));
            ok(op(sftp, req("upload_chunk", null).put("handle", handle).put("data", Base64.getEncoder().encodeToString(piece))));
        }
    }

    private String recorded() {
        return String.join("\n", jdbc.queryForList(
                "SELECT content FROM quring_text_store WHERE entity_type = 'domain_session' ORDER BY entity_id, field_name, seq", String.class));
    }

    private String endOf(String kind) throws InterruptedException {
        for (int i = 0; i < 100; i++) {
            List<String> ends = jdbc.queryForList("SELECT end_reason FROM quring_domain_session WHERE session_kind = ? AND ended_at IS NOT NULL",
                    String.class, kind);
            if (!ends.isEmpty()) {
                return ends.get(0);
            }
            Thread.sleep(100);
        }
        throw new AssertionError("the " + kind + " session did not end in the record");
    }

    @Test
    void theAppIsToldWhetherTheWorkSpaceOpensAndWhyNot() throws Exception {
        assertThat(domain().path("canConnect").asBoolean()).isTrue();
        assertThat(domain().has("unavailable")).isFalse();

        jumpRoute(server.port());
        assertThat(domain().path("canConnect").asBoolean()).isTrue();
        jumpRoute(1);
        assertThat(domain().path("canConnect").asBoolean()).isFalse();
        assertThat(domain().path("unavailable").asText()).contains("jump 호스트에서 열어 둔 주소");
        assertThat(open("shell_open").path("reason").asText()).contains("jump 호스트에서 열어 둔 주소");

        Files.delete(REACH);
        accounts.remove("work", "root", KeptAccounts.Kind.SHARED);
        assertThat(domain().path("unavailable").asText()).isEqualTo("아직 보관된 계정이 없어요.");
        assertThat(open("sftp_open").path("type").asText()).isEqualTo("sftp_failed");

        keep();
        jdbc.update("DELETE FROM quring_domain_user WHERE user_id = ?", PERSON);
        assertThat(open("shell_open").path("reason").asText()).contains("쓸 수 있는 사람이 아니에요");
        assertThat(server.logins).hasValue(0);
    }

    @Test
    void aTerminalRunsWithTheKeptAccountAndRecordsWhatWasTypedButNoSecretAndNoOutput() throws Exception {
        JsonNode opened = open("shell_open");
        assertThat(opened.path("type").asText()).as(opened.toString()).isEqualTo("shell_opened");
        int shell = opened.path("shell").asInt();
        shownUntil("$ ");
        type(shell, "size\r");
        assertThat(shownUntil("x40\r\n$ ")).contains("100x40");
        app.say(message("shell_resize").put("shell", shell).put("cols", 120).put("rows", 50));
        type(shell, "echo 안녕\r");
        shownUntil("echo 안녕\r\n$ ");
        type(shell, "size\r");
        assertThat(shownUntil("x50\r\n$ ")).contains("120x50");
        type(shell, "ask\r");
        shownUntil("Password: ");
        type(shell, "typed-secret\r");
        shownUntil("thanks\r\n$ ");

        TestAppLink other = new TestAppLink(http, port, logins.open(PERSON), "pc-2");
        other.say(message("shell_input").put("shell", shell).put("data", "from another link\r"));
        other.say(message("shell_close").put("shell", shell));
        type(shell, "exit\r");
        assertThat(shownUntil("exit\r\n")).as("no other link reaches the terminal").doesNotContain("another");
        other.close();
        JsonNode closed = next();
        assertThat(closed.toString()).isEqualTo("{\"type\":\"shell_close\",\"shell\":" + shell + "}");

        assertThat(endOf("shell")).isEqualTo("the remote shell ended");
        assertThat(recorded()).isEqualTo("size\necho 안녕\nsize\nask\n[숨김 입력]\nexit");
        assertThat(app.opens).containsExactly("work 127.0.0.1:" + server.port());
    }

    @Test
    void outputFasterThanTheLinkIsWaitedForAndTheLinkStays() throws Exception {
        int shell = open("shell_open").path("shell").asInt();
        shownUntil("$ ");
        type(shell, "flood\r");

        assertThat(shownUntil("flooded\r\n").length()).isGreaterThan(24 * 1024 * 1024);
        app.say(message("shell_close").put("shell", shell));
        assertThat(endOf("shell")).isEqualTo("the person closed it");
    }

    @Test
    void theFilesPaneListsAndChangesWhatIsThereUnderTheNamesAsTheyAre() throws Exception {
        Files.createDirectory(dir.resolve("sub"));
        Files.writeString(dir.resolve("a*b?.txt"), "star");
        Files.writeString(dir.resolve("aXb1.txt"), "other");
        JsonNode opened = open("sftp_open");
        assertThat(opened.path("home").asText()).isEqualTo(dir.toString());
        int sftp = opened.path("sftp").asInt();

        JsonNode list = op(sftp, req("list", dir));
        assertThat(list.path("entries").findValuesAsText("name")).containsExactly("sub", "a*b?.txt", "aXb1.txt");
        assertThat(list.path("entries").path(0).path("kind").asText()).isEqualTo("dir");
        assertThat(list.path("entries").path(1).path("size").asLong()).isEqualTo(4);
        assertThat(op(sftp, req("stat", dir.resolve("none"))).path("missing").asBoolean()).isTrue();
        ok(op(sftp, req("chmod", dir.resolve("a*b?.txt")).put("mode", 0600)));
        assertThat(op(sftp, req("stat", dir.resolve("a*b?.txt"))).path("entry").path("mode").asInt()).isEqualTo(0600);
        ok(op(sftp, req("rename", null).put("from", dir + "/a*b?.txt").put("to", dir + "/new*.txt")));
        assertThat(dir.resolve("new*.txt")).hasContent("star");
        ok(op(sftp, req("mkdir", dir.resolve("m*"))));
        assertThat(dir.resolve("m*")).isDirectory();
        ok(op(sftp, req("remove", dir.resolve("m*")).put("dir", true)));
        ok(op(sftp, req("remove", dir.resolve("new*.txt")).put("dir", false)));
        assertThat(dir.resolve("aXb1.txt")).as("only the one named is touched").exists();
        assertThat(op(sftp, req("remove", dir.resolve("gone")).put("dir", false)).path("error").asText()).startsWith(dir + "/gone: ");

        app.say(message("sftp_close").put("sftp", sftp));
        assertThat(next().path("type").asText()).isEqualTo("sftp_close");
        assertThat(op(sftp, req("list", dir)).path("error").asText()).isEqualTo("파일 창의 연결이 닫혔어요.");
        assertThat(endOf("files")).isEqualTo("the person closed it");
        assertThat(recorded()).contains("{\"tool\":\"sftp\",\"op\":\"chmod\",\"path\":\"" + dir + "/a*b?.txt\",\"mode\":\"0600\"}")
                .doesNotContain("aXb1.txt");
    }

    @Test
    void aRenameToANameAlreadyThereIsRefusedInWordsAndBothStay() throws Exception {
        Files.writeString(dir.resolve("draft.txt"), "draft");
        Files.writeString(dir.resolve("report.txt"), "report");
        Files.createSymbolicLink(dir.resolve("dangling"), dir.resolve("gone"));
        int sftp = open("sftp_open").path("sftp").asInt();

        for (String taken : List.of("report.txt", "dangling")) {
            JsonNode refused = op(sftp, req("rename", null).put("from", dir + "/draft.txt").put("to", dir + "/" + taken));
            assertThat(refused.path("ok").asBoolean()).as(taken).isFalse();
            assertThat(refused.path("error").asText()).startsWith(dir + "/" + taken).contains("이미 있어서");
        }

        assertThat(dir.resolve("draft.txt")).hasContent("draft");
        assertThat(dir.resolve("report.txt")).hasContent("report");
        assertThat(dir.resolve("dangling")).isSymbolicLink();
    }

    @Test
    void aFolderWhoseListingIsTooLargeForTheLinkIsRefusedInWordsAndTheLinkStays() throws Exception {
        for (int i = 0; i < 6000; i++) {
            Files.createFile(dir.resolve("a-file-with-a-rather-long-name-so-that-the-listing-is-large-" + "x".repeat(60) + i));
        }
        int sftp = open("sftp_open").path("sftp").asInt();

        assertThat(op(sftp, req("list", dir)).path("error").asText()).contains("6000개");
        ok(op(sftp, req("stat", dir)));
    }

    @Test
    void aFileGoesUpAndDownWholeAndIsTakenUpWhereItWasCutOnTheJumpRouteToo() throws Exception {
        jumpRoute(server.port());
        byte[] data = new byte[3_000_000];
        new Random(7).nextBytes(data);
        Path remote = dir.resolve("package.tar.gz");
        int cut = 6 * KeptFiles.CHUNK;

        int sftp = open("sftp_open").path("sftp").asInt();
        int handle = op(sftp, req("upload_begin", remote).put("size", data.length)).path("handle").asInt();
        pieces(sftp, handle, data, 0, cut);
        ok(op(sftp, req("list", dir)));
        app.dropConnections();
        JsonNode over = next();
        assertThat(over.path("type").asText()).as("the app is told the pane ended").isEqualTo("sftp_close");
        assertThat(endOf("files")).isEqualTo("the connection ended");

        sftp = open("sftp_open").path("sftp").asInt();
        int have = op(sftp, req("stat", remote)).path("entry").path("size").asInt();
        assertThat(have).isPositive().isLessThanOrEqualTo(cut);
        assertThat(op(sftp, req("upload_begin", remote).put("size", data.length).put("offset", have + 1)).path("ok").asBoolean())
                .as("a hole is refused").isFalse();
        assertThat(op(sftp, req("upload_begin", remote).put("size", have - 1).put("offset", 1)).path("ok").asBoolean())
                .as("a tail is refused").isFalse();
        int behind = have - 1000;
        handle = op(sftp, req("upload_begin", remote).put("size", data.length).put("offset", behind)).path("handle").asInt();
        assertThat(Files.size(remote)).as("nothing there is thrown away").isEqualTo(have);
        pieces(sftp, handle, data, behind, data.length);
        assertThat(op(sftp, req("upload_chunk", null).put("handle", handle).put("data", "AAAA")).path("error").asText())
                .contains("처음 말한 크기를 넘었어요");
        ok(op(sftp, req("upload_end", null).put("handle", handle)));
        assertThat(Files.readAllBytes(remote)).isEqualTo(data);

        JsonNode begun = op(sftp, req("download_begin", remote).put("offset", 1_000_000));
        assertThat(begun.path("size").asInt()).isEqualTo(data.length);
        int at = 1_000_000;
        for (JsonNode c = op(sftp, req("download_chunk", null).put("handle", begun.path("handle").asInt())); !c.path("eof").asBoolean();
                c = op(sftp, req("download_chunk", null).put("handle", begun.path("handle").asInt()))) {
            byte[] piece = Base64.getDecoder().decode(c.path("data").asText());
            assertThat(piece).isEqualTo(Arrays.copyOfRange(data, at, at + piece.length));
            at += piece.length;
        }
        assertThat(at).isEqualTo(data.length);

        handle = op(sftp, req("upload_begin", dir.resolve("other")).put("size", 100)).path("handle").asInt();
        assertThat(op(sftp, req("upload_end", null).put("handle", handle)).path("error").asText()).contains("달라요");
        assertThat(recorded()).contains("\"op\":\"upload\",\"path\":\"" + remote + "\",\"size\":3000000,\"offset\":" + behind + "}",
                "\"op\":\"upload_end\",\"path\":\"" + remote + "\",\"size\":3000000}",
                "\"op\":\"download\",\"path\":\"" + remote + "\",\"offset\":1000000}").doesNotContain("upload_chunk");
        assertThat(app.hostKeys).as("asked once, then pinned").hasSize(1);
    }

    @Test
    void aFileOverTheDeploymentsLimitIsRefusedBothWays() throws Exception {
        Files.write(dir.resolve("big"), new byte[4_000_001]);
        int sftp = open("sftp_open").path("sftp").asInt();

        assertThat(op(sftp, req("upload_begin", dir.resolve("up")).put("size", 4_000_001)).path("error").asText()).contains("4000000 bytes");
        assertThat(dir.resolve("up")).doesNotExist();
        assertThat(op(sftp, req("download_begin", dir.resolve("big"))).path("error").asText()).contains("4000000 bytes");
    }

    @Test
    void theAppsLinkEndingEndsItsSessions() throws Exception {
        open("shell_open");
        app.close();

        assertThat(endOf("shell")).isEqualTo(KeptWorkSpace.LINK_CLOSED);
    }
}
