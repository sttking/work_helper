package com.daquv.quviagent.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.ClientAnchor;
import org.apache.poi.ss.usermodel.DataValidationHelper;
import org.apache.poi.ss.usermodel.FormulaEvaluator;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.AreaReference;
import org.apache.poi.ss.util.CellAddress;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellRangeAddressList;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xddf.usermodel.chart.AxisPosition;
import org.apache.poi.xddf.usermodel.chart.ChartTypes;
import org.apache.poi.xddf.usermodel.chart.XDDFChartData;
import org.apache.poi.xddf.usermodel.chart.XDDFDataSourcesFactory;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFChart;
import org.apache.poi.xssf.usermodel.XSSFDrawing;
import org.apache.poi.xssf.usermodel.XSSFRow;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFTable;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.daquv.quviagent.workspace.WriteFileArgs.Insert;

/**
 * Purpose: invariant — 통합문서에 행·열을 넣어도 밀린 자리를 가리키던 것이 모두 같은 칸을 가리킨다.
 * Rule: SBX-I24
 */
class WorkbookInsertsTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '~', value = {
            "SUM(B2:D2)|SUM(B2:E2)", "$C$3+D3|$C$3+E3", "D:D|E:E", "2:3|2:3", "LOG10(D1)+D1x|LOG10(E1)+D1x",
            "\"D1\"&D1|\"D1\"&E1", "표[D1]+표[[#This Row],[D2]]|표[D1]+표[[#This Row],[D2]]", "다른!D1+'s'!D1+S!D1|다른!D1+'s'!E1+S!E1",
            "'D1 D2'!D1|'D1 D2'!D1", "[1]s!D1+'[a.xlsx]s'!D1|[1]s!D1+'[a.xlsx]s'!D1", "s:다른!D1|s:다른!D1", "1.5E5+D5|1.5E5+E5",
            "VLOOKUP(A1,$A$1:$F$9,4,0)|VLOOKUP(A1,$A$1:$G$9,4,0)", "IF(D1=\"\",\"\"\"D1\",D1)|IF(E1=\"\",\"\"\"D1\",E1)",
            "D1048577+D1#|D1048577+E1#", "합계D1+D1합계|합계D1+D1합계", "XFD1|XFD1",
    })
    void onlyTheAddressesOfThatSheetMove(String before, String after) {
        assertThat(SheetRefs.rewrite(before, (sheet, a) -> sheet == null || sheet.equalsIgnoreCase("s")
                ? SheetRefs.shift(a, false, 4, 1, false) : a)).isEqualTo(after);
    }

    @Test
    void whateverIsInserted_everyFormulaKeepsItsResult() throws IOException {
        String[] shapes = {"SUM(%s:%s)", "%s+%s", "SUM($%s:%s)", "SUM(Two!%s:%s)", "MAX(One!%s:%s)*2", "SUM(A:B)+%s-%s", "SUM(2:3)+%s-%s"};
        for (int seed = 0; seed < 60; seed++) {
            Random random = new Random(seed);
            try (XSSFWorkbook wb = new XSSFWorkbook()) {
                List<Sheet> sheets = List.of(wb.createSheet("One"), wb.createSheet("Two"));
                for (Sheet s : sheets) {
                    for (int r = 0; r < 8; r++) s.createRow(r + (r > 4 ? 1 : 0));
                    for (Row r : s) for (int c = 0; c < 6; c++) r.createCell(c).setCellValue(random.nextInt(100));
                    List<String> formulas = new ArrayList<>();
                    for (Row r : s) {
                        String a = new CellReference(random.nextInt(9), random.nextInt(6)).formatAsString();
                        String b = new CellReference(random.nextInt(9), random.nextInt(6)).formatAsString();
                        formulas.add(shapes[random.nextInt(shapes.length)].formatted(a, b));
                    }
                    // 행·열 전체를 읽는 수식이 저를 읽지 않게 떨어뜨려 둔다.
                    for (int i = 0; i < formulas.size(); i++) s.createRow(20 + i).createCell(9 + random.nextInt(2)).setCellFormula(formulas.get(i));
                }
                List<Insert> inserts = new ArrayList<>();
                for (int i = 0; i < 1 + random.nextInt(3); i++) {
                    int at = random.nextInt(9);
                    inserts.add(new Insert(random.nextBoolean() ? "One" : "Two",
                            random.nextBoolean() ? String.valueOf(at + 1) : CellReference.convertNumToColString(at), 1 + random.nextInt(3)));
                }
                WorkspaceTemplateFiller.Result r = fill(wb, inserts);
                try (XSSFWorkbook after = open(r.bytes())) {
                    assertThat(results(after)).as("seed %s: %s", seed, inserts).containsExactlyElementsOf(results(wb));
                }
            }
        }
    }

    /** 차례대로 읽은 모든 수식의 결과 — 자리는 밀려도 차례는 같다. */
    private static List<Double> results(XSSFWorkbook wb) {
        FormulaEvaluator evaluator = wb.getCreationHelper().createFormulaEvaluator();
        List<Double> found = new ArrayList<>();
        for (Sheet s : wb) for (Row r : s) for (Cell c : r) if (c.getCellType() == CellType.FORMULA) found.add(evaluator.evaluate(c).getNumberValue());
        return found;
    }

    @Test
    void aMonthPutInBeforeTheTotalIsInTheTotal_theChartAndTheRules() throws IOException {
        try (XSSFWorkbook wb = sales()) {
            WorkspaceTemplateFiller.Result r = fill(wb, List.of(new Insert("실적", "D", null)));
            Map<String, String> parts = parts(r.bytes());
            try (XSSFWorkbook after = open(r.bytes())) {
                XSSFSheet s = after.getSheet("실적");
                assertThat(s.getRow(1).getCell(4).getCellFormula()).isEqualTo("SUM(B2:D2)");
                assertThat(s.getRow(1).getCell(3).getCellType()).isEqualTo(CellType.BLANK);
                assertThat(s.getRow(1).getCell(3).getCellStyle()).isEqualTo(s.getRow(1).getCell(2).getCellStyle());
                assertThat(s.getColumnWidth(3)).isEqualTo(s.getColumnWidth(2)).isNotEqualTo(s.getColumnWidth(4));
                assertThat(s.getMergedRegion(0).formatAsString()).isEqualTo("A6:E6");
                assertThat(s.getDataValidations().get(0).getRegions().getCellRangeAddress(0).formatAsString()).isEqualTo("G2:G4");
                assertThat(s.getSheetConditionalFormatting().getConditionalFormattingAt(0).getFormattingRanges()[0].formatAsString()).isEqualTo("B2:D4");
                assertThat(s.getCellComment(new CellAddress("E2")).getString().getString()).isEqualTo("확인");
                assertThat(after.getSheet("요약").getRow(0).getCell(0).getCellFormula()).isEqualTo("실적!E4");
                assertThat(after.getName("총계").getRefersToFormula()).isEqualTo("실적!$E$2:$E$4");
                assertThat(s.getDrawingPatriarch().getShapes().stream().map(shape -> ((ClientAnchor) shape.getAnchor()).getCol1()))
                        .contains((short) 9).doesNotContain((short) 8);
            }
            assertThat(parts.get("xl/charts/chart1.xml")).contains("실적!$B$1:$D$1", "실적!$B$2:$D$2").doesNotContain("$C$2");
            assertThat(parts.values()).noneMatch(p -> p.contains("calcChain"));
            assertThat(r.report().get("inserted")).isEqualTo(List.of("1 columns before 실적!D"));
            assertThat((List<?>) r.report().get("rangesGrown")).asList().contains("실적!E2 = SUM(B2:D2)");
        }
    }

    @Test
    void aRowInTheMiddleTakesTheFormulaThatRunsThroughIt_andARunningTotalStaysItsOwn() throws IOException {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            Sheet s = wb.createSheet("S");
            for (int r = 0; r < 4; r++) {
                Row row = s.createRow(r);
                row.createCell(0).setCellValue(r + 1);
                row.createCell(1).setCellFormula("A" + (r + 1) + "*2");
                row.createCell(2).setCellFormula("SUM(A$1:A" + (r + 1) + ")");
            }
            s.createRow(4).createCell(0).setCellFormula("SUM(A1:A4)");
            s.getRow(0).createCell(5).setCellFormula("SUM(A1:A4)");
            WorkspaceTemplateFiller.Result r = fill(wb, List.of(new Insert("S", "5", 2)));
            try (XSSFWorkbook after = open(r.bytes())) {
                Sheet a = after.getSheet("S");
                assertThat(a.getRow(3).getCell(2).getCellFormula()).isEqualTo("SUM(A$1:A4)");
                assertThat(a.getRow(5).getCell(1).getCellFormula()).isEqualTo("A6*2");
                assertThat(a.getRow(5).getCell(2).getCellFormula()).isEqualTo("SUM(A$1:A6)");
                assertThat(a.getRow(6).getCell(0).getCellFormula()).isEqualTo("SUM(A1:A6)");
            }
            assertThat(r.report().get("formulasFilled")).isEqualTo(List.of("S!B5 = A5*2", "S!C5 = SUM(A$1:A5)", "S!B6 = A6*2", "S!C6 = SUM(A$1:A6)"));
            assertThat(r.report().get("rangesNotGrown")).isEqualTo(List.of("S!F1 = SUM(A1:A4)"));
        }
    }

    @ParameterizedTest
    @CsvSource({"1, 0", "2, 0", "1, 1"})
    void aRunningBalanceGoesOnThroughTheNewRows_andAClosingBalanceThatDoesNotIsSaid(int count, int sameAgain) throws IOException {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            Sheet s = wb.createSheet("S");
            for (int r = 1; r <= 5; r++) {
                Row row = s.createRow(r - 1);
                row.createCell(0).setCellValue(10 * r);
                row.createCell(1).setCellFormula(r == 1 ? "A1" : "B" + (r - 1) + "+A" + r + "*A$1/A$1");
            }
            s.createRow(5).createCell(1).setCellFormula("B5");
            List<Insert> middle = new ArrayList<>(List.of(new Insert("S", "4", count)));
            for (int i = 0; i < sameAgain; i++) middle.add(new Insert("S", "4", count));
            int added = count * (1 + sameAgain);
            WorkspaceTemplateFiller.Result r = WorkspaceTemplateFiller.fillWorkbook(bytes(wb), middle,
                    List.of(new WriteFileArgs.Cell("S", "A4", 1000)), null, null);
            try (XSSFWorkbook after = open(r.bytes())) {
                assertThat(after.getSheet("S").getRow(3 + added).getCell(1).getCellFormula())
                        .isEqualTo("B" + (3 + added) + "+A" + (4 + added) + "*A$1/A$1");
                assertThat(results(after).get(5 + added)).isEqualTo(1150.0);
            }
            assertThat((List<?>) r.report().get("formulasRelinked")).asList()
                    .contains("S!B" + (4 + added) + " = B" + (3 + added) + "+A" + (4 + added) + "*A$1/A$1");
            assertThat(r.report()).doesNotContainKey("formulasNotRelinked");

            assertThat(fill(wb, List.of(new Insert("S", "6", count))).report().get("formulasNotRelinked"))
                    .isEqualTo(List.of("S!B" + (6 + count) + " = B5"));
            assertThat(fill(wb, List.of(new Insert("S", "2", count))).report().get("formulasNotRelinked"))
                    .isEqualTo(List.of("S!B" + (2 + count) + " = B1+A" + (2 + count) + "*A$1/A$1"));
        }
    }

    @Test
    void moreNewCellsThanOneCallMayFillAreRefused_countedOverAllItsInserts() throws IOException {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            Sheet s = wb.createSheet("S");
            for (int r = 0; r < 20; r++) for (int c = 0; c < 6; c++) (c == 0 ? s.createRow(r) : s.getRow(r)).createCell(c).setCellValue(c);
            byte[] template = bytes(wb);
            assertThatThrownBy(() -> fill(template, new Insert("S", "D", 10_000))).hasMessageContaining("at most " + WorkspaceTemplatePlacements.MAX_CELLS);
            assertThatThrownBy(() -> fill(wb, List.of(new Insert("S", "5", 9_000), new Insert("S", "9", 9_000)))).hasMessageContaining("108000");
        }
    }

    @Test
    void theAddressesOfInsertAreThoseOfTheTemplate_andCellsAreWrittenAfterwards() throws IOException {
        try (XSSFWorkbook wb = sales()) {
            WorkspaceTemplateFiller.Result r = WorkspaceTemplateFiller.fillWorkbook(bytes(wb),
                    List.of(new Insert("실적", "2", 1), new Insert("실적", "4", 1), new Insert("실적", "D", 1)),
                    List.of(new WriteFileArgs.Cell("실적", "A2", "본사"), new WriteFileArgs.Cell("실적", "E2", null, "=SUM(B2:D2)")), null, null);
            try (XSSFWorkbook after = open(r.bytes())) {
                Sheet s = after.getSheet("실적");
                List<String> names = new ArrayList<>();
                for (int i = 0; i < 6; i++) names.add(s.getRow(i).getCell(0).getStringCellValue());
                assertThat(names).containsExactly("지역", "본사", "서울", "부산", "", "대구");
                assertThat(s.getRow(1).getCell(4).getCellFormula()).isEqualTo("SUM(B2:D2)");
                assertThat(s.getRow(5).getCell(4).getCellFormula()).isEqualTo("SUM(B6:D6)");
                assertThat(s.getRow(4).getCell(4).getCellFormula()).isEqualTo("SUM(B5:D5)");
            }
        }
    }

    @Test
    void aColumnPutIntoATableIsAColumnOfTheTable_namedAsItsHeading() throws IOException {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            XSSFSheet s = wb.createSheet("S");
            for (int r = 0; r < 3; r++) for (int c = 0; c < 3; c++) (c == 0 ? s.createRow(r) : s.getRow(r)).createCell(c).setCellValue(r == 0 ? "h" + c : "" + c);
            XSSFTable t = s.createTable(new AreaReference("A1:C3", wb.getSpreadsheetVersion()));
            t.setName("표");
            t.setDisplayName("표");
            t.getCTTable().addNewAutoFilter().setRef("A1:C3");
            WorkspaceTemplateFiller.Result r = WorkspaceTemplateFiller.fillWorkbook(bytes(wb),
                    List.of(new Insert("S", "C", 2), new Insert("S", "4", 1)), List.of(new WriteFileArgs.Cell("S", "C1", "12월")), null, null);
            try (XSSFWorkbook after = open(r.bytes())) {
                XSSFTable moved = after.getSheet("S").getTables().get(0);
                assertThat(moved.getCTTable().getRef()).isEqualTo("A1:E4");
                assertThat(moved.getCTTable().getAutoFilter().getRef()).isEqualTo("A1:E4");
                assertThat(moved.getCTTable().getTableColumns().getTableColumnList()).extracting(c -> c.getName())
                        .containsExactly("h0", "h1", "12월", "Column2", "h2");
                assertThat(after.getSheet("S").getRow(0).getCell(3).getStringCellValue()).isEqualTo("Column2");
            }
        }
    }

    /** 요약 행이 있는 표는 필터가 요약 행 바로 앞에서 끝난다 — 요약 행 앞에 넣은 행도 필터에 든다. */
    @ParameterizedTest
    @CsvSource({"true, 4, A1:B5, A1:B4", "false, 5, A1:B5, A1:B5"})
    void aRowPutInAfterTheLastRowOfATableIsARowOfTheTableAndOfItsFilter(boolean totals, String at, String table, String filter)
            throws IOException {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            XSSFSheet s = wb.createSheet("S");
            for (int r = 0; r < 4; r++) {
                XSSFRow row = s.createRow(r);
                for (int c = 0; c < 2; c++) {
                    if (r == 0) row.createCell(c).setCellValue("h" + c);
                    else row.createCell(c).setCellValue(r);
                }
            }
            XSSFTable t = s.createTable(new AreaReference("A1:B4", wb.getSpreadsheetVersion()));
            if (totals) t.getCTTable().setTotalsRowCount(1);
            t.getCTTable().addNewAutoFilter().setRef(totals ? "A1:B3" : "A1:B4");
            try (XSSFWorkbook after = open(fill(wb, List.of(new Insert("S", at, 1))).bytes())) {
                XSSFTable moved = after.getSheet("S").getTables().get(0);
                assertThat(moved.getCTTable().getRef()).isEqualTo(table);
                assertThat(moved.getCTTable().getAutoFilter().getRef()).isEqualTo(filter);
            }
        }
    }

    @Test
    void aPlaceExcelRefusesIsRefused() throws IOException {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            Sheet s = wb.createSheet("S");
            for (int r = 0; r < 3; r++) s.createRow(r).createCell(0).setCellValue(r);
            s.setArrayFormula("A1:A3*2", CellRangeAddress.valueOf("B1:B3"));
            byte[] template = bytes(wb);
            assertThatThrownBy(() -> fill(template, new Insert("S", "2", 1))).hasMessageContaining("array formula over B1:B3");
            assertThatThrownBy(() -> fill(template, new Insert("없음", "2", 1))).hasMessageContaining("no sheet '없음'");
            assertThatThrownBy(() -> fill(template, new Insert("S", "B2", 1))).hasMessageContaining("a row number");
            assertThatThrownBy(() -> fill(template, new Insert("S", "2", 0))).hasMessageContaining("count");
            assertThat(fill(template, new Insert("S", "4", 1)).report()).containsKey("inserted");
        }
    }

    /** A 지역, B·C 달, D 합계(=SUM(B:C)), 옆에 차트. */
    private static XSSFWorkbook sales() {
        XSSFWorkbook wb = new XSSFWorkbook();
        XSSFSheet s = wb.createSheet("실적");
        XSSFCellStyle bold = wb.createCellStyle();
        bold.setWrapText(true);
        String[][] names = {{"지역", "10월", "11월", "합계"}, {"서울"}, {"부산"}, {"대구"}};
        for (int r = 0; r < 4; r++) {
            Row row = s.createRow(r);
            for (int c = 0; c < names[r].length; c++) row.createCell(c).setCellValue(names[r][c]);
            if (r == 0) continue;
            for (int c = 1; c < 3; c++) row.createCell(c).setCellValue(100 * r + c);
            row.getCell(2).setCellStyle(bold);
            row.createCell(3).setCellFormula("SUM(B" + (r + 1) + ":C" + (r + 1) + ")");
        }
        s.createRow(5).createCell(0).setCellValue("메모");
        s.addMergedRegion(CellRangeAddress.valueOf("A6:D6"));
        s.setColumnWidth(2, 20 * 256);
        DataValidationHelper helper = s.getDataValidationHelper();
        s.addValidationData(helper.createValidation(helper.createExplicitListConstraint(new String[] {"가", "나"}), new CellRangeAddressList(1, 3, 5, 5)));
        s.getSheetConditionalFormatting().addConditionalFormatting(new CellRangeAddress[] {CellRangeAddress.valueOf("B2:C4")},
                s.getSheetConditionalFormatting().createConditionalFormattingRule("B2>$D$2"));
        XSSFDrawing drawing = s.createDrawingPatriarch();
        var comment = drawing.createCellComment(drawing.createAnchor(0, 0, 0, 0, 5, 1, 7, 4));
        comment.setString("확인");
        s.getRow(1).getCell(3).setCellComment(comment);
        XSSFChart chart = drawing.createChart(drawing.createAnchor(0, 0, 0, 0, 8, 1, 14, 12));
        XDDFChartData data = chart.createData(ChartTypes.BAR, chart.createCategoryAxis(AxisPosition.BOTTOM), chart.createValueAxis(AxisPosition.LEFT));
        data.addSeries(XDDFDataSourcesFactory.fromStringCellRange(s, CellRangeAddress.valueOf("B1:C1")),
                XDDFDataSourcesFactory.fromNumericCellRange(s, CellRangeAddress.valueOf("B2:C2")));
        chart.plot(data);
        var total = wb.createName();
        total.setNameName("총계");
        total.setRefersToFormula("실적!$D$2:$D$4");
        wb.createSheet("요약").createRow(0).createCell(0).setCellFormula("실적!D4");
        return wb;
    }

    private static WorkspaceTemplateFiller.Result fill(XSSFWorkbook wb, List<Insert> inserts) throws IOException {
        return WorkspaceTemplateFiller.fillWorkbook(bytes(wb), inserts, null, null, null);
    }

    private static WorkspaceTemplateFiller.Result fill(byte[] template, Insert insert) throws IOException {
        return WorkspaceTemplateFiller.fillWorkbook(template, List.of(insert), null, null, null);
    }

    private static byte[] bytes(XSSFWorkbook wb) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        wb.write(out);
        return out.toByteArray();
    }

    private static XSSFWorkbook open(byte[] bytes) throws IOException {
        return new XSSFWorkbook(new ByteArrayInputStream(bytes));
    }

    private static Map<String, String> parts(byte[] bytes) throws IOException {
        Map<String, String> found = new java.util.LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            for (ZipEntry e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) found.put(e.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
        }
        return found;
    }
}
