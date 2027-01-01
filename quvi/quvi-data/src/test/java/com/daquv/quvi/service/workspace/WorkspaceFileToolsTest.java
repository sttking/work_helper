package com.daquv.quvi.service.workspace;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quvi.agent.common.tool.workspace.BashHandler;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.fileextract.FileTextExtractor;
import com.daquv.quvi.service.workspace.TokenEstimator;
import com.daquv.quvi.service.workspace.ReadBudget;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — 셸은 outputs/ 아래에 폴더를 두고 여러 파일을 쓸 수 있고, 그 파일만 고치고·옮기고·지울 수 있다. 올린 파일과
 *          그 추출본, 작업 공간 밖은 어떤 경로로도 바꾸지 못하고, 거절은 이유와 함께 온다. 한 호출이 만들거나 바꾼 파일과 지운 파일은
 *          응답에 실리고, 출력이 모델 창의 몫을 넘으면 잘렸다는 사실과 전체 길이가 함께 온다.
 *
 * Rule: SBX-C4, SBX-C3
 */
class WorkspaceFileToolsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path root;

    private SessionWorkspaceService ws;

    @BeforeEach
    void workspaceAtRoot() {
        ws = SessionWorkspaceService.at(root, 4 * 1024 * 1024, 7);
    }

    private static AgentState state() {
        AgentState s = new AgentState();
        s.agentContext().setUserId("u");
        s.setSessionId("s-1");
        return s;
    }

    private Path session() {
        return root.resolve("u").resolve("s-1");
    }

    private Map<?, ?> bash(String command) throws Exception {
        return bash(command, 4096);
    }

    private Map<?, ?> bash(String command, int budgetChars) throws Exception {
        BashHandler<AgentState> h = new BashHandler<>(ws, new WorkspaceExtracts(new FileTextExtractor()),
                new ReadBudget(budgetChars, TokenEstimator.fixed(1)));
        Map<?, ?> out = JSON.readValue(whenSuccess("Bash", h.execute(state(), "Bash", Map.of("command", command))), Map.class);
        assertThat(out.get("success")).isEqualTo(true);
        return (Map<?, ?>) out.get("data");
    }

    private static int exit(Map<?, ?> data) {
        return ((Number) data.get("exitCode")).intValue();
    }

    @Test
    void filesInAFolderAreWrittenAndListed_soPagesCanReferToEachOther() throws Exception {
        Map<?, ?> out = bash("""
                mkdir -p outputs/site/assets
                cat > outputs/site/index.html <<'EOF'
                <script src="app.js"></script>
                EOF
                echo 'var x = 1;' > outputs/site/app.js
                echo 'body{}' > outputs/site/assets/style.css
                """);

        assertThat(exit(out)).isZero();
        assertThat((List<?>) out.get("changed")).hasSize(3);
        assertThat(ws.list("u", "s-1")).extracting(SessionWorkspaceService.Entry::name)
                .containsExactly("outputs/site/app.js", "outputs/site/assets/style.css", "outputs/site/index.html");
        assertThat(Files.readString(session().resolve("outputs/site/index.html"))).isEqualTo("<script src=\"app.js\"></script>\n");
    }

    @Test
    void oneSpotOfALongFileIsFoundAndChangedWithoutReadingTheWhole() throws Exception {
        StringBuilder page = new StringBuilder();
        for (int i = 0; i < 2_000; i++) page.append("<div data-qid=\"q").append(i).append("\">row ").append(i).append("</div>\n");
        ws.write("u", "s-1", "report/index.html", page.toString().getBytes(StandardCharsets.UTF_8));

        Map<?, ?> found = bash("grep -n 'data-qid=\"q1234\"' outputs/report/index.html");
        Map<?, ?> changed = bash("sed -i 's/>row 1234</>row twelve-thirty-four</' outputs/report/index.html && sed -n '1235p' outputs/report/index.html");

        assertThat((String) found.get("output")).isEqualTo("1235:<div data-qid=\"q1234\">row 1234</div>\n");
        assertThat((String) changed.get("output")).isEqualTo("<div data-qid=\"q1234\">row twelve-thirty-four</div>\n");
        assertThat(Files.readString(session().resolve("outputs/report/index.html"))).contains("row 1233<").contains("row 1235<");
    }

    @Test
    void outputPastTheWindowShareIsCutAndSaysHowLongItWas() throws Exception {
        ws.write("u", "s-1", "big.txt", "x".repeat(10_000).getBytes(StandardCharsets.UTF_8));

        Map<?, ?> out = bash("cat outputs/big.txt", 1_000);

        assertThat(((String) out.get("output")).length()).isLessThan(1_500);
        assertThat(((Number) out.get("outputChars")).longValue()).isGreaterThanOrEqualTo(10_000);
    }

    @Test
    void uploadsAndTheirExtractsAreReadOnly_andNoPathLeavesTheWorkspace() throws Exception {
        ws.put("u", "s-1", "mine.txt", "original".getBytes(StandardCharsets.UTF_8));
        Files.writeString(root.resolve("outside.txt"), "host file");

        List<Map<?, ?>> refused = List.of(
                bash("echo x > mine.txt"),
                bash("sed -i 's/original/x/' mine.txt"),
                bash("mv mine.txt outputs/stolen.txt"),
                bash("rm mine.txt"),
                bash("cat ../../outside.txt"),
                bash("cat /etc/passwd"));

        assertThat(refused).allSatisfy(r -> assertThat(exit(r)).isNotZero());
        assertThat((String) refused.get(0).get("output")).contains("read-only");
        assertThat(Files.readString(session().resolve("mine.txt"))).isEqualTo("original");
        assertThat(refused.get(4).toString()).doesNotContain("host file");
        assertThat(exit(bash("cat mine.txt"))).as("읽기는 된다").isZero();
    }

    @Test
    void moveAndRemoveWorkInsideOutputs_andOutputsItselfStays() throws Exception {
        bash("mkdir -p outputs/old && echo a > outputs/old/page.html && echo b > outputs/other.html");

        Map<?, ?> moved = bash("mkdir -p outputs/new && mv outputs/old/page.html outputs/new/page.html");
        Map<?, ?> removed = bash("rm outputs/other.html");

        assertThat(exit(moved)).isZero();
        assertThat(Files.exists(session().resolve("outputs/new/page.html"))).isTrue();
        assertThat(exit(removed)).isZero();
        assertThat(String.valueOf(removed.get("removed"))).isEqualTo("[outputs/other.html]");
        assertThat(exit(bash("rm -r outputs"))).isNotZero();
        assertThat(Files.isDirectory(session().resolve("outputs"))).isTrue();
    }

    @Test
    void aDocumentIsReadThroughTheExtractBesideIt() throws Exception {
        ws.put("u", "s-1", "codes.xlsx", xlsx());

        Map<?, ?> out = bash("ls && cat 'codes.xlsx.Sheet1.csv'");

        assertThat((String) out.get("output")).contains("codes.xlsx.Sheet1.csv").contains("007,고정");
    }

    @Test
    void outputPathRejectsDotDotAndAnEmptyName() {
        assertThatThrownBy(() -> SessionWorkspaceService.outputPath("a/../b")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SessionWorkspaceService.outputPath("  ")).isInstanceOf(IllegalArgumentException.class);
        assertThat(SessionWorkspaceService.outputPath("outputs/a\\b/c.js")).isEqualTo("a/b/c.js");
    }

    private static byte[] xlsx() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            Row r = wb.createSheet("Sheet1").createRow(0);
            r.createCell(0).setCellValue("007");
            r.createCell(1).setCellValue("고정");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            return out.toByteArray();
        }
    }
}
