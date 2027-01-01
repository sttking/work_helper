package com.daquv.quvi.service.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Purpose: invariant — xlsx 에서 POI 가 힙에 쥐거나 DOM 으로 펼치는 part 는 풀린 크기 상한을 넘으면 열지 않는다. 압축비
 * 안에 든 큰 shared strings 도 힙을 먹고, 시트 자리로 옮겨도 상한을 피하지 못한다. SAX 로 흘리는 시트와 POI 가 열지 않는
 * part(pivotCache·embeddings)는 상한 밖이다.
 */
class XlsxSheetsPartLimitTest {

    private static final long CAP = 8_192;

    @Test
    void sharedStringsOverTheCapAreNotOpened(@TempDir Path dir) throws Exception {
        Path xlsx = Files.write(dir.resolve("strings.xlsx"), workbook(500, true));
        List<List<String>> rows = new ArrayList<>();

        assertThatThrownBy(() -> XlsxSheets.forEachSheet(xlsx,
                (name, feed) -> feed.forEachRow(values -> rows.add(values)), CAP))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("xl/sharedStrings.xml")
                .hasMessageContaining("inflates past " + CAP + " bytes");
        assertThat(rows).isEmpty();
    }

    @Test
    void sheetPartOverTheCapIsStillRead(@TempDir Path dir) throws Exception {
        Path xlsx = Files.write(dir.resolve("numbers.xlsx"), workbook(2_000, false));
        List<List<String>> rows = new ArrayList<>();

        XlsxSheets.forEachSheet(xlsx, (name, feed) -> feed.forEachRow(values -> rows.add(values)), CAP);

        assertThat(rows).hasSize(2_000);
    }

    @Test
    void partsPoiNeverOpensAreNotCapped(@TempDir Path dir) throws Exception {
        byte[] big = new byte[(int) CAP * 4];
        new Random(1).nextBytes(big); // 압축비 검사(ZipBombGuard)에 걸리지 않게
        byte[] withParts = rewrite(workbook(10, true), Map.of(), Map.of(
                "[Content_Types].xml", new String[] {"</Types>",
                        "<Override PartName=\"/xl/pivotCache/pivotCacheRecords1.xml\" ContentType=\""
                                + "application/vnd.openxmlformats-officedocument.spreadsheetml.pivotCacheRecords+xml\"/>"
                                + "<Default Extension=\"bin\" ContentType=\""
                                + "application/vnd.openxmlformats-officedocument.oleObject\"/></Types>"}),
                Map.of("xl/pivotCache/pivotCacheRecords1.xml", big, "xl/embeddings/oleObject1.bin", big));
        Path xlsx = Files.write(dir.resolve("parts.xlsx"), withParts);
        List<List<String>> rows = new ArrayList<>();

        XlsxSheets.forEachSheet(xlsx, (name, feed) -> feed.forEachRow(values -> rows.add(values)), CAP);

        assertThat(rows).hasSize(10);
        assertThat(rows.get(0)).containsExactly("distinct shared string 0");
    }

    @Test
    void sharedStringsMovedWhereSheetsGoAreNotOpened(@TempDir Path dir) throws Exception {
        byte[] moved = rewrite(workbook(500, true), Map.of(
                "xl/sharedStrings.xml", "xl/worksheets/strings.xml"), Map.of(
                "[Content_Types].xml", new String[] {"/xl/sharedStrings.xml", "/xl/worksheets/strings.xml"},
                "xl/_rels/workbook.xml.rels", new String[] {"\"sharedStrings.xml\"", "\"worksheets/strings.xml\""}),
                Map.of());
        Path xlsx = Files.write(dir.resolve("moved.xlsx"), moved);

        assertThatThrownBy(() -> XlsxSheets.forEachSheet(xlsx, (name, feed) -> feed.forEachRow(v -> { }), CAP))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("xl/worksheets/strings.xml");
    }

    private static byte[] workbook(int rows, boolean text) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            Sheet sheet = wb.createSheet("s");
            for (int i = 0; i < rows; i++) {
                if (text) {
                    sheet.createRow(i).createCell(0).setCellValue("distinct shared string " + i);
                } else {
                    sheet.createRow(i).createCell(0).setCellValue(i);
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            return out.toByteArray();
        }
    }

    private static byte[] rewrite(byte[] xlsx, Map<String, String> renames, Map<String, String[]> edits,
            Map<String, byte[]> additions) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(xlsx));
                ZipOutputStream zip = new ZipOutputStream(out)) {
            for (ZipEntry e = in.getNextEntry(); e != null; e = in.getNextEntry()) {
                byte[] body = in.readAllBytes();
                String[] edit = edits.get(e.getName());
                if (edit != null) {
                    String xml = new String(body, StandardCharsets.UTF_8);
                    assertThat(xml).as(e.getName()).contains(edit[0]);
                    body = xml.replace(edit[0], edit[1]).getBytes(StandardCharsets.UTF_8);
                }
                zip.putNextEntry(new ZipEntry(renames.getOrDefault(e.getName(), e.getName())));
                zip.write(body);
                zip.closeEntry();
            }
            for (Map.Entry<String, byte[]> added : additions.entrySet()) {
                zip.putNextEntry(new ZipEntry(added.getKey()));
                zip.write(added.getValue());
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }
}
