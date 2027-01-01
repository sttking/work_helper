package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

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
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.StreamChunk;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.settings.AttachmentSettings;
import com.daquv.quviagent.settings.AttachmentSettings.Limit;
import com.daquv.quviagent.settings.ChatSurface;
import com.daquv.quviagent.settings.ChatSurfaceFloors;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — what a person attaches to a conversation is held to the limits the deployment sets and to none it does not:
 * a number of attachments in all, one file and the documents together each under their own size, an image outside the document
 * budget, any kind but the extensions the deployment refuses, and an image wherever the person's floor admits it, whatever the model takes. A refused file is named and nothing of it is kept; taking a chip down removes the file, so the count and the
 * total follow the chips. An app file brought from the app list is no attachment: it is held to the limit of what
 * the import reads, and neither the count nor the total. A zip is one attachment, whatever was unpacked from it.
 *
 * Rule: SBX-I11, CW-I21
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "quvi.agent.issuer.url=https://quring.example", "test.llm.model-type=vllm", "test.llm.model=test-model",
        "quvi.agent.attachments.max-files=20",
        "quvi.agent.attachments.max-file-bytes=5242880", "quvi.agent.attachments.max-total-bytes=20971520",
        "quvi.agent.attachments.max-media-bytes=12582912", "quvi.agent.attachments.min-free-bytes=0", "quvi.agent.attachments.blocked-extensions=exe, .BAT"})
class SessionAttachmentLimitsTest {

    @TestConfiguration
    static class Beans {
        @Bean
        @Primary
        IdentityVerifier testIdentityVerifier() {
            return TestPeople.verifier();
        }

        @Bean
        @Primary
        Supplier<LlmClient> testLlm() {
            LlmClient llm = new ImageTakingLlm();
            return () -> llm;
        }
    }

    // 그림을 받는다고 이미 알려진 모델 — 작성란이 그림을 내미는 조건 중 모델 쪽을 채운다.
    static final class ImageTakingLlm extends LlmClient {
        ImageTakingLlm() {
            super(LlmConfig.builder().url("http://127.0.0.1:1").modelName("test-model").modelType("vllm")
                    .temperature(0).maxTokens(1000).streamingDefault(false).build(), new LlmHttpTransport());
        }

        @Override
        public CompletableFuture<LlmResponse> callLLM(String nodeName, LlmRequest request, String generationId,
                                                      String workflowId) {
            return CompletableFuture.completedFuture(LlmResponse.ofText("ok", "raw"));
        }

        @Override
        public CompletableFuture<LlmResponse> callLLMStream(String nodeName, LlmRequest request,
                                                            Consumer<StreamChunk> onChunk, String generationId,
                                                            String workflowId) {
            return callLLM(nodeName, request, generationId, workflowId);
        }

        @Override
        public Optional<Integer> fetchContextWindow() {
            return Optional.empty();
        }

        @Override
        public boolean supportsImageInputWithoutWaiting() {
            return true;
        }
    }

    private static final String ADA = "Bearer https://idp.example/realm|ada";
    private static final int KB = 1024;
    private static final int FILE = 5 * KB * KB;
    private static final int FILES = 20;
    // 작업 공간의 파일 상한(10MB)보다 크다 — 동영상은 그 상한에 걸리지 않아야 한다.
    private static final int MEDIA = 12 * KB * KB;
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
    private JdbcTemplate jdbc;
    @Autowired
    private ChatSurfaceFloors floor;
    @Autowired
    private OrchestratorAdapters orchestrators;
    @Autowired
    private AttachmentSettings limitSettings;

    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void clean() {
        for (String table : List.of("quring_audit_log", "quring_text_store", "quring_node",
                "quring_event", "quring_session_member", "quring_generation",
                "quring_workflow", "quring_session", "quring_deployment_setting")) {
            jdbc.update("DELETE FROM " + table);
        }
        jdbc.update("DELETE FROM quvi_user WHERE user_id IN ('ada')");
        TestPermissions.account(jdbc, TestPeople.idOf(ADA));
    }

    @Test
    void aTextFileOverItsLimitIsRefusedByNameAndNothingOfItIsKept() throws Exception {
        String id = newSession();

        Reply fits = upload(id, "edge.csv", FILE);
        Reply over = upload(id, "over.csv", FILE + 1);

        assertThat(fits.status()).as(fits.text()).isEqualTo(200);
        assertThat(over.status()).isEqualTo(400);
        assertThat(over.json().path("message").asText()).contains("over.csv");
        assertThat(names(id)).containsExactly("edge.csv");
    }

    @Test
    void textFilesTogetherStopAtTheTotalAndTheFileThatCrossedItIsNamed() throws Exception {
        String id = newSession();
        List<String> kept = fillTextBudget(id);

        Reply crossing = upload(id, "crossing.csv", 1);

        assertThat(crossing.status()).isEqualTo(400);
        assertThat(crossing.json().path("message").asText()).contains("crossing.csv");
        assertThat(names(id)).containsExactlyInAnyOrderElementsOf(kept);
    }

    @Test
    void anImageIsHeldToTheLimitOfAFileAndDrawsNothingOnTheTextBudget() throws Exception {
        String id = newSession();
        fillTextBudget(id);

        assertThat(upload(id, "shot.png", FILE).status()).as("beside a full text budget").isEqualTo(200);
        Reply huge = upload(id, "huge.JPG", FILE + 1);

        assertThat(huge.status()).isEqualTo(400);
        assertThat(huge.json().path("message").asText()).contains("huge.JPG");
    }

    @Test
    void aVideoHasTheLimitTheDeploymentSetsAndDrawsNothingOnTheTextBudget() throws Exception {
        String id = newSession();
        fillTextBudget(id);

        Reply fits = upload(id, "clip.mov", MEDIA);
        Reply over = upload(id, "long.MP4", MEDIA + 1);
        Reply overUndeclared = send(uploading(id, "stream.mp4").POST(HttpRequest.BodyPublishers.ofInputStream(
                () -> new ByteArrayInputStream(new byte[MEDIA + 100 * KB]))));

        assertThat(fits.status()).as(fits.text()).isEqualTo(200);
        assertThat(fits.json().path("items").path(0).path("name").asText()).isEqualTo("clip.mov");
        for (Reply refused : List.of(over, overUndeclared)) {
            assertThat(refused.status()).as(refused.text()).isEqualTo(400);
            assertThat(refused.json().path("message").asText()).contains(String.valueOf(MEDIA));
        }
        assertThat(names(id)).contains("clip.mov").doesNotContain("long.MP4", "stream.mp4");
        try (Stream<Path> left = Files.list(ROOT.resolve(".incoming"))) {
            assertThat(left).as("nothing half received stays").isEmpty();
        }
    }

    @Test
    void overwritingAnAttachmentChangesItInPlaceAndIsNotCountedTwice() throws Exception {
        String id = newSession();
        fillTextBudget(id);

        Reply again = send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/sessions/" + id
                        + "/files?overwrite=true&name=t1.csv"))
                .header("Authorization", ADA).header("Content-Type", "application/octet-stream")
                .POST(HttpRequest.BodyPublishers.ofString("new")));

        assertThat(again.status()).as(again.text()).isEqualTo(200);
        assertThat(names(id)).contains("t1.csv").doesNotContain("t1 (2).csv");
        assertThat(get("/api/sessions/" + id + "/files/content?name=t1.csv").text()).isEqualTo("new");
    }

    @Test
    void theCapabilitiesSayTheLimitsTheServerHoldsTo() throws Exception {
        JsonNode limits = get("/api/capabilities").json().path("features").path("attachmentLimits");

        assertThat(limits.path("maxFiles").asInt()).isEqualTo(FILES);
        assertThat(limits.path("maxFileBytes").asLong()).isEqualTo(FILE);
        assertThat(limits.path("maxTotalBytes").asLong()).isEqualTo(20L * KB * KB);
        assertThat(limits.path("maxMediaBytes").asLong()).isEqualTo(MEDIA);
        assertThat(limits.path("blockedExtensions")).extracting(JsonNode::asText).containsExactly("bat", "exe");
    }

    @Test
    void aLimitSetToZeroDoesNotExistAndIsNotSaid() throws Exception {
        limitSettings.change("root", Map.of(Limit.MAX_FILES, 0L, Limit.MAX_FILE_BYTES, 0L, Limit.MAX_TOTAL_BYTES, 0L,
                Limit.MAX_MEDIA_BYTES, 0L), List.of());
        String id = newSession();

        for (int i = 1; i <= FILES + 1; i++) {
            assertThat(upload(id, "s" + i + ".csv", 10).status()).isEqualTo(200);
        }
        Reply large = upload(id, "large.csv", MEDIA);
        Reply photo = upload(id, "photo.png", FILE + 1);

        assertThat(large.status()).as(large.text()).isEqualTo(200);
        assertThat(photo.status()).as(photo.text()).isEqualTo(200);
        assertThat(photo.json().path("items").path(0).path("shownReduced").asBoolean())
                .as("the person is told the model sees a smaller copy").isTrue();
        assertThat(large.json().path("items").path(0).has("shownReduced")).isFalse();
        assertThat(get("/api/capabilities").json().path("features").path("attachmentLimits").size()).isZero();
    }

    @Test
    void aDiskShortOfTheSpaceKeptFreeRefusesNewFilesWithTheReasonAndKeepsNothing() throws Exception {
        String id = newSession();
        assertThat(upload(id, "before.csv", 10).status()).isEqualTo(200);
        limitSettings.change("root", Map.of(Limit.MIN_FREE_BYTES, Long.MAX_VALUE / 2), null);

        Reply declared = upload(id, "now.csv", 10);

        assertThat(declared.status()).as(declared.text()).isEqualTo(507);
        assertThat(declared.json().path("code").asText()).isEqualTo("file.noRoom");
        assertThat(names(id)).containsExactly("before.csv");
        assertThat(get("/api/capabilities").json().path("features").path("attachmentLimits").path("roomBytes").asLong(-1)).isZero();
    }

    @Test
    void imagesCountTowardTheAttachmentsOfTheConversation() throws Exception {
        String id = newSession();
        for (int i = 1; i <= FILES; i++) {
            assertThat(upload(id, "s" + i + ".webp", 1000).status()).isEqualTo(200);
        }

        Reply oneMore = upload(id, "more.webp", 1000);

        assertThat(oneMore.status()).isEqualTo(400);
        assertThat(names(id)).hasSize(FILES);
    }

    @Test
    void anyKindIsTakenButTheOnesTheDeploymentRefusesAndAnImageOnlyWhereTheFloorAdmitsIt() throws Exception {
        String id = newSession();

        assertThat(upload(id, "tool.exe", 10).status()).isEqualTo(400);
        assertThat(upload(id, "run.Bat", 10).status()).isEqualTo(400);
        assertThat(upload(id, "tool.exe ", 10).status()).as("judged by the name it would be kept under").isEqualTo(400);
        for (String name : new String[] {"notes.txt", "report.PDF", "clip.mp4", "board.excalidraw", "bundle.7z",
                "noextension", "exe"}) {
            assertThat(upload(newSession(), name, 10).status()).as(name).isEqualTo(200);
        }
        assertThat(names(id)).as("the refused ones left nothing").isEmpty();

        String other = newSession();
        assertThat(upload(other, "shot.png", 10).status()).isEqualTo(200);
        assertThat(get("/api/capabilities").json().path("features").path("imageInput").asBoolean()).isTrue();
        floor.change("root", ChatSurfaceFloors.NO_UNIVERSE, ChatSurface.IMAGE_ATTACHMENT, "NONE");
        Reply closed = upload(other, "shot2.png", 10);
        assertThat(closed.status()).isEqualTo(400);
        assertThat(closed.json().path("message").asText()).contains("shot2.png");
        assertThat(get("/api/capabilities").json().path("features").path("imageInput").asBoolean()).isFalse();
    }

    @Test
    void aZipIsOneAttachmentHoweverManyFilesItHolds_andTakingItDownTakesThemToo() throws Exception {
        String id = newSession();
        String[] inside = new String[(FILES + 5) * 2];
        for (int i = 0; i < inside.length; i += 2) {
            inside[i] = "data/f" + i + ".csv";
            inside[i + 1] = "a,b";
        }

        Reply placed = send(uploading(id, "bundle.zip").POST(HttpRequest.BodyPublishers.ofByteArray(zip(inside))));

        assertThat(placed.status()).as(placed.text()).isEqualTo(200);
        assertThat(placed.json().path("items").path(0).path("name").asText()).isEqualTo("bundle.zip");
        assertThat(get("/api/sessions/" + id + "/files/content?name=bundle%2Fdata%2Ff0.csv").text()).isEqualTo("a,b");
        JsonNode items = get("/api/sessions/" + id + "/files").json().path("items");
        assertThat(items).hasSize(FILES + 6);
        assertThat(items.findValuesAsText("attached")).as("the zip alone is a chip").containsExactly("true");
        assertThat(items.findValuesAsText("partlyUnpacked")).isEmpty();
        assertThat(upload(id, "more.csv", 10).status()).as("the count holds the zip once").isEqualTo(200);

        assertThat(post("/api/sessions/" + id + "/files/delete?name=bundle.zip").status()).isEqualTo(200);
        assertThat(names(id)).containsExactly("more.csv");
    }

    @Test
    void overwritingAZipLeavesOnlyWhatTheNewOneHolds_andOneThatDoesNotOpenLeavesTheOldAlone() throws Exception {
        String id = newSession();
        send(uploading(id, "bundle.zip").POST(HttpRequest.BodyPublishers.ofByteArray(zip("a.csv", "old", "gone.csv", "old"))));

        Reply broken = overwriteZip(id, "not a zip".getBytes(StandardCharsets.UTF_8));

        assertThat(broken.status()).isEqualTo(400);
        assertThat(broken.json().path("message").asText()).contains("bundle.zip");
        assertThat(names(id)).containsExactlyInAnyOrder("bundle.zip", "bundle/a.csv", "bundle/gone.csv");

        Reply again = overwriteZip(id, zip("a.csv", "new"));

        assertThat(again.status()).as(again.text()).isEqualTo(200);
        assertThat(names(id)).containsExactlyInAnyOrder("bundle.zip", "bundle/a.csv");
        assertThat(get("/api/sessions/" + id + "/files/content?name=bundle%2Fa.csv").text()).isEqualTo("new");
    }

    @Test
    void aZipWhoseFilesWereNotAllUnpackedIsMarkedSoThePersonIsTold() throws Exception {
        String id = newSession();

        Reply placed = send(uploading(id, "bundle.zip").POST(HttpRequest.BodyPublishers.ofByteArray(
                zip("ok.csv", "a", "../out.csv", "b"))));

        assertThat(placed.json().path("items").path(0).path("partlyUnpacked").asBoolean()).as(placed.text()).isTrue();
        assertThat(names(id)).containsExactlyInAnyOrder("bundle.zip", "bundle/ok.csv");
    }

    // An uploaded page is anybody's code: neither address it is read at may let it run in the screen's own origin.
    @Test
    void anUploadedPageAndOneFromAZipOpenOnlyAsADownloadOrInASandbox() throws Exception {
        String id = newSession();
        assertThat(upload(id, "page.html", 10).status()).isEqualTo(200);
        send(uploading(id, "site.zip").POST(HttpRequest.BodyPublishers.ofByteArray(zip("index.html", "<p>x</p>"))));

        for (String name : List.of("page.html", "site%2Findex.html")) {
            HttpResponse<String> file = raw("/api/sessions/" + id + "/files/content?name=" + name);

            assertThat(file.statusCode()).as(name).isEqualTo(200);
            assertThat(file.headers().firstValue("Content-Disposition").orElse("")).startsWith("attachment");
            assertThat(file.headers().firstValue("Content-Type").orElse("")).doesNotContain("html");
            assertThat(file.headers().firstValue("X-Content-Type-Options")).contains("nosniff");
            Reply frame = send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/sessions/" + id
                            + "/canvas-frames")).header("Authorization", ADA).header("Content-Type", "text/html;charset=UTF-8")
                    .POST(HttpRequest.BodyPublishers.ofString(file.body())));
            HttpResponse<String> page = raw(frame.json().path("path").asText());
            assertThat(page.statusCode()).as(name).isEqualTo(200);
            assertThat(page.headers().firstValue("Content-Security-Policy").orElse(""))
                    .startsWith("sandbox allow-scripts;").contains("connect-src 'none'").doesNotContain("allow-same-origin");
        }
    }

    // incident 2026-12-25 — an image pasted into a Claude Code or Codex conversation was refused as an unsupported format (#12407).
    @Test
    void claudeCodeAndCodexTakeImagesExactlyWhereTheFloorAdmitsThem() {
        String ada = TestPeople.idOf(ADA);
        for (String orchestrator : new String[] {"claude", "codex"}) {
            assertThat(orchestrators.find(orchestrator).orElseThrow().takesImages(ada, null)).as(orchestrator).isTrue();
        }

        floor.change("root", ChatSurfaceFloors.NO_UNIVERSE, ChatSurface.IMAGE_ATTACHMENT, "NONE");

        for (String orchestrator : new String[] {"claude", "codex"}) {
            assertThat(orchestrators.find(orchestrator).orElseThrow().takesImages(ada, null)).as(orchestrator).isFalse();
        }
    }

    @Test
    void takingAChipDownRemovesTheFileSoTheCountAndTheTotalFollowTheChips() throws Exception {
        String id = newSession();
        List<String> all = new ArrayList<>();
        for (int i = 1; i <= FILES; i++) {
            assertThat(upload(id, "f" + i + ".csv", 10 * KB).status()).isEqualTo(200);
            all.add("f" + i + ".csv");
        }
        assertThat(upload(id, "extra.csv", 10 * KB).status()).isEqualTo(400);

        Reply removed = post("/api/sessions/" + id + "/files/delete?name=f3.csv");

        all.remove("f3.csv");
        assertThat(removed.status()).as(removed.text()).isEqualTo(200);
        assertThat(names(id)).containsExactlyInAnyOrderElementsOf(all);
        assertThat(get("/api/sessions/" + id + "/files").json().path("items").findValuesAsText("attached"))
                .as("an uploaded file is marked as an attachment so a reopened conversation can stand its chips")
                .containsOnly("true");
        assertThat(upload(id, "extra.csv", 10 * KB).status()).isEqualTo(200);
        assertThat(post("/api/sessions/" + id + "/files/delete?name=outputs%2Fx.csv").status())
                .as("only an uploaded file is taken down this way").isEqualTo(400);
    }

    @Test
    void anAppFileFromTheAppListIsNotAnAttachmentSoItPassesTheTextLimitAndLeavesTheBudgetAlone() throws Exception {
        String id = newSession();

        Reply big = uploadApp(id, "report.json", FILE + 1);

        assertThat(big.status()).as(big.text()).isEqualTo(200);
        assertThat(big.json().path("items").findValuesAsText("name")).containsExactly("outputs/report.json");
        assertThat(big.json().path("items").findValuesAsText("attached")).as("not a chip").isEmpty();
        assertThat(upload(id, "report.json", FILE + 1).status()).as("as an attachment it is still over the file limit")
                .isEqualTo(400);
        assertThat(fillTextBudget(id)).as("the total counts attachments only").isNotEmpty();
    }

    @Test
    void anAppFileMustBeJsonAndStopsAtTheFileLimitOfTheWorkspace() throws Exception {
        String id = newSession();

        Reply notJson = uploadApp(id, "report.csv", 10);
        Reply tooBig = uploadApp(id, "huge.json", 10 * KB * KB + 1);

        assertThat(notJson.status()).isEqualTo(400);
        assertThat(notJson.json().path("message").asText()).contains("report.csv");
        assertThat(tooBig.status()).isEqualTo(400);
        assertThat(tooBig.json().path("message").asText()).contains("huge.json");
        assertThat(get("/api/sessions/" + id + "/files").json().path("items")).isEmpty();
    }

    // ===== 도우미 =====

    private static Path tempRoot() {
        try {
            return Files.createTempDirectory("session-attachment-limits");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private String newSession() throws Exception {
        Reply created = send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/sessions"))
                .header("Authorization", ADA).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"clientRequestId\":\"r-" + System.nanoTime() + "\"}")));
        assertThat(created.status()).as(created.text()).isEqualTo(200);
        return created.json().path("id").asText();
    }

    // Text attachments up to exactly the total, each at most the file limit: every one is taken, the budget is then full.
    private List<String> fillTextBudget(String id) throws Exception {
        List<String> kept = new ArrayList<>();
        long left = 20L * KB * KB;
        for (int i = 1; left > 0; i++) {
            int size = (int) Math.min(left, FILE);
            Reply r = upload(id, "t" + i + ".csv", size);
            assertThat(r.status()).as(r.text()).isEqualTo(200);
            kept.add("t" + i + ".csv");
            left -= size;
        }
        return kept;
    }

    private List<String> names(String id) throws Exception {
        return get("/api/sessions/" + id + "/files").json().path("items").findValuesAsText("name");
    }

    private record Reply(int status, String text) {
        JsonNode json() throws IOException {
            return JsonMappers.DEFAULT.readTree(text);
        }
    }

    private Reply upload(String id, String name, int size) throws Exception {
        byte[] body = new byte[size];
        Arrays.fill(body, (byte) 'x');
        return send(uploading(id, name).POST(HttpRequest.BodyPublishers.ofByteArray(body)));
    }

    private Reply overwriteZip(String id, byte[] body) throws Exception {
        return send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/sessions/" + id
                        + "/files?overwrite=true&name=bundle.zip"))
                .header("Authorization", ADA).header("Content-Type", "application/octet-stream")
                .POST(HttpRequest.BodyPublishers.ofByteArray(body)));
    }

    private HttpResponse<String> raw(String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Authorization", ADA).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private static byte[] zip(String... namesAndTexts) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (int i = 0; i < namesAndTexts.length; i += 2) {
                zip.putNextEntry(new ZipEntry(namesAndTexts[i]));
                zip.write(namesAndTexts[i + 1].getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    private HttpRequest.Builder uploading(String id, String name) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/sessions/" + id
                        + "/files?name=" + URLEncoder.encode(name, StandardCharsets.UTF_8)))
                .header("Authorization", ADA).header("Content-Type", "application/octet-stream");
    }

    private Reply uploadApp(String id, String name, int size) throws Exception {
        byte[] body = new byte[size];
        Arrays.fill(body, (byte) ' ');
        return send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/sessions/" + id
                        + "/files/app?name=" + URLEncoder.encode(name, StandardCharsets.UTF_8)))
                .header("Authorization", ADA).header("Content-Type", "application/octet-stream")
                .POST(HttpRequest.BodyPublishers.ofByteArray(body)));
    }

    private Reply post(String path) throws Exception {
        return send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).header("Authorization", ADA)
                .POST(HttpRequest.BodyPublishers.noBody()));
    }

    private Reply get(String path) throws Exception {
        return send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).header("Authorization", ADA)
                .GET());
    }

    private Reply send(HttpRequest.Builder request) throws Exception {
        HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        return new Reply(response.statusCode(), response.body());
    }
}
