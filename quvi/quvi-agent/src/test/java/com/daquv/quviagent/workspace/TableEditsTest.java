package com.daquv.quviagent.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.awt.Rectangle;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFTable;
import org.apache.poi.xslf.usermodel.XSLFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.junit.jupiter.api.Test;
import org.openxmlformats.schemas.drawingml.x2006.main.CTTable;
import org.openxmlformats.schemas.drawingml.x2006.main.CTTableCell;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTc;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTcPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STMerge;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STTblWidth;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import com.daquv.quviagent.workspace.WriteFileArgs.Replacement;
import com.daquv.quviagent.workspace.WriteFileArgs.TableEdit;

/**
 * 워드·파워포인트·한글의 표에 행·열을 넣고 칸 하나를 고친다.
 *
 * Rule: SBX-I25
 */
class TableEditsTest {

    /** 두 줄 머리글(구분은 세로로, 상반기는 가로로 병합), 영업팀이 두 줄, 합계. */
    private static final String[][] SALES = {
            {"구분", "이름", "상반기", ">", "계"},
            {"^", "^", "1월", "2월", "^"},
            {"영업팀", "가", "10", "20", "30"},
            {"^", "나", "1", "2", "3"},
            {"합계", "", "11", "22", "33"}};

    @Test
    void aRowPutInsideAMergedGroupStaysInTheGroup_andItsFormattingIsThatOfTheRowBeside() throws IOException {
        for (Kind kind : Kind.values()) {
            WorkspaceTemplateFiller.Result r = kind.fill(SALES, null, List.of(
                    row("가", null, List.of(List.of("", "다", "5", "6", "11"), List.of("", "라", "0", "0", "0"))),
                    set("합계", 2, 0, "16"), set("합계", 4, 0, "44")));
            assertThat(kind.read(r.bytes())).as(kind.name()).isEqualTo(new String[][] {
                    SALES[0], SALES[1], SALES[2], {"^", "다", "5", "6", "11"}, {"^", "라", "0", "0", "0"}, SALES[3],
                    {"합계", "", "16", "22", "44"}});
            assertThat(kind.boldAt(r.bytes(), 3, 2)).isFalse();
            Map<?, ?> first = (Map<?, ?>) ((List<?>) r.report().get("tableEdits")).get(0);
            assertThat(first.get("inserted")).isEqualTo(2);
            assertThat(first.get("tableNow")).isEqualTo("7 rows, 5 columns");
        }
    }

    @Test
    void aRowAfterAMergedCellComesAfterTheWholeGroup() throws IOException {
        for (Kind kind : Kind.values()) {
            byte[] out = kind.fill(SALES, null, List.of(row("영업팀", null, List.of(List.of("지원팀", "마", "1", "1", "2"))))).bytes();
            assertThat(kind.read(out)[4]).as(kind.name()).isEqualTo(new String[] {"지원팀", "마", "1", "1", "2"});
            assertThat(kind.read(out)[3]).isEqualTo(SALES[3]);
        }
    }

    @Test
    void aColumnInsideAMergedHeadingWidensIt_andTheTableKeepsItsWidth() throws IOException {
        for (Kind kind : Kind.values()) {
            byte[] template = kind.make(SALES);
            byte[] out = kind.fill(SALES, null, List.of(column("1월", null, List.of(List.of("", "1.5월", "7", "8", "15"))))).bytes();
            assertThat(kind.read(out)).as(kind.name()).isEqualTo(new String[][] {
                    {"구분", "이름", "상반기", ">", ">", "계"},
                    {"^", "^", "1월", "1.5월", "2월", "^"},
                    {"영업팀", "가", "10", "7", "20", "30"},
                    {"^", "나", "1", "8", "2", "3"},
                    {"합계", "", "11", "15", "22", "33"}});
            assertThat(kind.width(out)).isCloseTo(kind.width(template), org.assertj.core.data.Offset.offset(6L));
        }
    }

    @Test
    void aLineAfterTheLastOfAMergedGroupJoinsIt_unlessThatPlaceHasItsText() throws IOException {
        for (Kind kind : Kind.values()) {
            WorkspaceTemplateFiller.Result r = kind.fill(SALES, null, List.of(
                    row("나", null, List.of(List.of("", "다"), List.of("", "라"))), column("2월", null, List.of(List.of("", "3월"), List.of("", "4월")))));
            String[][] now = kind.read(r.bytes());
            assertThat(now[0]).as(kind.name()).containsExactly("구분", "이름", "상반기", ">", ">", ">", "계");
            assertThat(now[1]).containsExactly("^", "^", "1월", "2월", "3월", "4월", "^");
            assertThat(new String[] {now[2][0], now[3][0], now[4][0], now[5][0], now[6][0]}).containsExactly("영업팀", "^", "^", "^", "합계");
            assertThat(((List<?>) r.report().get("tableEdits")).stream().map(e -> ((Map<?, ?>) e).get("mergedCellsGrown")).toList())
                    .isEqualTo(List.of(List.of("영업팀"), List.of("상반기")));

            now = kind.read(kind.fill(SALES, null, List.of(
                    row("나", null, List.of(List.of("지원팀", "다"))), column("2월", null, List.of(List.of("하반기", "7월"))))).bytes());
            assertThat(now[4][0]).isEqualTo("지원팀");
            assertThat(now[0]).containsExactly("구분", "이름", "상반기", ">", "하반기", "계");
        }
    }

    @Test
    void aColumnBesideAHeadingOfTwoRowsIsMergedLikeIt_unlessEachRowHasItsText() throws IOException {
        for (Kind kind : Kind.values()) {
            String[][] merged = kind.read(kind.fill(SALES, null,
                    List.of(column("계", "after", List.of(List.of("비고", "", "a", "b", "c"))))).bytes());
            assertThat(new String[] {merged[0][5], merged[1][5], merged[2][5]}).as(kind.name()).containsExactly("비고", "^", "a");
            String[][] apart = kind.read(kind.fill(SALES, null,
                    List.of(column("영업팀", "after", List.of(List.of("직급", "", "과장", "대리"))))).bytes());
            assertThat(new String[] {apart[0][1], apart[1][1], apart[2][1], apart[3][1], apart[4][1]})
                    .containsExactly("직급", "^", "과장", "대리", "");
        }
    }

    @Test
    void severalEditsAtOnePlaceStandInTheirOrder_andPlacesAreThoseOfTheTemplate() throws IOException {
        for (Kind kind : Kind.values()) {
            byte[] out = kind.fill(SALES, List.of(new Replacement("나", "바꿈")), List.of(
                    row("나", "after", List.of(List.of("", "나나", "1"))), row("나", "after", List.of(List.of("", "둘째"))),
                    row("나", "before", List.of(List.of("", "앞"))), column("2월", "after", null))).bytes();
            String[][] now = kind.read(out);
            assertThat(new String[] {now[2][1], now[3][1], now[4][1], now[5][1], now[6][1]}).as(kind.name())
                    .containsExactly("가", "앞", "바꿈", "나나", "둘째");
            assertThat(now[1]).containsExactly("^", "^", "1월", "2월", "", "^");
            assertThat(now[0]).containsExactly("구분", "이름", "상반기", ">", ">", "계");
        }
    }

    @Test
    void anEmptyCellIsReachedFromItsLabel_andAWordInALongerCellIsNotAPlace() throws IOException {
        for (Kind kind : Kind.values()) {
            byte[] out = kind.fill(SALES, null, List.of(set("합계", 1, 0, "두 명\n끝"))).bytes();
            assertThat(kind.read(out)[4][1]).as(kind.name()).isEqualTo("두 명\n끝");
            assertThatThrownBy(() -> kind.fill(SALES, null, List.of(set("영업", 0, 0, "x")))).hasMessageContaining("no table cell reads '영업'")
                    .hasMessageContaining("구분 | 이름");
            assertThatThrownBy(() -> kind.fill(SALES, null, List.of(set("합계", 9, 0, "x")))).hasMessageContaining("leaves the table");
        }
    }

    @Test
    void aTextThatStandsInSeveralCellsNeedsNth_andATextForAMergedPlaceIsRefused() throws IOException {
        String[][] twice = {{"a", "b"}, {"3", "3"}};
        for (Kind kind : Kind.values()) {
            assertThatThrownBy(() -> kind.fill(twice, null, List.of(set("3", 0, 0, "x")))).hasMessageContaining("2 table cells").hasMessageContaining("nth");
            byte[] out = kind.fill(twice, null, List.of(new TableEdit("set_cell", "3", 2, null, null, null, null, "x"))).bytes();
            assertThat(kind.read(out)[1]).containsExactly("3", "x");
            assertThatThrownBy(() -> kind.fill(SALES, null, List.of(row("가", null, List.of(List.of("팀"))))))
                    .hasMessageContaining("merged cell").hasMessageContaining("팀");
            assertThatThrownBy(() -> kind.fill(SALES, null, List.of(row("가", null, List.of(List.of("", "", "", "", "", "")))))).hasMessageContaining("6 texts");
        }
    }

    @Test
    void aTablePushedOffItsSlideIsSaid() throws IOException {
        List<List<String>> many = new ArrayList<>();
        for (int i = 0; i < 40; i++) many.add(List.of());
        Map<?, ?> done = (Map<?, ?>) ((List<?>) Kind.PPTX.fill(SALES, null, List.of(row("나", null, many))).report().get("tableEdits")).get(0);
        assertThat((Double) done.get("belowSlideMm")).isPositive();
        done = (Map<?, ?>) ((List<?>) Kind.PPTX.fill(SALES, null, List.of(row("나", null, null))).report().get("tableEdits")).get(0);
        assertThat(done.get("belowSlideMm")).isNull();
    }

    /** 고친 칸과 새 줄이 표준 크기로 돌아가 옆 칸보다 크게 보였다(2026-12-27). */
    @Test
    void aSlidesWrittenCellsKeepTheSizeAndWeightOfTheTextTheyFollow() throws IOException {
        byte[] deck = WorkspacePptxWriter.write(List.of(new WriteFileArgs.Slide("Sales", null, List.of("Name", "Sum"),
                List.of(List.of("a", "1"), List.of("Total", "1")), null)));
        byte[] out = WorkspaceTemplateFiller.fillPptx(deck, null, List.of(row("a", null, List.of(List.of("b", "2"))),
                set("Total", 1, 0, "3"), set("Name", 1, 0, "Total"))).bytes();
        try (XMLSlideShow ppt = new XMLSlideShow(new ByteArrayInputStream(out))) {
            XSLFTable t = ppt.getSlides().get(0).getShapes().stream().filter(XSLFTable.class::isInstance).map(XSLFTable.class::cast)
                    .findFirst().orElseThrow();
            for (int r = 0; r < 4; r++) {
                for (int c = 0; c < 2; c++) {
                    var run = t.getCell(r, c).getTextParagraphs().get(0).getTextRuns().get(0);
                    assertThat(run.getFontSize()).as(r + "," + c).isEqualTo(14.0);
                    assertThat(run.isBold()).as(r + "," + c).isEqualTo(r == 0);
                }
            }
        }
    }

    /** 병합을 아무렇게나 한 표에 아무 데나 넣어도 표는 네모나고, 병합은 그 첫 칸을 잃지 않는다. */
    @Test
    void whateverIsInsertedTheTableStaysWhole() throws IOException {
        Random random = new Random(7);
        for (int n = 0; n < 60; n++) {
            String[][] cells = randomTable(random);
            List<String> leads = new ArrayList<>();
            for (String[] row : cells) for (String c : row) if (!c.equals("^") && !c.equals(">")) leads.add(c);
            List<TableEdit> edits = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                String at = leads.get(random.nextInt(leads.size()));
                edits.add(new TableEdit(random.nextBoolean() ? "insert_row" : "insert_column", at, null, null, null,
                        random.nextBoolean() ? "before" : "after", random.nextBoolean() ? null : List.of(List.of(), List.of()), null));
            }
            for (Kind kind : Kind.values()) {
                String[][] now = kind.read(kind.fill(cells, null, edits).bytes());
                List<String> left = new ArrayList<>();
                for (String[] row : now) for (String c : row) if (!c.isEmpty() && !c.equals("^") && !c.equals(">")) left.add(c);
                assertThat(left).as(kind + " " + n + " " + edits).isEqualTo(leads);
            }
        }
    }

    private static String[][] randomTable(Random random) {
        int rows = 2 + random.nextInt(4);
        int columns = 2 + random.nextInt(4);
        String[][] t = new String[rows][columns];
        int name = 0;
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < columns; c++) {
                if (t[r][c] != null) continue;
                int down = r;
                int right = c;
                if (random.nextInt(4) == 0) while (down + 1 < rows && t[down + 1][c] == null && random.nextBoolean()) down++;
                if (random.nextInt(3) == 0) while (right + 1 < columns && free(t, r, down, right + 1) && random.nextBoolean()) right++;
                for (int y = r; y <= down; y++) for (int x = c; x <= right; x++) t[y][x] = x > c ? ">" : "^";
                t[r][c] = "c" + name++;
            }
        }
        return t;
    }

    private static boolean free(String[][] t, int from, int to, int column) {
        for (int r = from; r <= to; r++) if (t[r][column] != null) return false;
        return true;
    }

    private static TableEdit row(String cell, String side, List<List<String>> lines) {
        return new TableEdit("insert_row", cell, null, null, null, side, lines, null);
    }

    private static TableEdit column(String cell, String side, List<List<String>> lines) {
        return new TableEdit("insert_column", cell, null, null, null, side, lines, null);
    }

    private static TableEdit set(String cell, int right, int down, String text) {
        return new TableEdit("set_cell", cell, null, right, down, null, null, text);
    }

    /** 표를 {@code ^}(위 칸에 병합)·{@code >}(왼쪽 칸에 병합)로 적은 격자로 만들고 읽는다. 읽을 때 격자가 어긋나면 실패한다. */
    private enum Kind {
        DOCX {
            @Override
            byte[] make(String[][] cells) throws IOException {
                try (XWPFDocument doc = new XWPFDocument()) {
                    XWPFTable t = doc.createTable(cells.length, 1);
                    var grid = t.getCTTbl().getTblGrid() == null ? t.getCTTbl().addNewTblGrid() : t.getCTTbl().getTblGrid();
                    while (grid.sizeOfGridColArray() > 0) grid.removeGridCol(0);
                    for (int c = 0; c < cells[0].length; c++) grid.addNewGridCol().setW(1200 + 300 * c);
                    for (int r = 0; r < cells.length; r++) {
                        XWPFTableRow row = t.getRow(r);
                        for (int c = 0, made = 0; c < cells[r].length; made++) {
                            int span = 1;
                            while (c + span < cells[r].length && cells[r][c + span].equals(">")) span++;
                            XWPFTableCell cell = made == 0 ? row.getCell(0) : row.createCell();
                            CTTcPr pr = cell.getCTTc().isSetTcPr() ? cell.getCTTc().getTcPr() : cell.getCTTc().addNewTcPr();
                            var w = pr.isSetTcW() ? pr.getTcW() : pr.addNewTcW();
                            w.setType(STTblWidth.DXA);
                            w.setW(1200 + 300 * c);
                            if (span > 1) pr.addNewGridSpan().setVal(java.math.BigInteger.valueOf(span));
                            if (cells[r][c].equals("^")) pr.addNewVMerge();
                            else if (r + 1 < cells.length && cells[r + 1][c].equals("^")) pr.addNewVMerge().setVal(STMerge.RESTART);
                            if (!cells[r][c].equals("^")) {
                                var run = cell.getParagraphs().get(0).createRun();
                                run.setText(cells[r][c]);
                                run.setBold(r < 2);
                            }
                            c += span;
                        }
                    }
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    doc.write(out);
                    return out.toByteArray();
                }
            }

            @Override
            WorkspaceTemplateFiller.Result fill(byte[] template, List<Replacement> replacements, List<TableEdit> edits) throws IOException {
                return WorkspaceTemplateFiller.fillDocx(template, replacements, edits);
            }

            @Override
            String[][] read(byte[] bytes) throws IOException {
                try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(bytes))) {
                    XWPFTable t = doc.getTables().get(0);
                    int width = t.getCTTbl().getTblGrid().sizeOfGridColArray();
                    List<String[]> rows = new ArrayList<>();
                    for (XWPFTableRow row : t.getRows()) {
                        String[] line = new String[width];
                        int at = 0;
                        for (XWPFTableCell cell : row.getTableCells()) {
                            CTTc tc = cell.getCTTc();
                            CTTcPr pr = tc.getTcPr();
                            boolean on = pr != null && pr.isSetVMerge() && pr.getVMerge().getVal() != STMerge.RESTART;
                            if (on) assertThat(rows.isEmpty() ? null : rows.get(rows.size() - 1)[at]).as("이어질 칸이 위에 있다").isNotNull();
                            line[at++] = on ? "^" : String.join("\n", cell.getParagraphs().stream().map(p -> p.getText()).toList());
                            int span = pr != null && pr.isSetGridSpan() ? pr.getGridSpan().getVal().intValue() : 1;
                            for (int i = 1; i < span; i++) line[at++] = ">";
                        }
                        assertThat(at).as("행의 칸이 격자를 채운다").isEqualTo(width);
                        rows.add(line);
                    }
                    return rows.toArray(String[][]::new);
                }
            }

            @Override
            boolean boldAt(byte[] bytes, int row, int column) throws IOException {
                try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(bytes))) {
                    return doc.getTables().get(0).getRow(row).getCell(column).getParagraphs().get(0).getRuns().get(0).isBold();
                }
            }

            @Override
            long width(byte[] bytes) throws IOException {
                try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(bytes))) {
                    return doc.getTables().get(0).getCTTbl().getTblGrid().getGridColList().stream().mapToLong(c -> Long.parseLong(c.getW().toString())).sum();
                }
            }
        },
        PPTX {
            @Override
            byte[] make(String[][] cells) throws IOException {
                try (XMLSlideShow ppt = new XMLSlideShow()) {
                    XSLFTable t = ppt.createSlide().createTable(cells.length, cells[0].length);
                    t.setAnchor(new Rectangle(20, 20, 600, 100));
                    for (int c = 0; c < cells[0].length; c++) t.setColumnWidth(c, 80 + 10 * c);
                    for (int r = 0; r < cells.length; r++) {
                        t.setRowHeight(r, 20);
                        for (int c = 0; c < cells[r].length; c++) {
                            XSLFTableCell cell = t.getCell(r, c);
                            if (!cells[r][c].equals("^") && !cells[r][c].equals(">")) {
                                var run = cell.addNewTextParagraph().addNewTextRun();
                                run.setText(cells[r][c]);
                                run.setBold(r < 2);
                                int right = 1;
                                while (c + right < cells[r].length && cells[r][c + right].equals(">")) right++;
                                int down = 1;
                                while (r + down < cells.length && cells[r + down][c].equals("^")) down++;
                                if (right > 1 || down > 1) t.mergeCells(r, r + down - 1, c, c + right - 1);
                            }
                        }
                    }
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    ppt.write(out);
                    return out.toByteArray();
                }
            }

            @Override
            WorkspaceTemplateFiller.Result fill(byte[] template, List<Replacement> replacements, List<TableEdit> edits) throws IOException {
                return WorkspaceTemplateFiller.fillPptx(template, replacements, edits);
            }

            @Override
            String[][] read(byte[] bytes) throws IOException {
                try (XMLSlideShow ppt = new XMLSlideShow(new ByteArrayInputStream(bytes))) {
                    XSLFTable t = table(ppt);
                    CTTable ct = t.getCTTable();
                    int width = ct.getTblGrid().sizeOfGridColArray();
                    String[][] rows = new String[ct.sizeOfTrArray()][width];
                    String[][] covered = new String[rows.length][width];
                    for (int r = 0; r < rows.length; r++) {
                        assertThat(ct.getTrArray(r).sizeOfTcArray()).as("행의 칸이 격자를 채운다").isEqualTo(width);
                        for (int c = 0; c < width; c++) {
                            CTTableCell tc = ct.getTrArray(r).getTcArray(c);
                            assertThat(tc.getHMerge() ? ">" : tc.getVMerge() ? "^" : null).as("병합이 덮는 자리 " + r + "," + c).isEqualTo(covered[r][c]);
                            if (covered[r][c] != null) {
                                rows[r][c] = covered[r][c];
                                continue;
                            }
                            rows[r][c] = t.getCell(r, c).getText();
                            for (int y = 0; y < Math.max(1, tc.getRowSpan()); y++) {
                                for (int x = 0; x < Math.max(1, tc.getGridSpan()); x++) if (x + y > 0) covered[r + y][c + x] = x > 0 ? ">" : "^";
                            }
                        }
                    }
                    return rows;
                }
            }

            @Override
            boolean boldAt(byte[] bytes, int row, int column) throws IOException {
                try (XMLSlideShow ppt = new XMLSlideShow(new ByteArrayInputStream(bytes))) {
                    return table(ppt).getCell(row, column).getTextParagraphs().get(0).getTextRuns().get(0).isBold();
                }
            }

            @Override
            long width(byte[] bytes) throws IOException {
                try (XMLSlideShow ppt = new XMLSlideShow(new ByteArrayInputStream(bytes))) {
                    return table(ppt).getCTTable().getTblGrid().getGridColList().stream().mapToLong(c -> Long.parseLong(c.getW().toString())).sum();
                }
            }

            private XSLFTable table(XMLSlideShow ppt) {
                return (XSLFTable) ppt.getSlides().get(0).getShapes().get(0);
            }
        },
        HWPX {
            @Override
            byte[] make(String[][] cells) throws IOException {
                StringBuilder t = new StringBuilder("<hp:tbl rowCnt=\"" + cells.length + "\" colCnt=\"" + cells[0].length + "\"><hp:sz width=\"0\" height=\"0\"/>");
                for (int r = 0; r < cells.length; r++) {
                    t.append("<hp:tr>");
                    for (int c = 0; c < cells[r].length; c++) {
                        if (cells[r][c].equals("^") || cells[r][c].equals(">")) continue;
                        int right = 1;
                        while (c + right < cells[r].length && cells[r][c + right].equals(">")) right++;
                        int down = 1;
                        while (r + down < cells.length && cells[r + down][c].equals("^")) down++;
                        long wide = 0;
                        for (int x = c; x < c + right; x++) wide += 5000 + 700 * x;
                        t.append("<hp:tc name=\"\" header=\"0\"><hp:subList>").append(HwpxTemplateTest.paragraph(r < 2 ? 1 : 0, cells[r][c])).append("</hp:subList>")
                                .append("<hp:cellAddr colAddr=\"" + c + "\" rowAddr=\"" + r + "\"/><hp:cellSpan colSpan=\"" + right + "\" rowSpan=\"" + down + "\"/>")
                                .append("<hp:cellSz width=\"" + wide + "\" height=\"" + 1000 * down + "\"/></hp:tc>");
                    }
                    t.append("</hp:tr>");
                }
                return HwpxTemplateTest.hwpx("<hp:p><hp:run charPrIDRef=\"0\">" + t + "</hp:tbl></hp:run></hp:p>");
            }

            @Override
            WorkspaceTemplateFiller.Result fill(byte[] template, List<Replacement> replacements, List<TableEdit> edits) throws IOException {
                return WorkspaceTemplateFiller.fillHwpx(template, replacements, edits);
            }

            @Override
            String[][] read(byte[] bytes) throws IOException {
                Element table = table(bytes);
                int width = Integer.parseInt(table.getAttribute("colCnt"));
                NodeList lines = table.getElementsByTagNameNS("*", "tr");
                assertThat(table.getAttribute("rowCnt")).isEqualTo(String.valueOf(lines.getLength()));
                String[][] rows = new String[lines.getLength()][width];
                for (int r = 0; r < rows.length; r++) {
                    int last = -1;
                    for (Node n = lines.item(r).getFirstChild(); n != null; n = n.getNextSibling()) {
                        Element tc = (Element) n;
                        int c = number(tc, "cellAddr", "colAddr");
                        assertThat(c).as("칸이 왼쪽부터 선다").isGreaterThan(last);
                        last = c;
                        assertThat(number(tc, "cellAddr", "rowAddr")).isEqualTo(r);
                        for (int y = 0; y < number(tc, "cellSpan", "rowSpan"); y++) {
                            for (int x = 0; x < number(tc, "cellSpan", "colSpan"); x++) {
                                assertThat(rows[r + y][c + x]).as("자리 하나에 칸 하나 " + (r + y) + "," + (c + x)).isNull();
                                rows[r + y][c + x] = x > 0 ? ">" : y > 0 ? "^" : HwpxTemplateTest.textOf(tc);
                            }
                        }
                    }
                }
                for (String[] row : rows) assertThat(row).as("행의 칸이 격자를 채운다").doesNotContainNull();
                return rows;
            }

            @Override
            boolean boldAt(byte[] bytes, int row, int column) throws IOException {
                NodeList cells = table(bytes).getElementsByTagNameNS("*", "tc");
                for (int i = 0; i < cells.getLength(); i++) {
                    Element tc = (Element) cells.item(i);
                    if (number(tc, "cellAddr", "rowAddr") == row && number(tc, "cellAddr", "colAddr") == column) return number(tc, "run", "charPrIDRef") == 1;
                }
                throw new AssertionError("no cell at " + row + "," + column);
            }

            @Override
            long width(byte[] bytes) throws IOException {
                NodeList cells = table(bytes).getElementsByTagNameNS("*", "tc");
                long wide = 0;
                for (int i = 0; i < cells.getLength(); i++) {
                    if (number((Element) cells.item(i), "cellAddr", "rowAddr") == 0) wide += number((Element) cells.item(i), "cellSz", "width");
                }
                return wide;
            }

            private Element table(byte[] bytes) throws IOException {
                return (Element) HwpxTemplateTest.section(bytes).getElementsByTagNameNS("*", "tbl").item(0);
            }

            private int number(Element in, String name, String attribute) {
                return Integer.parseInt(((Element) in.getElementsByTagNameNS("*", name).item(0)).getAttribute(attribute));
            }
        };

        abstract byte[] make(String[][] cells) throws IOException;

        abstract WorkspaceTemplateFiller.Result fill(byte[] template, List<Replacement> replacements, List<TableEdit> edits) throws IOException;

        abstract String[][] read(byte[] bytes) throws IOException;

        abstract boolean boldAt(byte[] bytes, int row, int column) throws IOException;

        abstract long width(byte[] bytes) throws IOException;

        WorkspaceTemplateFiller.Result fill(String[][] cells, List<Replacement> replacements, List<TableEdit> edits) throws IOException {
            return fill(make(cells), replacements, edits);
        }
    }
}
