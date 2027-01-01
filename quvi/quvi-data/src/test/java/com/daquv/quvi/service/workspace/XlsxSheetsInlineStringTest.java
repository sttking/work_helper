package com.daquv.quvi.service.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Purpose: incident — 2026-11-03 (#2758): 서식 run 이 여럿인 inline 문자열 셀이 마지막 run 만 남아 값이 조용히 잘려 읽혔다.
 */
class XlsxSheetsInlineStringTest {

    private static final String SHEET_XML = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <sheetData>
                <row r="1">
                  <c r="A1" t="inlineStr"><is><r><t>Acme </t></r><r><rPr><b/></rPr><t>Korea</t></r></is></c>
                  <c r="B1" t="inlineStr">
                    <is>
                      <t>plain</t>
                    </is>
                  </c>
                  <c r="C1" t="inlineStr"><is><r><t>東京</t></r><rPh sb="0" eb="2"><t>トウキョウ</t></rPh></is></c>
                </row>
              </sheetData>
            </worksheet>
            """;

    @Test
    void inlineStringKeepsEveryRunAndOnlyTheRuns(@TempDir Path dir) throws Exception {
        Path xlsx = Files.write(dir.resolve("inline.xlsx"), withSheetXml(emptyWorkbook(), SHEET_XML));

        List<List<String>> rows = new ArrayList<>();
        XlsxSheets.forEachSheet(xlsx, (name, feed) -> feed.forEachRow(values -> rows.add(values)));

        assertThat(rows).containsExactly(List.of("Acme Korea", "plain", "東京"));
    }

    private static byte[] emptyWorkbook() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            wb.createSheet("s");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            return out.toByteArray();
        }
    }

    private static byte[] withSheetXml(byte[] xlsx, String sheetXml) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(xlsx));
                ZipOutputStream zip = new ZipOutputStream(out)) {
            ZipEntry e;
            while ((e = in.getNextEntry()) != null) {
                byte[] body = in.readAllBytes();
                if (e.getName().equals("xl/worksheets/sheet1.xml")) {
                    body = sheetXml.strip().getBytes(StandardCharsets.UTF_8);
                }
                zip.putNextEntry(new ZipEntry(e.getName()));
                zip.write(body);
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }
}
