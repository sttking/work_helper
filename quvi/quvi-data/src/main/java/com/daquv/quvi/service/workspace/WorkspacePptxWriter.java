package com.daquv.quvi.service.workspace;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.geom.Rectangle2D;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;

import org.apache.poi.sl.usermodel.TextParagraph;
import org.apache.poi.sl.usermodel.Placeholder;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFNotes;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTable;
import org.apache.poi.xslf.usermodel.XSLFTableCell;
import org.apache.poi.xslf.usermodel.XSLFTableRow;
import org.apache.poi.xslf.usermodel.XSLFTextBox;
import org.apache.poi.xslf.usermodel.XSLFTextParagraph;
import org.apache.poi.xslf.usermodel.XSLFTextRun;
import org.apache.poi.xslf.usermodel.XSLFTextShape;

import com.daquv.quvi.agent.common.tool.workspace.WriteFileArgs.Slide;

/**
 * agent 가 넘긴 슬라이드 → pptx 바이트. 슬라이드마다 제목 · 글머리 · 표를 위에서 아래로 쌓는다(16:9). 레이아웃 템플릿이 없는
 * 새 파일이라 자리표시자를 쓰지 않고 글상자로 그린다.
 */
public final class WorkspacePptxWriter {

    private static final double WIDTH = 960;
    private static final double HEIGHT = 540;
    private static final double MARGIN = 48;

    private WorkspacePptxWriter() {}

    public static byte[] write(List<Slide> slides) throws IOException {
        if (slides == null || slides.isEmpty()) {
            throw new IllegalArgumentException("slides is empty — give at least one slide");
        }
        try (XMLSlideShow ppt = new XMLSlideShow()) {
            ppt.setPageSize(new Dimension((int) WIDTH, (int) HEIGHT));
            for (int i = 0; i < slides.size(); i++) {
                Slide s = slides.get(i);
                if (s == null || s.title() == null || s.title().isBlank()) {
                    throw new IllegalArgumentException("slides[" + i + "] needs a title");
                }
                XSLFSlide slide = ppt.createSlide();
                double y = MARGIN;
                y = title(slide, s.title(), y);
                if (s.bullets() != null && !s.bullets().isEmpty()) {
                    y = bullets(slide, s.bullets(), y);
                }
                if (s.rows() != null && !s.rows().isEmpty() || s.columns() != null && !s.columns().isEmpty()) {
                    table(slide, s, y, i);
                }
                if (s.notes() != null && !s.notes().isBlank()) {
                    notes(ppt, slide, s.notes());
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream(1 << 14);
            ppt.write(out);
            return out.toByteArray();
        }
    }

    private static double title(XSLFSlide slide, String text, double y) {
        XSLFTextBox box = slide.createTextBox();
        box.setAnchor(new Rectangle2D.Double(MARGIN, y, WIDTH - 2 * MARGIN, 56));
        XSLFTextRun run = box.addNewTextParagraph().addNewTextRun();
        run.setText(text);
        run.setFontSize(30.0);
        run.setBold(true);
        return y + 64;
    }

    private static double bullets(XSLFSlide slide, List<String> items, double y) {
        double height = 34.0 * items.size() + 8;
        XSLFTextBox box = slide.createTextBox();
        box.setAnchor(new Rectangle2D.Double(MARGIN, y, WIDTH - 2 * MARGIN, height));
        for (String item : items) {
            XSLFTextParagraph p = box.addNewTextParagraph();
            p.setBullet(true);
            p.setIndent(-20.0);
            p.setLeftMargin(24.0);
            XSLFTextRun run = p.addNewTextRun();
            run.setText(item == null ? "" : item);
            run.setFontSize(20.0);
        }
        return y + height + 8;
    }

    private static void table(XSLFSlide slide, Slide s, double y, int index) {
        List<String> columns = s.columns() == null ? List.of() : s.columns();
        List<List<Object>> rows = s.rows() == null ? List.of() : s.rows();
        int width = Math.max(columns.size(), rows.stream().mapToInt(r -> r == null ? 0 : r.size()).max().orElse(0));
        if (width == 0) {
            throw new IllegalArgumentException("slides[" + index + "] table needs columns or rows");
        }
        XSLFTable table = slide.createTable();
        table.setAnchor(new Rectangle2D.Double(MARGIN, y, WIDTH - 2 * MARGIN, 28.0 * (rows.size() + 1)));
        if (!columns.isEmpty()) {
            XSLFTableRow header = table.addRow();
            header.setHeight(28);
            for (int c = 0; c < width; c++) {
                cell(header, c < columns.size() ? columns.get(c) : "", true);
            }
        }
        for (List<Object> values : rows) {
            XSLFTableRow row = table.addRow();
            row.setHeight(28);
            for (int c = 0; c < width; c++) {
                Object v = values != null && c < values.size() ? values.get(c) : null;
                cell(row, v == null ? "" : String.valueOf(v), false);
            }
        }
        for (int c = 0; c < width; c++) {
            table.setColumnWidth(c, (WIDTH - 2 * MARGIN) / width);
        }
    }

    private static void cell(XSLFTableRow row, String text, boolean header) {
        XSLFTableCell cell = row.addCell();
        XSLFTextParagraph p = cell.addNewTextParagraph();
        p.setTextAlign(TextParagraph.TextAlign.LEFT);
        XSLFTextRun run = p.addNewTextRun();
        run.setText(text == null ? "" : text);
        run.setFontSize(14.0);
        run.setBold(header);
        if (header) {
            cell.setFillColor(new Color(0xE8, 0xE8, 0xE8));
        }
    }

    private static void notes(XMLSlideShow ppt, XSLFSlide slide, String text) {
        XSLFNotes notes = ppt.getNotesSlide(slide);
        for (XSLFTextShape placeholder : notes.getPlaceholders()) {
            if (placeholder.getTextType() == Placeholder.BODY) {
                placeholder.setText(text);
                return;
            }
        }
    }
}
