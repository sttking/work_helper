package com.daquv.quviagent.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import com.daquv.quviagent.workspace.WriteFileArgs.Replacement;
import com.daquv.quviagent.workspace.WriteFileArgs.TableEdit;
import com.daquv.quviagent.workspace.fileextract.FileTextExtractor;
import com.daquv.quviagent.workspace.fileextract.SafeXml;

/**
 * invariant — a Hangul document changed from a template differs from it only in the text that was changed: every other part is there
 * byte for byte, and no line position worked out for the old text stays under the new one.
 *
 * Rule: SBX-I29
 */
class HwpxTemplateTest {

    private static final byte[] PICTURE = {(byte) 0x89, 'P', 'N', 'G', 1, 2, 3};
    private static final String LAYOUT = "<hp:linesegarray><hp:lineseg textpos=\"0\"/></hp:linesegarray>";

    static String paragraph(int format, String text) {
        return "<hp:p id=\"0\"><hp:run charPrIDRef=\"" + format + "\"><hp:t>" + text + "</hp:t></hp:run>" + LAYOUT + "</hp:p>";
    }

    static byte[] hwpx(String body) throws IOException {
        return hwpx(body, "<odf:manifest/>");
    }

    private static byte[] hwpx(String body, String manifest) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            byte[] type = "application/hwp+zip".getBytes(StandardCharsets.UTF_8);
            ZipEntry first = new ZipEntry("mimetype");
            first.setMethod(ZipEntry.STORED);
            first.setSize(type.length);
            CRC32 crc = new CRC32();
            crc.update(type);
            first.setCrc(crc.getValue());
            zip.putNextEntry(first);
            zip.write(type);
            Map<String, byte[]> parts = new LinkedHashMap<>();
            parts.put("Contents/header.xml", "<head  odd = 'kept'/>".getBytes(StandardCharsets.UTF_8));
            parts.put("Contents/section0.xml", ("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\" ?><hs:sec xmlns:hs=\"http://www.hancom.co.kr/hwpml/2011/section\" xmlns:hp=\""
                    + HwpxTemplate.HP + "\">" + body + "</hs:sec>").getBytes(StandardCharsets.UTF_8));
            parts.put("BinData/image1.png", PICTURE);
            parts.put("Preview/PrvText.txt", "옛 담당자".getBytes(StandardCharsets.UTF_8));
            parts.put("META-INF/manifest.xml", manifest.getBytes(StandardCharsets.UTF_8));
            for (Map.Entry<String, byte[]> part : parts.entrySet()) {
                zip.putNextEntry(new ZipEntry(part.getKey()));
                zip.write(part.getValue());
            }
        }
        return out.toByteArray();
    }

    private static Map<String, byte[]> parts(byte[] hwpx) throws IOException {
        Map<String, byte[]> out = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(hwpx))) {
            for (ZipEntry e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) out.put(e.getName(), zip.readAllBytes());
        }
        return out;
    }

    static Document section(byte[] hwpx) throws IOException {
        try {
            return SafeXml.documentBuilderFactory().newDocumentBuilder().parse(new ByteArrayInputStream(parts(hwpx).get("Contents/section0.xml")));
        } catch (Exception e) {
            throw new IOException(e);
        }
    }

    /** 줄바꿈 요소를 줄바꿈으로 읽은 글. */
    static String textOf(Element in) {
        StringBuilder out = new StringBuilder();
        NodeList texts = in.getElementsByTagNameNS(HwpxTemplate.HP, "t");
        for (int i = 0; i < texts.getLength(); i++) {
            for (Node n = texts.item(i).getFirstChild(); n != null; n = n.getNextSibling()) {
                out.append("lineBreak".equals(n.getLocalName()) ? "\n" : n.getTextContent());
            }
        }
        return out.toString();
    }

    @Test
    void onlyTheChangedTextDiffers_andItsOldLinePositionsAreGone() throws IOException {
        String split = "<hp:p id=\"1\"><hp:run charPrIDRef=\"3\"><hp:t>담당: 옛 담</hp:t></hp:run><hp:run charPrIDRef=\"4\"><hp:t>당자 님</hp:t></hp:run>" + LAYOUT + "</hp:p>";
        String table = "<hp:p id=\"2\"><hp:run charPrIDRef=\"0\"><hp:tbl rowCnt=\"1\" colCnt=\"1\"><hp:tr><hp:tc><hp:subList>" + paragraph(0, "옛 담당자")
                + "</hp:subList><hp:cellAddr colAddr=\"0\" rowAddr=\"0\"/><hp:cellSpan colSpan=\"1\" rowSpan=\"1\"/></hp:tc></hp:tr></hp:tbl></hp:run>" + LAYOUT + "</hp:p>";
        byte[] template = hwpx(paragraph(0, "그대로 &amp; 둔다") + split + table);

        WorkspaceTemplateFiller.Result r = WorkspaceTemplateFiller.fillHwpx(template,
                List.of(new Replacement("옛 담당자", "새 <담당>\n둘째 줄"), new Replacement("없는 글", "x")), null);

        Map<String, byte[]> before = parts(template);
        Map<String, byte[]> after = parts(r.bytes());
        assertThat(after.keySet()).containsExactlyElementsOf(before.keySet());
        for (String same : List.of("mimetype", "Contents/header.xml", "BinData/image1.png", "META-INF/manifest.xml")) {
            assertThat(after.get(same)).as(same).isEqualTo(before.get(same));
        }
        assertThat(new String(r.bytes(), 30, 27, StandardCharsets.US_ASCII)).as("the kind stands unpacked at the head").isEqualTo("mimetypeapplication/hwp+zip");
        assertThat(new String(after.get("Preview/PrvText.txt"), StandardCharsets.UTF_8)).contains("새 <담당>").doesNotContain("옛 담당자");

        Document now = section(r.bytes());
        assertThat(textOf(now.getDocumentElement())).isEqualTo("그대로 & 둔다담당: 새 <담당>\n둘째 줄 님새 <담당>\n둘째 줄");
        NodeList runs = now.getElementsByTagNameNS(HwpxTemplate.HP, "run");
        assertThat(((Element) runs.item(2)).getAttribute("charPrIDRef")).as("the rest of the paragraph keeps its look").isEqualTo("4");
        assertThat(now.getElementsByTagNameNS(HwpxTemplate.HP, "linesegarray").getLength()).as("the untouched paragraph keeps its own").isEqualTo(1);
        assertThat(r.report().get("notFound")).isEqualTo(List.of("없는 글"));
        assertThat(new FileTextExtractor().extract("a.hwpx", r.bytes()).text()).contains("그대로 & 둔다");
    }

    @Test
    void aLockedDocumentAndACellWithAPictureAreRefused() throws IOException {
        byte[] locked = hwpx(paragraph(0, "글"), "<odf:manifest><odf:encryption-data/></odf:manifest>");
        assertThatThrownBy(() -> WorkspaceTemplateFiller.fillHwpx(locked, List.of(new Replacement("글", "x")), null)).hasMessageContaining("password");
        byte[] pictured = hwpx("<hp:p><hp:run><hp:tbl><hp:tr><hp:tc><hp:subList><hp:p><hp:run><hp:t>도장</hp:t><hp:pic/></hp:run></hp:p></hp:subList>"
                + "<hp:cellAddr colAddr=\"0\" rowAddr=\"0\"/></hp:tc></hp:tr></hp:tbl></hp:run></hp:p>");
        assertThatThrownBy(() -> WorkspaceTemplateFiller.fillHwpx(pictured, null, List.of(new TableEdit("set_cell", "도장", null, null, null, null, null, "x"))))
                .hasMessageContaining("a picture");
        assertThatThrownBy(() -> WorkspaceTemplateFiller.fillHwpx("not a zip".getBytes(StandardCharsets.UTF_8), List.of(new Replacement("a", "b")), null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining(".hwpx");
    }
}
