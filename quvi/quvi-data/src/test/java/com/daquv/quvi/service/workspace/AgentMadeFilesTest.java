package com.daquv.quvi.service.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.common.tool.workspace.BashHandler;
import com.daquv.quvi.agent.common.tool.workspace.WriteFileHandler;
import com.daquv.quvi.fileextract.FileTextExtractor;
import com.daquv.quvi.service.workspace.TokenEstimator;
import com.daquv.quvi.service.workspace.ReadBudget;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — agent 가 만든 파일은 outputs/ 에만 서서 사람이 올린 원본을 덮지 못하고, 답 아래 칩이 되는 것은
 *          그 turn 에 만들거나 바꾼 파일뿐이며, 칩은 자기가 가리키던 그 파일만 내준다 — 같은 이름으로 다시 쓴 뒤의 옛
 *          칩과 남의 session 은 없는 것과 같다. 콘솔이 만드는 것은 글 파일과 xlsx 뿐이라 docx·pptx 와 양식 채우기는
 *          거절된다. xlsx 는 고른 열만 숫자 셀이고 나머지는 글자라 코드의 앞 0 이 남는다.
 *

 */
class AgentMadeFilesTest {

    @TempDir
    Path root;

    private final ObjectMapper json = new ObjectMapper();

    private SessionWorkspaceService ws() {
        return SessionWorkspaceService.at(root, 1024 * 1024, 7);
    }

    private static AgentState state(String user, String session) {
        AgentState s = new AgentState();
        s.setUserId(user);
        s.setSessionId(session);
        return s;
    }

    private Map<?, ?> call(WriteFileHandler<AgentState> h, AgentState s, Map<String, Object> args) throws Exception {
        return json.readValue(h.execute(s, "WriteFile", args), Map.class);
    }

    private Map<?, ?> bash(SessionWorkspaceService ws, AgentState s, String command) throws Exception {
        BashHandler<AgentState> h = new BashHandler<>(ws, new WorkspaceExtracts(new FileTextExtractor()),
                new ReadBudget(4096, TokenEstimator.fixed(1)));
        Map<?, ?> out = json.readValue(h.execute(s, "Bash", Map.of("command", command)), Map.class);
        assertThat(out.get("success")).isEqualTo(true);
        return (Map<?, ?>) out.get("data");
    }

    @Test
    void agentFilesLiveInOutputs_andNeverOverwriteAnUpload() throws Exception {
        SessionWorkspaceService ws = ws();
        ws.put("op", "s-1", "codes.csv", "a,b\n1,2\n".getBytes(StandardCharsets.UTF_8));

        Map<?, ?> upload = bash(ws, state("op", "s-1"), "echo x,y > codes.csv");
        Map<?, ?> escaped = bash(ws, state("op", "s-1"), "echo x,y > outputs/../codes.csv");
        assertThat(List.of(upload, escaped)).as("올린 파일 자리로는 쓸 수 없다")
                .allSatisfy(r -> assertThat(r.get("exitCode")).isNotEqualTo(0));

        Map<?, ?> r = bash(ws, state("op", "s-1"), "echo x,y > outputs/codes.csv");

        assertThat(r.get("exitCode")).isEqualTo(0);
        assertThat(ws.list("op", "s-1")).extracting(SessionWorkspaceService.Entry::name)
                .containsExactly("codes.csv", "outputs/codes.csv");
        assertThat(Files.readString(root.resolve("op/s-1/codes.csv"))).isEqualTo("a,b\n1,2\n");
        assertThat(Files.readAllBytes(root.resolve("op/s-1/outputs/codes.csv")))
                .as("셸이 쓴 csv 도 Excel 이 UTF-8 로 열도록 BOM 으로 시작한다").startsWith(0xEF, 0xBB, 0xBF);
    }

    @Test
    void aCsvTheShellWritesKeepsAFormulaLookingCellAsText() throws Exception {
        SessionWorkspaceService ws = ws();

        Map<?, ?> r = bash(ws, state("op", "s-1"), "printf 'name,cmd\\nkim,=1+1\\n' > outputs/x.csv");

        assertThat(r.get("exitCode")).isEqualTo(0);
        assertThat(Files.readString(root.resolve("op/s-1/outputs/x.csv"))).contains("'=1+1");
    }

    @Test
    void formatsTheConsoleCannotMakeAreRefused() throws Exception {
        SessionWorkspaceService ws = ws();
        ws.put("op", "s-1", "form.xlsx", "not read".getBytes(StandardCharsets.UTF_8));
        WriteFileHandler<AgentState> h = WriteFileHandler.xlsxOnly(ws);

        Map<?, ?> png = call(h, state("op", "s-1"), Map.of("name", "chart.png"));
        Map<?, ?> text = call(h, state("op", "s-1"), Map.of("name", "notes.md"));
        Map<?, ?> docx = call(h, state("op", "s-1"), Map.of("name", "report.docx",
                "blocks", List.of(Map.of("kind", "paragraph", "text", "x"))));
        Map<?, ?> pptx = call(h, state("op", "s-1"), Map.of("name", "deck.pptx",
                "slides", List.of(Map.of("title", "x"))));
        Map<?, ?> filled = call(h, state("op", "s-1"), Map.of("name", "form.xlsx", "template", "form.xlsx",
                "cells", List.of(Map.of("sheet", "Sheet1", "ref", "A1", "value", "x"))));

        assertThat(List.of(png, text, docx, pptx, filled)).allSatisfy(r -> assertThat(r.get("success")).isEqualTo(false));
        assertThat(String.valueOf(text)).as("글 파일은 셸로 쓰라고 한다").contains("Bash");
        assertThat(ws.list("op", "s-1")).extracting(SessionWorkspaceService.Entry::name).containsExactly("form.xlsx");
    }

    @Test
    void chipsAreOnlyWhatThisTurnMadeOrChanged() throws Exception {
        SessionWorkspaceService ws = ws();
        ws.write("op", "s-1", "old.md", "kept".getBytes(StandardCharsets.UTF_8));
        ws.write("op", "s-1", "redo.md", "v1".getBytes(StandardCharsets.UTF_8));
        backdate("op/s-1/outputs/redo.md");
        ws.put("op", "s-1", "upload.csv", "a\n".getBytes(StandardCharsets.UTF_8));
        List<SessionWorkspaceService.Entry> before = ws.list("op", "s-1");

        ws.write("op", "s-1", "new.json", "{}".getBytes(StandardCharsets.UTF_8));
        ws.write("op", "s-1", "redo.md", "v1".getBytes(StandardCharsets.UTF_8));

        assertThat(SessionWorkspaceService.madeSince(before, ws.list("op", "s-1")))
                .extracting(SessionWorkspaceService.Entry::name)
                .containsExactly("outputs/new.json", "outputs/redo.md");
    }

    @Test
    void aChipServesOnlyTheFileItPointedAt() throws Exception {
        SessionWorkspaceService ws = ws();
        SessionWorkspaceService.Entry first = ws.write("op", "s-1", "result.csv", "v1".getBytes(StandardCharsets.UTF_8));
        long size = first.sizeBytes();
        long at = first.modifiedAt().toEpochMilli();

        assertThat(ws.resolveExact("op", "s-1", "outputs/result.csv", size, at)).isPresent();
        assertThat(ws.resolveExact("other", "s-1", "outputs/result.csv", size, at)).as("남의 사람").isEmpty();
        assertThat(ws.resolveExact("op", "s-2", "outputs/result.csv", size, at)).as("다른 session").isEmpty();

        backdate("op/s-1/outputs/result.csv");
        ws.write("op", "s-1", "result.csv", "v2-longer".getBytes(StandardCharsets.UTF_8));

        assertThat(ws.resolveExact("op", "s-1", "outputs/result.csv", size, at)).as("다시 쓴 뒤의 옛 칩").isEmpty();
    }

    @Test
    void xlsxKeepsCodesAsTextAndOnlyChosenColumnsAsNumbers() throws Exception {
        SessionWorkspaceService ws = ws();
        WriteFileHandler<AgentState> h = WriteFileHandler.xlsxOnly(ws);
        Map<String, Object> sheet = Map.of(
                "name", "codes",
                "columns", List.of("code", "account", "amount"),
                "rows", List.of(List.of("001", "1234567890123456", "1,200"), List.of("002", "", "-")),
                "numberColumns", List.of("amount"));

        Map<?, ?> r = call(h, state("op", "s-1"), Map.of("name", "codes.xlsx", "sheets", List.of(sheet)));

        assertThat(r.get("success")).isEqualTo(true);
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(
                Files.readAllBytes(root.resolve("op/s-1/outputs/codes.xlsx"))))) {
            Sheet s = wb.getSheet("codes");
            assertThat(s.getRow(1).getCell(0).getStringCellValue()).isEqualTo("001");
            assertThat(s.getRow(1).getCell(1).getStringCellValue()).isEqualTo("1234567890123456");
            assertThat(s.getRow(1).getCell(2).getCellType()).isEqualTo(CellType.NUMERIC);
            assertThat(s.getRow(1).getCell(2).getNumericCellValue()).isEqualTo(1200.0);
            assertThat(s.getRow(2).getCell(1)).as("빈 문자열은 빈 셀").isNull();
            assertThat(s.getRow(2).getCell(2).getStringCellValue()).as("숫자로 읽히지 않는 값은 글자로").isEqualTo("-");
        }
    }

    /** 같은 밀리초 안의 두 번째 쓰기와 구분되도록 앞선 파일의 수정 시각을 과거로 민다. */
    private void backdate(String rel) throws Exception {
        Files.setLastModifiedTime(root.resolve(rel), FileTime.from(Instant.now().minusSeconds(60)));
    }
}
