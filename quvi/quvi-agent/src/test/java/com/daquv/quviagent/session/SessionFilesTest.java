package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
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

import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.llm.LlmClient;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.runtime.tool.BashTool;
import com.daquv.quviagent.runtime.tool.WriteFileTool;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — a session's workspace belongs to the person who made it: only that person uploads, lists and downloads its
 * files, and only that person's turns are offered the file tools. Another participant gets a refusal and their turns run
 * without the tools; a person outside the session is told there is no such session.
 *
 * Rule: SBX-I8, QAP-I15
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "quvi.agent.issuer.url=https://quring.example", "quvi.agent.attachments.max-files=20",
        "test.llm.model-type=vllm", "test.llm.model=test-model"})
class SessionFilesTest {

    @TestConfiguration
    static class Beans {
        @Bean
        @Primary
        IdentityVerifier testIdentityVerifier() {
            return TestPeople.verifier();
        }

        @Bean
        SessionWithoutQuviDataTest.AnsweringLlm answeringLlm() {
            return new SessionWithoutQuviDataTest.AnsweringLlm();
        }

        @Bean
        @Primary
        Supplier<LlmClient> testLlm(SessionWithoutQuviDataTest.AnsweringLlm llm) {
            return () -> llm;
        }
    }

    private static final String ADA = "Bearer https://idp.example/realm|ada";
    private static final String BOB = "Bearer https://idp.example/realm|bob";
    private static final String CY = "Bearer https://idp.example/realm|cy";
    private static final Path ROOT = tempRoot();

    @DynamicPropertySource
    static void workspace(DynamicPropertyRegistry registry) {
        registry.add("quvi.agent.workspace.dir", ROOT::toString);
    }

    @AfterAll
    static void removeRoot() throws IOException {
        try (Stream<Path> all = Files.walk(ROOT)) {
            for (Path p : all.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }

    @LocalServerPort
    private int port;
    @Autowired
    private SessionWithoutQuviDataTest.AnsweringLlm llm;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private SessionWorkspaceService workspace;

    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void clean() {
        for (String table : List.of("quring_audit_log", "quring_text_store", "quring_node",
                "quring_event", "quring_session_member", "quring_generation",
                "quring_workflow", "quring_session")) {
            jdbc.update("DELETE FROM " + table);
        }
        jdbc.update("DELETE FROM quvi_user WHERE user_id IN ('ada', 'bob')");
        TestPermissions.account(jdbc, TestPeople.idOf(ADA));
        TestPermissions.account(jdbc, TestPeople.idOf(BOB));
        llm.offered.clear();
    }

    @Test
    void theOwnerUploadsListsAndDownloadsAndTheCapabilitiesSaySo() throws Exception {
        String id = newSession();

        Reply put = upload(id, ADA, "sales.csv", "region,sales\neast,10\n");
        assertThat(put.status()).as(put.text()).isEqualTo(200);
        assertThat(put.json().path("items").get(0).path("name").asText()).isEqualTo("sales.csv");

        assertThat(get("/api/sessions/" + id + "/files", ADA).json().path("items").findValuesAsText("name"))
                .containsExactly("sales.csv");
        Reply content = get(content(id, "sales.csv"), ADA);
        assertThat(content.status()).isEqualTo(200);
        assertThat(content.text()).isEqualTo("region,sales\neast,10\n");

        JsonNode features = get("/api/capabilities", ADA).json().path("features");
        assertThat(features.path("attachments").asBoolean()).isTrue();
        assertThat(features.path("shell").asText()).isEqualTo("interpreter");
    }

    @Test
    void aFileWithATakenNameStandsBesideTheFirstUnlessOverwritingWasAsked() throws Exception {
        String id = newSession();
        upload(id, ADA, "drawing.json", "one");

        Reply beside = upload(id, ADA, "drawing.json", "two");
        assertThat(beside.json().path("items").get(0).path("name").asText()).isEqualTo("drawing (2).json");
        assertThat(get(content(id, "drawing.json"), ADA).text()).isEqualTo("one");

        Reply over = overwrite(id, ADA, "drawing.json", "three");
        assertThat(over.status()).as(over.text()).isEqualTo(200);
        assertThat(over.json().path("items").get(0).path("name").asText()).isEqualTo("drawing.json");
        assertThat(over.json().path("items").get(0).path("attached").asBoolean()).isTrue();
        assertThat(get(content(id, "drawing.json"), ADA).text()).isEqualTo("three");
        assertThat(get("/api/sessions/" + id + "/files", ADA).json().path("items").findValuesAsText("name"))
                .containsExactlyInAnyOrder("drawing.json", "drawing (2).json");

        assertThat(overwrite(id, ADA, "fresh.json", "new").json().path("items").get(0).path("name").asText())
                .isEqualTo("fresh.json");

        // Full at the count the deployment set: a new file is refused, and one that replaces a file is not, since the count stays as it was.
        for (int i = 3; i < 20; i++) {
            assertThat(upload(id, ADA, "f" + i + ".txt", "x").status()).isEqualTo(200);
        }
        assertThat(upload(id, ADA, "one-more.txt", "x").status()).isEqualTo(400);
        assertThat(overwrite(id, ADA, "drawing.json", "four").status()).isEqualTo(200);
        addBob(id);
        assertThat(overwrite(id, BOB, "drawing.json", "his").status()).isEqualTo(403);
        assertThat(get(content(id, "drawing.json"), ADA).text()).isEqualTo("four");
    }

    // What a person changed by hand is saved over the version they opened, and over no other; the file they attached is never written over.
    @Test
    void aFileChangedByHandIsSavedUnlessItChangedMeanwhile() throws Exception {
        String id = newSession();
        upload(id, ADA, "board.json", "one");

        HttpResponse<String> first = saveEdited(id, ADA, "board.json", version(id, ADA, "board.json"), "two");
        assertThat(first.statusCode()).as(first.body()).isEqualTo(200);
        String saved = JsonMappers.DEFAULT.readTree(first.body()).path("items").get(0).path("name").asText();
        assertThat(saved).isEqualTo("outputs/board.json");
        assertThat(get(content(id, "board.json"), ADA).text()).isEqualTo("one");

        String read = first.headers().firstValue(VERSION).orElseThrow();
        assertThat(read).isEqualTo(version(id, ADA, saved));
        HttpResponse<String> second = saveEdited(id, ADA, saved, read, "three, longer");
        assertThat(second.statusCode()).isEqualTo(200);
        HttpResponse<String> late = saveEdited(id, ADA, saved, read, "from what was read first");
        assertThat(late.statusCode()).isEqualTo(409);
        assertThat(JsonMappers.DEFAULT.readTree(late.body()).path("code").asText()).isEqualTo("file.changed");
        assertThat(get(content(id, saved), ADA).text()).isEqualTo("three, longer");

        addBob(id);
        assertThat(saveEdited(id, BOB, saved, second.headers().firstValue(VERSION).orElseThrow(), "his").statusCode()).isEqualTo(403);
        assertThat(saveEdited(id, ADA, "never attached.json", "", "x").statusCode()).isEqualTo(400);
    }

    @Test
    void anotherParticipantNeitherReadsNorDownloadsNorUploads() throws Exception {
        String id = newSession();
        upload(id, ADA, "sales.csv", "region,sales\n");
        addBob(id);

        for (Reply refused : List.of(get("/api/sessions/" + id + "/files", BOB), get(content(id, "sales.csv"), BOB), get(preview(id, "sales.csv"), BOB),
                upload(id, BOB, "mine.csv", "a\n"))) {
            assertThat(refused.status()).as(refused.text()).isEqualTo(403);
            assertThat(refused.json().path("code").asText()).isEqualTo("auth.forbidden");
        }
        assertThat(get("/api/sessions/" + id + "/files", ADA).json().path("items").findValuesAsText("name"))
                .containsExactly("sales.csv");
    }

    @Test
    void aPersonOutsideTheSessionIsToldThereIsNoSuchSession() throws Exception {
        String id = newSession();
        upload(id, ADA, "sales.csv", "region,sales\n");

        for (Reply refused : List.of(get("/api/sessions/" + id + "/files", CY), get(content(id, "sales.csv"), CY), get(preview(id, "sales.csv"), CY),
                upload(id, CY, "mine.csv", "a\n"))) {
            assertThat(refused.status()).as(refused.text()).isEqualTo(404);
            assertThat(refused.json().path("code").asText()).isEqualTo("session.notFound");
        }
    }

    @Test
    void aDocumentIsReadForThePreviewWithoutADownloadAndOneThatCannotBeSaysWhy() throws Exception {
        String id = newSession();
        upload(id, ADA, "a.pdf", "%PDF-1.7 pages");
        upload(id, ADA, "b.docx", "not a document");

        Reply shown = get(preview(id, "a.pdf"), ADA);
        assertThat(shown.status()).as(shown.text()).isEqualTo(200);
        assertThat(shown.text()).isEqualTo("%PDF-1.7 pages");
        Reply broken = get(preview(id, "b.docx"), ADA);
        assertThat(broken.status()).isEqualTo(422);
        assertThat(broken.json().path("code").asText()).isEqualTo("preview.broken");
        assertThat(get(preview(id, "../../etc/passwd"), ADA).status()).isEqualTo(404);
    }

    @Test
    void aNameThatLeavesTheWorkspaceIsNoFile() throws Exception {
        String id = newSession();

        Reply escaped = get(content(id, "../../etc/passwd"), ADA);

        assertThat(escaped.status()).isEqualTo(404);
        assertThat(escaped.json().path("code").asText()).isEqualTo("file.notFound");
    }

    @Test
    void onlyTheOwnersTurnIsOfferedTheFileTools() throws Exception {
        String id = newSession();
        post("/api/sessions/" + id + "/messages", ADA, "{\"text\":\"hello\"}");
        finished(id, 1);
        assertThat(llm.offered.get(0)).contains(BashTool.NAME, WriteFileTool.NAME);

        addBob(id);
        llm.offered.clear();
        Reply said = post("/api/sessions/" + id + "/messages", BOB, "{\"text\":\"@default hello\"}");
        assertThat(said.status()).as(said.text()).isEqualTo(200);
        finished(id, 2);
        assertThat(llm.offered).isNotEmpty();
        assertThat(llm.offered).allSatisfy(names -> assertThat(names).doesNotContain(BashTool.NAME,
                WriteFileTool.NAME));
    }

    @Test
    void theOwnerReadsACanvasPageWithItsFolderFilesMergedAndAnotherParticipantDoesNot() throws Exception {
        String id = newSession();
        String ada = TestPeople.idOf(ADA);
        workspace.write(ada, id, "page/index.html", ("<html><head><link rel=\"stylesheet\" href=\"style.css\">"
                + "<script src=\"app.js\"></script></head><body>hi</body></html>").getBytes(StandardCharsets.UTF_8));
        workspace.write(ada, id, "page/style.css", "body{color:red}".getBytes(StandardCharsets.UTF_8));
        workspace.write(ada, id, "page/app.js", "document.title='x'".getBytes(StandardCharsets.UTF_8));

        HttpResponse<String> page = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port
                + "/api/sessions/" + id + "/canvas?name=" + URLEncoder.encode("outputs/page/index.html",
                StandardCharsets.UTF_8))).header("Authorization", ADA).GET().build(), HttpResponse.BodyHandlers.ofString());

        assertThat(page.statusCode()).as(page.body()).isEqualTo(200);
        assertThat(page.headers().firstValue("Content-Type").orElse("")).startsWith("text/html");
        assertThat(page.headers().firstValue("Content-Security-Policy").orElse("")).contains("sandbox allow-scripts")
                .contains("default-src 'none'");
        assertThat(page.body()).contains("<style>body{color:red}</style>")
                .contains("<script>document.title='x'</script>").doesNotContain("href=\"style.css\"");
        assertThat(get(canvas(id, "page/missing.html"), ADA).status()).isEqualTo(404);

        addBob(id);
        Reply refused = get(canvas(id, "page/index.html"), BOB);
        assertThat(refused.status()).as(refused.text()).isEqualTo(403);
        assertThat(refused.json().path("code").asText()).isEqualTo("auth.forbidden");
    }

    @Test
    void theOwnerHandsAPageToTheFrameAndTheAddressOpensItOnceWithoutSignIn() throws Exception {
        String id = newSession();
        String page = "<html><head></head><body><script>run()</script></body></html>";

        assertThat(postHtml("/api/sessions/" + id + "/canvas-frames", null, page).status()).isEqualTo(401);
        addBob(id);
        Reply refused = postHtml("/api/sessions/" + id + "/canvas-frames", BOB, page);
        assertThat(refused.status()).as(refused.text()).isEqualTo(403);
        assertThat(refused.json().path("code").asText()).isEqualTo("auth.forbidden");

        Reply handed = postHtml("/api/sessions/" + id + "/canvas-frames", ADA, page);
        assertThat(handed.status()).as(handed.text()).isEqualTo(200);
        String path = handed.json().path("path").asText();
        assertThat(path).startsWith("/api/canvas-frames/");

        HttpResponse<String> opened = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .GET().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(opened.statusCode()).isEqualTo(200);
        assertThat(opened.body()).isEqualTo(page);
        assertThat(opened.headers().firstValue("Content-Type").orElse("")).startsWith("text/html");
        assertThat(opened.headers().firstValue("Content-Security-Policy").orElse("")).contains("sandbox allow-scripts")
                .contains("default-src 'none'").contains("connect-src 'none'").contains("frame-ancestors 'self'")
                .doesNotContain("allow-same-origin");
        assertThat(get(path, ADA).status()).isEqualTo(404);
    }

    @Test
    void theOwnerSavesTheOpenDraftAsAnAppWithoutACardAndAnotherParticipantOrABadDraftIsRefused() throws Exception {
        jdbc.update("DELETE FROM quring_app_share_target");
        jdbc.update("DELETE FROM quring_app");
        String id = newSession();
        String ada = TestPeople.idOf(ADA);
        com.daquv.quviagent.group.GroupRows.reach(jdbc, ada, 1L);
        workspace.write(ada, id, "page/dash.html", "<h1>Sales</h1><script src=\"app.js\"></script>"
                .getBytes(StandardCharsets.UTF_8));
        workspace.write(ada, id, "page/app.js", "console.log(1)".getBytes(StandardCharsets.UTF_8));
        String path = "/api/sessions/" + id + "/canvas/app";
        String body = "{\"page\":\"outputs/page/dash.html\",\"id\":\"sales-board\",\"name\":\"Sales board\"}";

        assertThat(post(path, "Bearer nobody", body).status()).isEqualTo(401);
        addBob(id);
        Reply refused = post(path, BOB, body);
        assertThat(refused.status()).as(refused.text()).isEqualTo(403);
        assertThat(refused.json().path("code").asText()).isEqualTo("auth.forbidden");

        Reply saved = post(path, ADA, body);
        assertThat(saved.status()).as(saved.text()).isEqualTo(200);
        assertThat(saved.json().path("address").asText()).isEqualTo("/app/sales-board");
        assertThat(saved.json().path("created").asBoolean()).isTrue();
        assertThat(saved.json().path("visibility").asText()).isEqualTo("PERSONAL");
        assertThat(jdbc.queryForObject("SELECT owner_user_id FROM quring_app WHERE app_id = 'sales-board'",
                String.class)).isEqualTo(ada);
        assertThat(post(path, ADA, body).json().path("created").asBoolean()).isFalse();

        workspace.write(ada, id, "page/dash.html", "<img src=\"https://cdn.example/a.png\">"
                .getBytes(StandardCharsets.UTF_8));
        Reply outside = post(path, ADA, body);
        assertThat(outside.status()).isEqualTo(400);
        assertThat(outside.json().path("code").asText()).isEqualTo("app.invalidValue");
        assertThat(outside.json().path("message").asText()).contains("cdn.example");

        workspace.write(ada, id, "page/dash.html", "<p>x</p>".getBytes(StandardCharsets.UTF_8));
        Reply taken = post(path, ADA, body.replace("sales-board", "SALES-BOARD"));
        assertThat(taken.status()).isEqualTo(409);
        assertThat(taken.json().path("code").asText()).isEqualTo("app.conflict");
        assertThat(post(path, ADA, body.replace("outputs/page/dash.html", "outputs/page/none.html")).status())
                .isEqualTo(404);
    }

    // ===== 도우미 =====

    private static Path tempRoot() {
        try {
            return Files.createTempDirectory("session-files");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private String newSession() throws Exception {
        Reply created = post("/api/sessions", ADA, "{\"clientRequestId\":\"r-" + System.nanoTime() + "\"}");
        assertThat(created.status()).as(created.text()).isEqualTo(200);
        return created.json().path("id").asText();
    }

    private void addBob(String id) throws Exception {
        Reply added = post("/api/sessions/" + id + "/members", ADA,
                "{\"kind\":\"person\",\"personId\":\"" + TestPeople.idOf(BOB) + "\",\"name\":\"Bob\"}");
        assertThat(added.status()).as(added.text()).isEqualTo(200);
    }

    private void finished(String id, int count) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            Integer done = jdbc.queryForObject("SELECT COUNT(*) FROM quring_workflow WHERE session_id = ?"
                    + " AND workflow_type = 'AGENT' AND workflow_status <> 'running'", Integer.class, id);
            if (done != null && done >= count) {
                return;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("the turn did not finish");
    }

    private static String canvas(String id, String name) {
        return "/api/sessions/" + id + "/canvas?name=" + URLEncoder.encode(name, StandardCharsets.UTF_8);
    }

    private static String content(String id, String name) {
        return "/api/sessions/" + id + "/files/content?name=" + URLEncoder.encode(name, StandardCharsets.UTF_8);
    }

    private static String preview(String id, String name) {
        return content(id, name).replace("/content?", "/preview?");
    }

    private record Reply(int status, String text) {
        JsonNode json() throws IOException {
            return JsonMappers.DEFAULT.readTree(text);
        }
    }

    private Reply overwrite(String id, String auth, String name, String body) throws Exception {
        return upload(id, auth, name, "&overwrite=true", body);
    }

    private Reply upload(String id, String auth, String name, String body) throws Exception {
        return upload(id, auth, name, "", body);
    }

    private Reply upload(String id, String auth, String name, String query, String body) throws Exception {
        return send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/sessions/" + id
                        + "/files?name=" + URLEncoder.encode(name, StandardCharsets.UTF_8) + query))
                .header("Authorization", auth).header("Content-Type", "application/octet-stream")
                .POST(HttpRequest.BodyPublishers.ofString(body)));
    }

    private static final String VERSION = "X-Quring-File-Version";

    private String version(String id, String auth, String name) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + content(id, name))).header("Authorization", auth)
                .GET().build(), HttpResponse.BodyHandlers.ofString()).headers().firstValue(VERSION).orElseThrow();
    }

    private HttpResponse<String> saveEdited(String id, String auth, String name, String version, String body) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/sessions/" + id + "/files/edited?name="
                        + URLEncoder.encode(name, StandardCharsets.UTF_8) + "&version=" + version))
                .header("Authorization", auth).header("Content-Type", "application/octet-stream")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private Reply postHtml(String path, String auth, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Content-Type", "text/html;charset=UTF-8").POST(HttpRequest.BodyPublishers.ofString(body));
        if (auth != null) {
            request.header("Authorization", auth);
        }
        return send(request);
    }

    private Reply get(String path, String auth) throws Exception {
        return send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).header("Authorization", auth)
                .GET());
    }

    private Reply post(String path, String auth, String body) throws Exception {
        return send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).header("Authorization", auth)
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)));
    }

    private Reply send(HttpRequest.Builder request) throws Exception {
        HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        return new Reply(response.statusCode(), response.body());
    }
}
