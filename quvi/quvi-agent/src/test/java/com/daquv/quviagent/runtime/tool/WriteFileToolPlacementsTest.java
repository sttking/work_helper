package com.daquv.quviagent.runtime.tool;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.mcp.McpClientException;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.workspace.SessionWorkspaceService;

/**
 * invariant — WriteFile 의 placements 는 AskData 답의 행을 quvi-data 의 GetResultPage 에서 받아 모델을 거치지 않고 양식에 놓는다.
 * 긴 형태의 한 결과를 where 로 나누고 pivot 으로 펼쳐 반복되는 블록을 채우며, 칸은 위치가 아니라 키로 찾아 빠진 키가 있어도 다른
 * 칸이 밀리지 않는다. 행이 없는 칸은 0 이 아니라 빈칸이고, 빈칸으로 둔 키와 순서 목록에 없어 버린 키를 보고한다. 같은 표는 한 번만
 * 읽는다. 키가 겹쳐 칸 하나에 값이 둘이면, 또 한 호출의 칸이 상한을 넘으면 아무것도 쓰지 않고 거절한다. 소스가 앞 행만 준 표를 부은
 * 자리는 truncated 로 알린다 — 받은 행이 표 전체인 양 채우지 않는다. 표를 읽지 못하면 아무것도 쓰지 않는다.
 */
class WriteFileToolPlacementsTest {

    private static final String USER = "u";
    private static final String SESSION = "s-1";
    // 한 호출의 칸 상한 — WorkspaceTemplatePlacements.MAX_CELLS 와 같은 값이어야 아래 상한 테스트가 선다.
    private static final int MAX_CELLS = 100_000;

    @TempDir
    Path root;

    private final QuviDataStub mcp = new QuviDataStub();
    private final StubResults results = new StubResults();

    /** month·day·no·amount 긴 형태 — 1월 2번은 Sat 이 없고, 2월에는 양식에 없는 4번이 있다. */
    static class StubResults {
        List<List<Object>> rows = List.of(
                row(1, "Fri", 1, 10), row(1, "Sat", 1, 11),
                row(1, "Fri", 2, 20),
                row(1, "Fri", 3, 30), row(1, "Sat", 3, 31),
                row(2, "Fri", 1, 110), row(2, "Sat", 1, 111),
                row(2, "Fri", 4, 140));
        boolean sourceCut;

        String page() throws Exception {
            return JsonMappers.DEFAULT.writeValueAsString(Map.of("workflowId", "wf-1", "index", 0,
                    "columns", List.of(Map.of("name", "month", "label", ""), Map.of("name", "day", "label", ""),
                            Map.of("name", "no", "label", "Item no"), Map.of("name", "amount", "label", "")),
                    "rows", rows, "hasMore", sourceCut));
        }

        static List<Object> row(Object... values) {
            return Arrays.asList(values);
        }
    }

    private SessionWorkspaceService ws() {
        return SessionWorkspaceService.at(root, 4 * 1024 * 1024, 7);
    }

    private WriteFileTool tool(int maxRows) {
        mcp.on(DataToolShapes.PAGE, args -> {
            try {
                return results.page();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        return new WriteFileTool(ws(), USER, SESSION, WriteFileTool.DataAccess.of(new Relay().gate(USER, SESSION, mcp),
                DataToolShapes.specs(DataToolShapes.PAGE), n -> false, maxRows));
    }

    private Map<?, ?> call(Map<String, Object> args) throws Exception {
        return call(tool(1000), args);
    }

    private static Map<?, ?> call(WriteFileTool tool, Map<String, Object> args) throws Exception {
        String result = tool.execute(new WorkflowControl("wf-1", e -> { }), "c", WriteFileTool.NAME, args);
        return JsonMappers.DEFAULT.readValue(result, Map.class);
    }

    private Path out(String name) {
        return root.resolve(USER).resolve(SESSION).resolve("outputs").resolve(name);
    }

    private static Map<String, Object> block(String at, Object month) {
        return Map.of("workflowId", "wf-1", "index", 0, "sheet", "S", "at", at,
                "where", Map.of("month", month),
                "pivot", Map.of("rows", "Item no", "columns", "day", "values", "amount",
                        "rowOrder", List.of("1", "2", "3"), "columnOrder", List.of("Fri", "Sat", "Sun")));
    }

    private void putForm() throws Exception {
        ws().put(USER, SESSION, "form.xlsx", form());
    }

    @Test
    void oneLongResultFillsRepeatedBlocksByKey_leavingMissingCellsBlankAndReportingThem() throws Exception {
        putForm();

        Map<?, ?> r = call(Map.of("name", "filled.xlsx", "template", "form.xlsx",
                "placements", List.of(block("B2", 1), block("F2", "2")),
                "cells", List.of(Map.of("sheet", "S", "ref", "F1", "value", "Feb"))));

        assertThat(r.get("success")).as(String.valueOf(r)).isEqualTo(true);
        assertThat(mcp.callsOf(DataToolShapes.PAGE)).as("같은 표는 한 번 읽는다").hasSize(1);
        Map<?, ?> data = (Map<?, ?>) r.get("data");
        List<?> placed = (List<?>) data.get("placements");
        Map<?, ?> jan = (Map<?, ?>) placed.get(0);
        assertThat(jan.get("rows")).isEqualTo(5);
        assertThat(jan.get("cellsSet")).isEqualTo(5);
        assertThat(jan.get("emptyCells")).isEqualTo(4);
        assertThat(list(jan.get("missingColumns"))).containsExactly("Sun");
        assertThat(jan.get("droppedRows")).isNull();
        Map<?, ?> feb = (Map<?, ?>) placed.get(1);
        assertThat(list(feb.get("missingRows"))).containsExactly("2", "3");
        assertThat(list(feb.get("droppedRows"))).as("양식에 없는 키는 버리고 알린다").containsExactly(4);
        assertThat(list(data.get("overwroteFormulas"))).containsExactly("S!D4");

        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(Files.readAllBytes(out("filled.xlsx"))))) {
            XSSFSheet s = wb.getSheet("S");
            assertThat(s.getRow(1).getCell(1).getNumericCellValue()).isEqualTo(10.0);
            assertThat(s.getRow(1).getCell(2).getNumericCellValue()).isEqualTo(11.0);
            assertThat(s.getRow(2).getCell(2).getCellType()).as("1월 2번 Sat 은 행이 없다 — 0 이 아니라 빈칸")
                    .isEqualTo(CellType.BLANK);
            assertThat(s.getRow(3).getCell(1).getNumericCellValue()).as("빠진 키가 있어도 3번은 제 줄에 선다")
                    .isEqualTo(30.0);
            assertThat(s.getRow(3).getCell(2).getNumericCellValue()).isEqualTo(31.0);
            assertThat(s.getRow(1).getCell(5).getNumericCellValue()).isEqualTo(110.0);
            assertThat(s.getRow(0).getCell(5).getStringCellValue()).as("cells 는 placements 위에 쓴다").isEqualTo("Feb");
        }
    }

    @Test
    void placementsAndCellsNameTheAddressesAfterTheInsertedColumn() throws Exception {
        putForm();

        Map<?, ?> r = call(Map.of("name", "wider.xlsx", "template", "form.xlsx",
                "insert", List.of(Map.of("sheet", "S", "at", "B")),
                "placements", List.of(block("C2", 1)),
                "cells", List.of(Map.of("sheet", "S", "ref", "B2", "formula", "=SUM(C2:E2)"))));

        assertThat(r.get("success")).as(String.valueOf(r)).isEqualTo(true);
        assertThat(list(((Map<?, ?>) r.get("data")).get("inserted"))).containsExactly("1 columns before S!B");
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(Files.readAllBytes(out("wider.xlsx"))))) {
            XSSFSheet s = wb.getSheet("S");
            assertThat(s.getRow(0).getCell(2).getStringCellValue()).isEqualTo("Jan");
            assertThat(s.getRow(1).getCell(2).getNumericCellValue()).isEqualTo(10.0);
            assertThat(s.getRow(1).getCell(1).getCellFormula()).isEqualTo("SUM(C2:E2)");
        }
    }

    @Test
    void anInsertThatIsRefusedWritesNothingAndSaysWhy() throws Exception {
        putForm();

        Map<?, ?> r = call(Map.of("name", "wider.xlsx", "template", "form.xlsx",
                "insert", List.of(Map.of("sheet", "S", "at", "B2"))));

        assertThat(String.valueOf(r)).contains("insert[0]").contains("row number");
        assertThat(out("wider.xlsx")).doesNotExist();
    }

    @Test
    void aTableOfADocumentIsEditedFromTheArguments_andOneRefusedEditWritesNothing() throws Exception {
        ByteArrayOutputStream form = new ByteArrayOutputStream();
        try (XWPFDocument doc = new XWPFDocument()) {
            XWPFTable t = doc.createTable(1, 2);
            t.getRow(0).getCell(0).setText("Total");
            doc.write(form);
        }
        ws().put(USER, SESSION, "form.docx", form.toByteArray());
        putForm();
        Map<String, Object> total = Map.of("op", "set_cell", "cell", "Total", "right", 1, "text", "42");

        Map<?, ?> refused = call(Map.of("name", "out.docx", "template", "form.docx",
                "tableEdits", List.of(total, Map.of("op", "insert_row", "cell", "Sum"))));
        assertThat(String.valueOf(refused)).contains("tableEdits[1]").contains("Total");
        assertThat(out("out.docx")).doesNotExist();
        assertThat(String.valueOf(call(Map.of("name", "out.xlsx", "template", "form.xlsx", "tableEdits", List.of(total))))).contains("INVALID_ARGUMENT", "not tableEdits")
                .as("엑셀은 insert 와 cells 다");

        Map<?, ?> r = call(Map.of("name", "out.docx", "template", "form.docx", "tableEdits",
                List.of(total, Map.of("op", "insert_row", "cell", "Total", "side", "before", "lines", List.of(List.of("May", 42))))));
        assertThat(r.get("success")).as(String.valueOf(r)).isEqualTo(true);
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(Files.readAllBytes(out("out.docx"))))) {
            assertThat(doc.getTables().get(0).getText()).isEqualTo("May\t42\nTotal\t42\n");
        }
    }

    @Test
    void withoutPivotTheSelectedColumnsArePouredInResultOrder() throws Exception {
        putForm();

        Map<?, ?> r = call(Map.of("name", "list.xlsx", "template", "form.xlsx",
                "placements", List.of(Map.of("workflowId", "wf-1", "index", 0, "sheet", "S", "at", "J2",
                        "where", Map.of("month", 2), "select", List.of("no", "amount")))));

        assertThat(r.get("success")).as(String.valueOf(r)).isEqualTo(true);
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(Files.readAllBytes(out("list.xlsx"))))) {
            XSSFSheet s = wb.getSheet("S");
            assertThat(s.getRow(3).getCell(9).getNumericCellValue()).isEqualTo(4.0);
            assertThat(s.getRow(3).getCell(10).getNumericCellValue()).isEqualTo(140.0);
            assertThat((Object) s.getRow(4)).isNull();
        }
    }

    @Test
    void aResultTheSourceCutIsReportedAsTruncated() throws Exception {
        putForm();
        results.sourceCut = true;

        Map<?, ?> r = call(Map.of("name", "list.xlsx", "template", "form.xlsx",
                "placements", List.of(Map.of("workflowId", "wf-1", "index", 0, "sheet", "S", "at", "J2",
                        "select", List.of("no", "amount")))));

        assertThat(r.get("success")).as(String.valueOf(r)).isEqualTo(true);
        Map<?, ?> data = (Map<?, ?>) r.get("data");
        assertThat(((Map<?, ?>) ((List<?>) data.get("placements")).get(0)).get("truncated")).isEqualTo(true);
        assertThat(String.valueOf(data.get("note"))).contains("incomplete");
    }

    @Test
    void twoRowsForOneCellAreRefused_andNothingIsWritten() throws Exception {
        putForm();

        Map<?, ?> r = call(Map.of("name", "filled.xlsx", "template", "form.xlsx",
                "placements", List.of(Map.of("workflowId", "wf-1", "index", 0, "sheet", "S", "at", "B2",
                        "pivot", Map.of("rows", "no", "columns", "day", "values", "amount")))));

        assertThat(r.get("success")).isEqualTo(false);
        assertThat(String.valueOf(r.get("error"))).contains("where");
        assertThat(out("filled.xlsx")).doesNotExist();
    }

    @Test
    void cellsOverTheCallCapAreRefusedAcrossPlacements_andNothingIsWritten() throws Exception {
        putForm();
        int perPlacement = MAX_CELLS / 2 + 1;
        List<List<Object>> rows = new ArrayList<>();
        for (int i = 0; i < perPlacement; i++) rows.add(StubResults.row(1, "Fri", i, i));
        results.rows = rows;
        Map<String, Object> pour = Map.of("workflowId", "wf-1", "index", 0, "sheet", "S", "at", "A1",
                "select", List.of("amount"));

        Map<?, ?> r = call(tool(perPlacement + 1), Map.of("name", "filled.xlsx", "template", "form.xlsx",
                "placements", List.of(pour, pour)));

        assertThat(r.get("success")).isEqualTo(false);
        assertThat(String.valueOf(r.get("error"))).contains("placements[1]", "at most " + MAX_CELLS);
        assertThat(out("filled.xlsx")).doesNotExist();
    }

    @Test
    void anUnknownColumnIsRefusedNamingTheResultsColumns() throws Exception {
        putForm();

        Map<?, ?> r = call(Map.of("name", "filled.xlsx", "template", "form.xlsx",
                "placements", List.of(Map.of("workflowId", "wf-1", "index", 0, "sheet", "S", "at", "B2",
                        "where", Map.of("weekday", "Fri")))));

        assertThat(r.get("success")).isEqualTo(false);
        assertThat(String.valueOf(r.get("error"))).contains("weekday", "no (Item no)");
    }

    @Test
    void withoutAnAnswerToReadPlacementsAreRefused() throws Exception {
        putForm();

        Map<?, ?> r = call(new WriteFileTool(ws(), USER, SESSION), Map.of("name", "filled.xlsx", "template", "form.xlsx",
                "placements", List.of(block("B2", 1))));

        assertThat(r.get("success")).isEqualTo(false);
        assertThat(String.valueOf(r.get("error"))).contains(ToolResponse.PRECONDITION_NOT_MET).contains("no result table");
        assertThat(out("filled.xlsx")).doesNotExist();
        assertThat(mcp.calls).isEmpty();
    }

    @Test
    void theTableIsReadWithTheRowsOfOneReadAsFarAsTheCapAndMarkedForAnXlsx() throws Exception {
        putForm();

        call(tool(1000), Map.of("name", "filled.xlsx", "template", "form.xlsx", "placements", List.of(block("B2", 1))));

        assertThat(mcp.callsOf(DataToolShapes.PAGE)).singleElement().satisfies(c -> assertThat(c.arguments())
                .containsEntry("workflowId", "wf-1").containsEntry("index", 0).containsEntry("limit", 1001)
                .doesNotContainKeys("oneRead", "fileFormat"));
    }

    @Test
    void aTableTheDataServerDoesNotKnowIsRefusedPointingAtAskData_andNothingIsWritten() throws Exception {
        putForm();
        WriteFileTool tool = tool(1000);
        mcp.on(DataToolShapes.PAGE, args -> {
            throw QuviDataStub.toolError("unknown workflow", null);
        });

        Map<?, ?> r = call(tool, Map.of("name", "filled.xlsx", "template", "form.xlsx",
                "placements", List.of(block("B2", 1))));

        assertThat(r.get("success")).isEqualTo(false);
        assertThat(String.valueOf(r)).contains(ToolResponse.FILE_NOT_FOUND).contains("data answer").contains("Nothing was written");
        assertThat(out("filled.xlsx")).doesNotExist();
    }

    @Test
    void aRefusalForWantOfAnInquiryPurposeIsPassedOnAsAPrecondition() throws Exception {
        putForm();
        WriteFileTool tool = tool(1000);
        mcp.on(DataToolShapes.PAGE, args -> {
            throw QuviDataStub.toolError("Choose an inquiry purpose first.", ResultTableReader.INQUIRY_PURPOSE_REQUIRED);
        });

        Map<?, ?> r = call(tool, Map.of("name", "filled.xlsx", "template", "form.xlsx",
                "placements", List.of(block("B2", 1))));

        assertThat(String.valueOf(r)).contains(ToolResponse.PRECONDITION_NOT_MET).contains("inquiry purpose")
                .doesNotContain("data answer of this conversation");
        assertThat(out("filled.xlsx")).doesNotExist();
    }

    @Test
    void aDataServerThatCannotBeReachedWritesNothing() throws Exception {
        putForm();
        WriteFileTool tool = tool(1000);
        mcp.on(DataToolShapes.PAGE, args -> {
            throw new McpClientException("connection refused");
        });

        Map<?, ?> r = call(tool, Map.of("name", "filled.xlsx", "template", "form.xlsx",
                "placements", List.of(block("B2", 1))));

        assertThat(String.valueOf(r)).contains(ToolResponse.MCP_UNAVAILABLE);
        assertThat(out("filled.xlsx")).doesNotExist();
    }

    @Test
    void theToolOffersPlacementsOnlyWhereTheDataServerGivesResultPages() {
        ToolGate gate = new Relay().gate(USER, SESSION, mcp);
        WriteFileTool.DataAccess withPages = WriteFileTool.DataAccess.of(gate, DataToolShapes.specs(DataToolShapes.PAGE), n -> false, 1000);

        ToolDefinition with = WriteFileTool.definition(withPages);
        ToolDefinition without = WriteFileTool.definition(null);

        assertThat(WriteFileToolEndpointsTest.properties(with)).containsKey("placements").doesNotContainKeys("endpoints", "limit");
        assertThat(with.getDescription()).contains("use placements rather than cells").contains("per placement its rows");
        assertThat(WriteFileToolEndpointsTest.properties(without)).doesNotContainKey("placements");
        assertThat(without.getDescription()).doesNotContain("use placements", "per placement");
        assertThat(WriteFileTool.DataAccess.of(gate, DataToolShapes.specs(DataToolShapes.PAGE), DataToolShapes.PAGE::equals, 1000))
                .as("Group 이 끈 도구는 이 턴에 없다").isNull();
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Object o) {
        return (List<Object>) o;
    }

    /** 1월 블록 B2:D4 (D4 에 수식, C3 에 지난 값), 2월 블록 F2:H4. */
    private static byte[] form() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            XSSFSheet s = wb.createSheet("S");
            s.createRow(0).createCell(1).setCellValue("Jan");
            s.createRow(2).createCell(2).setCellValue(999);
            s.createRow(3).createCell(3).setCellFormula("1+1");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            return out.toByteArray();
        }
    }
}
