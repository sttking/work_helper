package com.daquv.quviagent.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.workspace.WriteFileArgs.Cell;
import com.daquv.quviagent.workspace.WriteFileArgs.Pivot;
import com.daquv.quviagent.workspace.WriteFileArgs.Placement;

/**
 * Purpose: invariant — placements put a result table's rows into a form without going through the model. One long result
 *          is split by where and spread by pivot; cells are found by key, not position, so a missing key does not shift
 *          the others. A cell with no row is blank, not 0; keys left blank and keys dropped by the order lists are
 *          reported. The same table is read once. Overlapping keys (two values for one cell) and a call over the cell cap
 *          write nothing and are refused. A table the source cut is reported as truncated.
 *          (Ported from the WriteFile tool test: this module has the writer, not the tool.)
 */
class WorkspaceTemplatePlacementsTest {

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

    private static Placement block(String at, Object month) {
        return new Placement("wf-1", 0, "S", at, Map.of("month", month), null,
                new Pivot("Item no", "day", "amount", List.of("1", "2", "3"), List.of("Fri", "Sat", "Sun")));
    }

    private static Placement pour(String at, Map<String, Object> where, List<String> select) {
        return new Placement("wf-1", 0, "S", at, where, select, null);
    }

    @Test
    void oneLongResultFillsRepeatedBlocksByKey_leavingMissingCellsBlankAndReportingThem() throws Exception {
        StubResults source = new StubResults();

        WorkspaceTemplateFiller.Result r = WorkspaceTemplateFiller.fillWorkbook(form(), null,
                List.of(new Cell("S", "F1", "Feb")), List.of(block("B2", 1), block("F2", "2")), source);

        assertThat(source.reads).as("같은 표는 한 번 읽는다").containsExactly("wf-1#0");
        List<?> placed = (List<?>) r.report().get("placements");
        Map<?, ?> jan = (Map<?, ?>) placed.get(0);
        assertThat(jan.get("rows")).isEqualTo(5);
        assertThat(jan.get("cellsSet")).isEqualTo(5);
        assertThat(jan.get("emptyCells")).isEqualTo(4);
        assertThat(list(jan.get("missingColumns"))).containsExactly("Sun");
        assertThat(jan.get("droppedRows")).isNull();
        Map<?, ?> feb = (Map<?, ?>) placed.get(1);
        assertThat(list(feb.get("missingRows"))).containsExactly("2", "3");
        assertThat(list(feb.get("droppedRows"))).as("양식에 없는 키는 버리고 알린다").containsExactly(4);
        assertThat(list(r.report().get("overwroteFormulas"))).containsExactly("S!D4");

        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(r.bytes()))) {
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
        WorkspaceTemplateFiller.Result r = WorkspaceTemplateFiller.fillWorkbook(form(), null, null,
                List.of(pour("J2", Map.of("month", 2), List.of("no", "amount"))), new StubResults());

        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(r.bytes()))) {
            XSSFSheet s = wb.getSheet("S");
            assertThat(s.getRow(3).getCell(9).getNumericCellValue()).isEqualTo(4.0);
            assertThat(s.getRow(3).getCell(10).getNumericCellValue()).isEqualTo(140.0);
            assertThat((Object) s.getRow(4)).isNull();
        }
    }

    @Test
    void aResultTheSourceCutIsReportedAsTruncated() throws Exception {
        StubResults source = new StubResults();
        source.sourceCut = true;

        WorkspaceTemplateFiller.Result r = WorkspaceTemplateFiller.fillWorkbook(form(), null, null,
                List.of(pour("J2", null, List.of("no", "amount"))), source);

        assertThat(((Map<?, ?>) ((List<?>) r.report().get("placements")).get(0)).get("truncated")).isEqualTo(true);
        assertThat(String.valueOf(r.report().get("note"))).contains("incomplete");
    }

    @Test
    void twoRowsForOneCellAreRefused() {
        Placement ambiguous = new Placement("wf-1", 0, "S", "B2", null, null, new Pivot("no", "day", "amount", null, null));

        assertThatThrownBy(() -> WorkspaceTemplateFiller.fillWorkbook(form(), null, null, List.of(ambiguous), new StubResults()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("where");
    }

    @Test
    void cellsOverTheCallCapAreRefusedAcrossPlacements() {
        StubResults source = new StubResults();
        int perPlacement = WorkspaceTemplatePlacements.MAX_CELLS / 2 + 1;
        List<List<Object>> rows = new ArrayList<>();
        for (int i = 0; i < perPlacement; i++) rows.add(StubResults.row(1, "Fri", i, i));
        source.rows = rows;
        Placement pour = pour("A1", null, List.of("amount"));

        assertThatThrownBy(() -> WorkspaceTemplateFiller.fillWorkbook(form(), null, null, List.of(pour, pour), source))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("placements[1]").hasMessageContaining("at most " + WorkspaceTemplatePlacements.MAX_CELLS);
    }

    @Test
    void anUnknownColumnIsRefusedNamingTheResultsColumns() {
        Placement unknown = pour("B2", Map.of("weekday", "Fri"), null);

        assertThatThrownBy(() -> WorkspaceTemplateFiller.fillWorkbook(form(), null, null, List.of(unknown), new StubResults()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("weekday").hasMessageContaining("no (Item no)");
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
