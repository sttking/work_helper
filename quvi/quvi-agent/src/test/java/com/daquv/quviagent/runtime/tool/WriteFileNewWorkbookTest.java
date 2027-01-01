package com.daquv.quviagent.runtime.tool;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.workspace.SessionWorkspaceService;

/**
 * invariant — a new workbook gets its formulas in the call that makes it, and only from {@code cells}: a text of the rows that
 * begins with {@code =} stays a text.
 *
 * Rule: SBX-I24
 */
class WriteFileNewWorkbookTest {

    @TempDir
    Path root;

    private SessionWorkspaceService files;

    private String write(Map<String, Object> arguments) {
        files = SessionWorkspaceService.at(root, 1 << 20, 7);
        return new WriteFileTool(files, "u1", "c1").execute(new WorkflowControl("w1", e -> { }), "t1", WriteFileTool.NAME, arguments);
    }

    private static Map<String, Object> sales() {
        return Map.of("name", "Sales", "columns", List.of("Month", "A", "B", "Sum"), "numberColumns", List.of("A", "B", "Sum"),
                "rows", List.of(List.of("Jan", 10, 5), List.of("Feb", 20, 10), List.of("=1+1")));
    }

    @Test
    void formulasGoIntoTheNewWorkbookInOneCall_andATextOfTheRowsStaysAText() throws Exception {
        String answer = write(Map.of("name", "s.xlsx", "sheets", List.of(sales()), "cells", List.of(
                Map.of("sheet", "Sales", "ref", "D2", "formula", "SUM(B2:C2)"),
                Map.of("sheet", "Sales", "ref", "B4", "formula", "=SUM(B2:B3)"))));

        assertThat(answer).contains("\"success\":true").contains("\"cellsSet\":2");
        try (XSSFWorkbook wb = new XSSFWorkbook(Files.newInputStream(files.resolve("u1", "c1", "outputs/s.xlsx").orElseThrow()))) {
            XSSFSheet sheet = wb.getSheet("Sales");
            assertThat(sheet.getRow(1).getCell(3).getCellFormula()).isEqualTo("SUM(B2:C2)");
            assertThat(sheet.getRow(3).getCell(1).getCellFormula()).isEqualTo("SUM(B2:B3)");
            assertThat(sheet.getRow(3).getCell(0).getCellType()).isEqualTo(CellType.STRING);
            assertThat(wb.getCreationHelper().createFormulaEvaluator().evaluate(sheet.getRow(3).getCell(1)).getNumberValue())
                    .isEqualTo(30);
        }
    }

    @Test
    void aCellOfASheetThatIsNotThereWritesNothing_andCellsAloneMakeNoWorkbook() throws Exception {
        assertThat(write(Map.of("name", "s.xlsx", "sheets", List.of(sales()), "cells", List.of(
                Map.of("sheet", "Other", "ref", "D2", "formula", "SUM(B2:C2)"))))).contains("INVALID_ARGUMENT").contains("[Sales]");
        assertThat(write(Map.of("name", "s.xlsx", "cells", List.of(Map.of("sheet", "Sales", "ref", "A1", "value", 1)))))
                .contains("needs sheets");
        assertThat(files.list("u1", "c1")).isEmpty();
    }
}
