package com.daquv.quvi.service.workspace;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;

import org.apache.poi.xwpf.usermodel.ParagraphAlignment;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;

import com.daquv.quvi.agent.common.tool.workspace.WriteFileArgs.Block;

/**
 * agent 가 넘긴 블록 → docx 바이트. 제목·글머리는 문서 스타일(Heading1 …)이나 번호 매기기 정의에 기대지 않고 글자 크기·굵기와
 * 접두 기호로 그린다 — 새 문서에는 그 스타일이 없어, 이름만 붙이면 보통 글로 나온다.
 */
public final class WorkspaceDocxWriter {

    private static final int[] HEADING_POINTS = {0, 20, 16, 14};

    private WorkspaceDocxWriter() {}

    public static byte[] write(List<Block> blocks) throws IOException {
        if (blocks == null || blocks.isEmpty()) {
            throw new IllegalArgumentException("blocks is empty — give at least one block");
        }
        try (XWPFDocument doc = new XWPFDocument()) {
            for (int i = 0; i < blocks.size(); i++) {
                Block b = blocks.get(i);
                if (b == null || b.kind() == null) {
                    throw new IllegalArgumentException("blocks[" + i + "] needs a kind");
                }
                switch (b.kind()) {
                    case "heading" -> heading(doc, b, i);
                    case "paragraph" -> paragraph(doc, b, i);
                    case "bullets" -> bullets(doc, b, i);
                    case "table" -> table(doc, b, i);
                    default -> throw new IllegalArgumentException("blocks[" + i + "].kind '" + b.kind()
                            + "' is not one of heading, paragraph, bullets, table");
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream(1 << 14);
            doc.write(out);
            return out.toByteArray();
        }
    }

    private static void heading(XWPFDocument doc, Block b, int i) {
        String text = required(b.text(), "blocks[" + i + "] heading needs text");
        int level = b.level() == null ? 1 : Math.max(1, Math.min(3, b.level()));
        XWPFRun run = doc.createParagraph().createRun();
        run.setText(text);
        run.setBold(true);
        run.setFontSize(HEADING_POINTS[level]);
    }

    private static void paragraph(XWPFDocument doc, Block b, int i) {
        doc.createParagraph().createRun().setText(required(b.text(), "blocks[" + i + "] paragraph needs text"));
    }

    private static void bullets(XWPFDocument doc, Block b, int i) {
        if (b.items() == null || b.items().isEmpty()) {
            throw new IllegalArgumentException("blocks[" + i + "] bullets needs items");
        }
        for (String item : b.items()) {
            XWPFParagraph p = doc.createParagraph();
            p.setIndentationLeft(360);
            p.setIndentationHanging(240);
            p.createRun().setText("• " + (item == null ? "" : item));
        }
    }

    private static void table(XWPFDocument doc, Block b, int i) {
        List<String> columns = b.columns() == null ? List.of() : b.columns();
        List<List<Object>> rows = b.rows() == null ? List.of() : b.rows();
        int width = Math.max(columns.size(), rows.stream().mapToInt(r -> r == null ? 0 : r.size()).max().orElse(0));
        if (width == 0) {
            throw new IllegalArgumentException("blocks[" + i + "] table needs columns or rows");
        }
        int height = rows.size() + (columns.isEmpty() ? 0 : 1);
        XWPFTable table = doc.createTable(height, width);
        table.setInsideHBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, "999999");
        table.setInsideVBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, "999999");
        table.setTopBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, "999999");
        table.setBottomBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, "999999");
        table.setLeftBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, "999999");
        table.setRightBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, "999999");
        int r = 0;
        if (!columns.isEmpty()) {
            XWPFTableRow header = table.getRow(r++);
            for (int c = 0; c < columns.size(); c++) {
                XWPFRun run = header.getCell(c).getParagraphArray(0).createRun();
                run.setText(columns.get(c) == null ? "" : columns.get(c));
                run.setBold(true);
            }
        }
        for (List<Object> values : rows) {
            XWPFTableRow row = table.getRow(r++);
            if (values == null) continue;
            for (int c = 0; c < values.size(); c++) {
                Object v = values.get(c);
                XWPFParagraph p = row.getCell(c).getParagraphArray(0);
                p.createRun().setText(v == null ? "" : String.valueOf(v));
                if (v instanceof Number) {
                    p.setAlignment(ParagraphAlignment.RIGHT);
                }
            }
        }
        doc.createParagraph();
    }

    private static String required(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
        return value;
    }
}
