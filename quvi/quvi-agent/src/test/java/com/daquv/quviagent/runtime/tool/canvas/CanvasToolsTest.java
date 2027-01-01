package com.daquv.quviagent.runtime.tool.canvas;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.workspace.CanvasElementIds;
import com.daquv.quviagent.workspace.CanvasPages;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.Workspace;

/**
 * invariant — OpenInCanvas 는 파일을 바꾸지 않고 진입 파일이 든 폴더(옆 폴더는 빼고)를 합친 페이지를 화면에 보내고, 탭이 섰는지는 화면이 말한 대로만 말한다.
 * LoadFromCanvas 는 사람이 앞에 둔 탭의 파일을 복사 없이 알려 주고, 진입 파일에는 화면에 줄 때와 같은 {@code data-qid} 표식을 한
 * 번만 붙여 그 파일을 {@code changed} 로 알린다. 빈 Canvas 와 사라진 페이지는 거절한다.
 *
 * Rule: CW-I26, CW-I29
 */
class CanvasToolsTest {

    private static final String USER = "u1";
    private static final String SESSION = "s1";

    @TempDir
    Path root;

    private SessionWorkspaceService workspace;
    private FakeScreen screen;
    private String front;
    private OpenInCanvasTool opener;

    @BeforeEach
    void setUp() {
        workspace = SessionWorkspaceService.at(root, 1024 * 1024, 7);
        screen = new FakeScreen();
        front = null;
        // 사람이 앞에 둔 탭을 말하는 화면 — 열린 탭은 연 차례대로 서 있다.
        screen.reply = look -> {
            List<Map<String, Object>> tabs = new ArrayList<>();
            screen.opened().forEach(name -> tabs.add(Map.of("name", name, "shown", name.equals(front))));
            try {
                return JsonMappers.DEFAULT.writeValueAsString(Map.of("ok", true, "shape", Map.of("open", true, "tabs", tabs)));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        };
        opener = new OpenInCanvasTool(workspace, USER, SESSION, 200);
    }

    private void write(String name, String body) throws Exception {
        workspace.write(USER, SESSION, name, body.getBytes(StandardCharsets.UTF_8));
    }

    private String open(String name) {
        String result = opener.execute(screen.control, "o", OpenInCanvasTool.NAME, Map.of("name", name));
        front = screen.opened().isEmpty() ? null : screen.opened().get(screen.opened().size() - 1);
        return result;
    }

    private String load() {
        return load(Map.of());
    }

    private String load(Map<String, Object> args) {
        return new LoadFromCanvasTool(workspace, USER, SESSION, 5_000).execute(screen.control, "l", LoadFromCanvasTool.NAME, args);
    }

    private String served(String name) throws Exception {
        return CanvasPages.merged(workspace, USER, SESSION, name).orElseThrow().html();
    }

    private String read(String name) throws Exception {
        return Files.readString(workspace.resolveOutput(USER, SESSION, name).orElseThrow(), StandardCharsets.UTF_8);
    }

    private List<Entry.Canvas> sent() {
        return screen.events.stream().filter(e -> e instanceof OrchestratorEvent.EntryCompleted c && c.entry() instanceof Entry.Canvas)
                .map(e -> (Entry.Canvas) ((OrchestratorEvent.EntryCompleted) e).entry()).toList();
    }

    @Test
    void aFolderedEntryBecomesOnePageWithItsScriptsAndStylesMerged() throws Exception {
        write("site/index.html", "<html><head><title>월별 매출</title><link rel=\"stylesheet\" href=\"style.css\"></head>"
                + "<body><script src=\"./app.js\"></script></body></html>");
        write("site/style.css", "a{color:red}");
        write("site/app.js", "console.log('hi')");
        write("other/index.html", "<html></html>");

        String result = open("site/index.html");

        assertThat(result).contains("\"success\":true").contains("\"sent\":true").contains("\"fileCount\":3");
        assertThat(sent()).singleElement().satisfies(c -> assertThat(c.name()).isEqualTo("outputs/site/index.html"));
        assertThat(served("site/index.html")).contains("<style>a{color:red}</style>").contains("<script>console.log('hi')</script>")
                .doesNotContain("href=\"style.css\"").doesNotContain("src=\"./app.js\"");
    }

    @Test
    void aNestedEntryTakesOnlyItsOwnFolder_notASiblingVersionFolder() throws Exception {
        write("dash/v2/index.html", "<html><head><title>v2</title></head><body>둘째</body></html>");
        write("dash/v2/styles.css", "p{color:blue}");
        write("dash/v1/index.html", "<html><head><title>v1</title></head><body>첫째</body></html>");
        write("dash/v1/styles.css", "p{color:red}");
        write("dash/v1/script.js", "one()");

        assertThat(open("dash/v2/index.html")).contains("\"fileCount\":2");

        assertThat(served("dash/v2/index.html")).contains("둘째").doesNotContain("첫째");
        assertThat(load()).contains("outputs/dash/v2/styles.css").doesNotContain("dash/v1");
    }

    @Test
    void aTopLevelEntryOpensOnlyItself_notTheWholeOutputsFolder() throws Exception {
        write("report.html", "<html><body>하나</body></html>");
        write("other.csv", "a,b");

        assertThat(open("report.html")).contains("\"fileCount\":1");
        assertThat(served("report.html")).contains("하나");
        assertThat(load()).contains("outputs/report.html").doesNotContain("other.csv");
    }

    @Test
    void anEarlierVersionOpens_aPageByItself_andAnyOtherFileAsItIs() throws Exception {
        write("site/index.html", "<html><body>new</body></html>");
        write("site/earlier versions/index (1).html", "<html><body>old</body></html>");
        write("site/earlier versions/style (1).css", "p{}");
        write("site/earlier versions/plan (1).docx", "PK");

        assertThat(CanvasPages.files(workspace, USER, SESSION, "site/index.html")).extracting(Workspace.Entry::name)
                .containsExactly("outputs/site/index.html");
        assertThat(served("site/earlier versions/index (1).html")).contains("old");
        assertThat(CanvasPages.files(workspace, USER, SESSION, "site/earlier versions/index (1).html")).hasSize(1);

        assertThat(open("outputs/site/earlier versions/plan (1).docx")).contains("\"sent\":true");
        assertThat(sent()).singleElement()
                .satisfies(c -> assertThat(c.name()).isEqualTo("outputs/site/earlier versions/plan (1).docx"));
    }

    @Test
    void onlyAnExistingFileOpens() throws Exception {
        write("a.html", "<html></html>");

        assertThat(open("missing.csv")).contains("FILE_NOT_FOUND");
        assertThat(open("../escape.csv")).contains("INVALID_ARGUMENT");
        assertThat(open("missing.html")).contains("FILE_NOT_FOUND");
        assertThat(open("../escape.html")).contains("INVALID_ARGUMENT");
        assertThat(sent()).isEmpty();

        assertThat(open("a.html")).contains("\"success\":true");
        assertThat(sent()).hasSize(1);
    }

    @Test
    void whetherItOpenedIsWhatTheScreenSays_andWithoutAScreenNothingIsClaimed() throws Exception {
        write("a.html", "<html></html>");
        write("b.html", "<html></html>");
        open("a.html");

        assertThat(open("b.html")).contains("\"opened\":true").contains("\"inFront\":false").contains("\"canvasOpen\":true");
        assertThat(screen.asked).last().satisfies(l -> assertThat(l.name()).isEqualTo("outputs/b.html"));

        screen.reply = look -> null;
        assertThat(open("a.html")).contains("\"sent\":true").contains("did not say whether it opened").doesNotContain("\"opened\"");
        assertThat(sent()).hasSize(3);
    }

    // 이 도구는 파일을 쓰지 않는다 — 실패를 FILE_WRITE_ERROR 로 돌려주면 모델이 파일을 다시 쓰려 한다.
    @Test
    void aFileThatCannotBeRead_isAReadError() throws Exception {
        workspace.write(USER, SESSION, "broken.html", new byte[] {(byte) 0xC3, (byte) 0x28});

        assertThat(open("broken.html")).contains("FILE_READ_ERROR").doesNotContain("FILE_WRITE_ERROR");
        assertThat(sent()).isEmpty();
    }

    @Test
    void anEmptyCanvasCopiesNothing_andAPageNoLongerThereIsNotFound() throws Exception {
        assertThat(load()).contains(CanvasScreen.CANVAS_EMPTY);
        assertThat(workspace.list(USER, SESSION)).isEmpty();

        assertThat(load(Map.of("name", "outputs/gone.html"))).contains("FILE_NOT_FOUND").contains("no longer in the workspace");
    }

    @Test
    void theTabTheUserPutInFrontIsTheOneLoaded_notTheOneOpenedLast() throws Exception {
        write("first.html", "<html></html>");
        write("second.html", "<html></html>");
        write("plan.docx", "PK");
        open("first.html");
        open("second.html");
        open("plan.docx");

        front = "outputs/first.html";
        assertThat(load()).contains("\"page\":\"outputs/first.html\"").contains("\"files\":[\"outputs/first.html\"]")
                .contains("\"tabs\":[\"outputs/first.html\",\"outputs/second.html\",\"outputs/plan.docx\"]");

        front = "outputs/plan.docx";
        assertThat(load()).contains("\"files\":[\"outputs/plan.docx\"]");

        front = null;
        assertThat(load()).contains("\"tabs\"").contains("No tab of the Canvas is in front").doesNotContain("\"page\"");
        assertThat(load(Map.of("name", "second.html"))).contains("\"files\":[\"outputs/second.html\"]").doesNotContain("\"tabs\"");
    }

    @Test
    void aFileOpenedInTheCanvasIsAlreadyHere_nothingIsCopied() throws Exception {
        write("site/index.html", "<html></html>");
        write("site/app.js", "1");
        open("site/index.html");

        String result = load();

        assertThat(result).contains("\"copied\":false").contains("outputs/site/index.html").contains("outputs/site/app.js");
        assertThat(workspace.list(USER, SESSION)).hasSize(2);
    }

    @Test
    void aPageWhoseFolderHoldsManyLargeFiles_opensAndItsFilesAreNamed() throws Exception {
        write("site/index.html", "<html></html>");
        for (int i = 0; i < 41; i++) {
            write("site/data" + i + ".csv", "x".repeat(220_000));
        }

        assertThat(open("site/index.html")).contains("\"sent\":true");
        assertThat(load()).contains("\"files\":[\"outputs/site/index.html\"").contains("outputs/site/data40.csv");
    }

    @Test
    void aFileOpenedInTheCanvasGetsItsMarksOnce_aMarkedFileIsLeftAlone() throws Exception {
        write("site/index.html", "<body><p>a</p></body>");
        open("site/index.html");

        String first = load();
        String once = read("site/index.html");
        String second = load();

        assertThat(once).contains("<p data-qid=\"q1\">a</p>");
        assertThat(first).contains("\"changed\":[\"outputs/site/index.html\"]");
        assertThat(read("site/index.html")).isEqualTo(once);
        assertThat(second).contains("\"changed\":[]");
    }

    @Test
    void theServedPageCarriesTheSameMarksTheLoadedSourceGets() throws Exception {
        String raw = "<body><div class=\"card\"><h2>매출</h2></div></body>";
        write("page.html", raw);

        String servedBefore = served("page.html");
        open("page.html");
        load();

        assertThat(servedBefore).isEqualTo(CanvasElementIds.stamp(raw)).contains("<div class=\"card\" data-qid=\"q1\">");
        assertThat(read("page.html")).isEqualTo(servedBefore);
        assertThat(served("page.html")).isEqualTo(servedBefore);
    }

    @Test
    void anAnswerOpensUnderItsTitle_withNoFileMadeOrRead() {
        String result = opener.execute(screen.control, "o", OpenInCanvasTool.NAME, Map.of("answer", " 1분기\n매출 "));

        assertThat(result).contains("\"sent\":true").contains("\"name\":\"answer: 1분기 매출\"").doesNotContain("fileCount");
        assertThat(sent()).singleElement().satisfies(c -> {
            assertThat(c.name()).isEqualTo("1분기 매출");
            assertThat(c.answer()).isTrue();
        });

        front = "answer: 1분기 매출";
        assertThat(load()).contains("\"kind\":\"answer\"").contains("\"page\":\"answer: 1분기 매출\"").doesNotContain("\"files\"");
    }

    @Test
    void aFileAndAnAnswerAreNotOpenedInOneCall_norNeither() throws Exception {
        write("report.html", "<html></html>");

        assertThat(opener.execute(screen.control, "o", OpenInCanvasTool.NAME, Map.of("name", "report.html", "answer", "매출")))
                .contains("INVALID_ARGUMENT");
        assertThat(opener.execute(screen.control, "o", OpenInCanvasTool.NAME, Map.of("answer", "  "))).contains("MISSING_ARGUMENT");
        assertThat(sent()).isEmpty();
    }

    @Test
    void anEarlierAnswerOpensByItsTurn_andOnlyAsAnAnswer() {
        screen.reply = look -> null;
        OpenInCanvasTool quick = new OpenInCanvasTool(null, "u", "s", 10);
        quick.execute(screen.control, "o", OpenInCanvasTool.NAME, Map.of("answer", "매출", "of", " wf-0 "));
        assertThat(sent()).singleElement().satisfies(c -> assertThat(c.of()).isEqualTo("wf-0"));

        assertThat(quick.execute(screen.control, "o", OpenInCanvasTool.NAME, Map.of("name", "report.html", "of", "wf-0")))
                .contains("INVALID_ARGUMENT");
        assertThat(sent()).hasSize(1);
    }
}
