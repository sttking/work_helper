package com.daquv.quvi.service.workspace;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.common.tool.workspace.WriteFileHandler;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — WriteFile 의 placements 는 AskData 답의 행을 모델을 거치지 않고 양식에 놓는다. 긴 형태의 한 결과를
 *          where 로 나누고 pivot 으로 펼쳐 반복되는 블록을 채우며, 칸은 위치가 아니라 키로 찾아 빠진 키가 있어도 다른 칸이
 *          밀리지 않는다. 행이 없는 칸은 0 이 아니라 빈칸이고, 빈칸으로 둔 키와 순서 목록에 없어 버린 키를 보고한다. 같은 표는
 *          한 번만 읽는다. 키가 겹쳐 칸 하나에 값이 둘이면, 또 한 호출의 칸이 상한을 넘으면 아무것도 쓰지 않고 거절한다.
 *          소스가 앞 행만 준 표를 부은 자리는 truncated 로 알린다 — 받은 행이 표 전체인 양 채우지 않는다.
 */
class WriteFilePlacementsTest {

    private static final String USER = "u";
    private static final String SESSION = "s-1";

    @TempDir
    Path root;

    private final ObjectMapper json = new ObjectMapper();

    /** month·day·no·amount 긴 형태 — 1월 2번은 Sat 이 없고, 2월에는 양식에 없는 4번이 있다. */
    static class StubResults implements WorkspaceResultTable.Source {
        final List<String> reads = new ArrayList<>();
        List<List<Object>> rows = List.of(
                row(1, "Fri", 1, 10), row(1, "Sat", 1, 11),
                row(1, "Fri", 2, 20),
                row(1, "Fri", 3, 30), row(1, "Sat", 3, 31),
                row(2, "Fri", 1, 110), row(2, "Sat", 1, 111),
                row(2, "Fri", 4, 140));
        boolean sourceCut;

        @Override
        public WorkspaceResultTable read(String workflowId, int index) {
            reads.add(workflowId + "#" + index);
            return new WorkspaceResultTable(List.of(
                    new WorkspaceResultTable.Column("month", ""),
                    new WorkspaceResultTable.Column("day", ""),
                    new WorkspaceResultTable.Column("no", "Item no"),
                    new WorkspaceResultTable.Column("amount", "")), rows, false, sourceCut);
        }

        static List<Object> row(Object... values) {
            return Arrays.asList(values);
        }
    }

    private SessionWorkspaceService ws() {
        return SessionWorkspaceService.at(root, 4 * 1024 * 1024, 7);
    }

    private static AgentState state() {
        AgentState s = new AgentState();
        s.setUserId(USER);
        s.setSessionId(SESSION);
        return s;
    }

    private Map<?, ?> call(WorkspaceResultTable.Source source, Map<String, Object> args) throws Exception {
        return json.readValue(whenSuccess("WriteFile", new WriteFileHandler<AgentState>(ws(), null, source)
                .execute(state(), "WriteFile", args)), Map.class);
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

    @Test
    void oneLongResultFillsRepeatedBlocksByKey_leavingMissingCellsBlankAndReportingThem() throws Exception {
        SessionWorkspaceService ws = ws();
        ws.put(USER, SESSION, "form.xlsx", form());
        StubResults source = new StubResults();

        Map<?, ?> r = call(source, Map.of("name", "filled.xlsx", "template", "form.xlsx",
                "placements", List.of(block("B2", 1), block("F2", "2")),
                "cells", List.of(Map.of("sheet", "S", "ref", "F1", "value", "Feb"))));

        assertThat(r.get("success")).as(String.valueOf(r)).isEqualTo(true);
        assertThat(source.reads).as("같은 표는 한 번 읽는다").containsExactly("wf-1#0");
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
    void withoutPivotTheSelectedColumnsArePouredInResultOrder() throws Exception {
        SessionWorkspaceService ws = ws();
        ws.put(USER, SESSION, "form.xlsx", form());

        Map<?, ?> r = call(new StubResults(), Map.of("name", "list.xlsx", "template", "form.xlsx",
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
        SessionWorkspaceService ws = ws();
        ws.put(USER, SESSION, "form.xlsx", form());
        StubResults source = new StubResults();
        source.sourceCut = true;

        Map<?, ?> r = call(source, Map.of("name", "list.xlsx", "template", "form.xlsx",
                "placements", List.of(Map.of("workflowId", "wf-1", "index", 0, "sheet", "S", "at", "J2",
                        "select", List.of("no", "amount")))));

        assertThat(r.get("success")).as(String.valueOf(r)).isEqualTo(true);
        Map<?, ?> data = (Map<?, ?>) r.get("data");
        assertThat(((Map<?, ?>) ((List<?>) data.get("placements")).get(0)).get("truncated")).isEqualTo(true);
        assertThat(String.valueOf(data.get("note"))).contains("incomplete");
    }

    @Test
    void twoRowsForOneCellAreRefused_andNothingIsWritten() throws Exception {
        SessionWorkspaceService ws = ws();
        ws.put(USER, SESSION, "form.xlsx", form());

        Map<?, ?> r = call(new StubResults(), Map.of("name", "filled.xlsx", "template", "form.xlsx",
                "placements", List.of(Map.of("workflowId", "wf-1", "index", 0, "sheet", "S", "at", "B2",
                        "pivot", Map.of("rows", "no", "columns", "day", "values", "amount")))));

        assertThat(r.get("success")).isEqualTo(false);
        assertThat(String.valueOf(r.get("error"))).contains("where");
        assertThat(out("filled.xlsx")).doesNotExist();
    }

    @Test
    void cellsOverTheCallCapAreRefusedAcrossPlacements_andNothingIsWritten() throws Exception {
        SessionWorkspaceService ws = ws();
        ws.put(USER, SESSION, "form.xlsx", form());
        StubResults source = new StubResults();
        int perPlacement = WorkspaceTemplatePlacements.MAX_CELLS / 2 + 1;
        List<List<Object>> rows = new ArrayList<>();
        for (int i = 0; i < perPlacement; i++) rows.add(StubResults.row(1, "Fri", i, i));
        source.rows = rows;
        Map<String, Object> pour = Map.of("workflowId", "wf-1", "index", 0, "sheet", "S", "at", "A1",
                "select", List.of("amount"));

        Map<?, ?> r = call(source, Map.of("name", "filled.xlsx", "template", "form.xlsx",
                "placements", List.of(pour, pour)));

        assertThat(r.get("success")).isEqualTo(false);
        assertThat(String.valueOf(r.get("error"))).contains("placements[1]", "at most " + WorkspaceTemplatePlacements.MAX_CELLS);
        assertThat(out("filled.xlsx")).doesNotExist();
    }

    @Test
    void anUnknownColumnIsRefusedNamingTheResultsColumns() throws Exception {
        SessionWorkspaceService ws = ws();
        ws.put(USER, SESSION, "form.xlsx", form());

        Map<?, ?> r = call(new StubResults(), Map.of("name", "filled.xlsx", "template", "form.xlsx",
                "placements", List.of(Map.of("workflowId", "wf-1", "index", 0, "sheet", "S", "at", "B2",
                        "where", Map.of("weekday", "Fri")))));

        assertThat(r.get("success")).isEqualTo(false);
        assertThat(String.valueOf(r.get("error"))).contains("weekday", "no (Item no)");
    }

    @Test
    void withoutAnAnswerToReadPlacementsAreRefused() throws Exception {
        SessionWorkspaceService ws = ws();
        ws.put(USER, SESSION, "form.xlsx", form());

        Map<?, ?> r = call(null, Map.of("name", "filled.xlsx", "template", "form.xlsx",
                "placements", List.of(block("B2", 1))));

        assertThat(r.get("success")).isEqualTo(false);
        assertThat(out("filled.xlsx")).doesNotExist();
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
