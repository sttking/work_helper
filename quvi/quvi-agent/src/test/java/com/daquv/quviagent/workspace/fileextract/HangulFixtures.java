package com.daquv.quviagent.workspace.fileextract;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.apache.poi.poifs.filesystem.POIFSFileSystem;

/** 한글 문서를 그 자리에서 만든다. hwp 는 레코드(단계·종류·내용)를, hwpx 는 본문 XML 을 그대로 적는다. */
public final class HangulFixtures {

    static final int COMPRESSED = 1;
    private static final char TABLE_AT = 11;
    private static final char ASIDE_AT = 16;

    private HangulFixtures() {
    }

    /** 머리말, 문단, 합친 칸이 있는 표, 칸 하나짜리 표가 든 문서. */
    static byte[] hwpReport() throws IOException {
        return hwp(COMPRESSED, reportBody().bytes());
    }

    static byte[] hwp(int flags, byte[] body) throws IOException {
        byte[] header = new byte[256];
        byte[] signature = "HWP Document File".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(signature, 0, header, 0, signature.length);
        ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN).putInt(32, 0x05000300).putInt(36, flags);
        try (POIFSFileSystem fs = new POIFSFileSystem()) {
            fs.createDocument(new ByteArrayInputStream(header), "FileHeader");
            byte[] stored = (flags & COMPRESSED) != 0 ? deflate(body) : body;
            fs.getRoot().createDirectory("BodyText").createDocument("Section0", new ByteArrayInputStream(stored));
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            fs.writeFilesystem(out);
            return out.toByteArray();
        }
    }

    /** 풀면 {@code inflated} 바이트가 되는 본문 — 문서로 뜻은 없다. */
    static byte[] hwpInflatingTo(int inflated) throws IOException {
        return hwp(COMPRESSED, new byte[inflated]);
    }

    private static Records reportBody() {
        Records r = new Records();
        r.paragraph(0, ASIDE_AT, "분기 보고");
        r.control(1, "head").list(2, 0, 0).paragraph(2, (char) 0, "대외비");
        r.paragraph(0, TABLE_AT, "");
        r.control(1, "tbl ").table(2);
        r.list(2, 0, 0).paragraph(2, (char) 0, "구분");
        r.list(2, 0, 1).paragraph(2, (char) 0, "2026년");
        r.list(2, 1, 0).paragraph(2, (char) 0, "");
        r.list(2, 1, 1).paragraph(2, (char) 0, "1분기");
        r.list(2, 1, 2).paragraph(2, (char) 0, "2분기");
        r.list(2, 2, 0).paragraph(2, (char) 0, "매출").paragraph(2, (char) 0, "(억원)");
        r.list(2, 2, 1).paragraph(2, (char) 0, "10|20");
        r.list(2, 2, 2).paragraph(2, (char) 0, "30");
        r.paragraph(0, TABLE_AT, "");
        r.control(1, "tbl ").table(2).list(2, 0, 0).paragraph(2, (char) 0, "담당 부서가 확인한다");
        return r;
    }

    /** {@link #hwpReport()} 와 같은 내용. */
    public static byte[] hwpxReport() throws IOException {
        return hwpx(section("""
                <hp:p><hp:run><hp:ctrl><hp:header><hp:subList><hp:p><hp:run><hp:t>대외비</hp:t></hp:run></hp:p>\
                </hp:subList></hp:header></hp:ctrl><hp:t>분기 보고</hp:t></hp:run></hp:p>
                <hp:p><hp:run><hp:tbl>
                <hp:tr>%s%s</hp:tr><hp:tr>%s%s%s</hp:tr><hp:tr>%s%s%s</hp:tr>
                </hp:tbl><hp:t/></hp:run></hp:p>
                <hp:p><hp:run><hp:tbl><hp:shapeComment>표입니다.</hp:shapeComment><hp:tr>%s</hp:tr></hp:tbl></hp:run></hp:p>
                """.formatted(cell(0, 0, "구분"), cell(0, 1, "2026년"), cell(1, 0, ""), cell(1, 1, "1분기"),
                cell(1, 2, "2분기"), cell(2, 0, "매출", "(억원)"), cell(2, 1, "10|20"), cell(2, 2, "30"),
                cell(0, 0, "담당 부서가 확인한다"))), null);
    }

    static String section(String paragraphs) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?><hs:sec xmlns:hs=\"http://www.hancom.co.kr/hwpml/2011/section\" "
                + "xmlns:hp=\"http://www.hancom.co.kr/hwpml/2011/paragraph\">" + paragraphs + "</hs:sec>";
    }

    /** @param manifest {@code META-INF/manifest.xml} 의 내용, 없으면 null */
    static byte[] hwpx(String section, String manifest) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            put(zip, "mimetype", "application/hwp+zip");
            if (manifest != null) {
                put(zip, "META-INF/manifest.xml", manifest);
            }
            put(zip, "Contents/section0.xml", section);
        }
        return out.toByteArray();
    }

    private static void put(ZipOutputStream zip, String name, String text) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(text.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static String cell(int row, int column, String... paragraphs) {
        StringBuilder said = new StringBuilder("<hp:tc><hp:subList>");
        for (String p : paragraphs) {
            said.append("<hp:p><hp:run><hp:t>").append(p).append("</hp:t></hp:run></hp:p>");
        }
        return said + "</hp:subList><hp:cellAddr colAddr=\"" + column + "\" rowAddr=\"" + row + "\"/></hp:tc>";
    }

    private static byte[] deflate(byte[] body) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Deflater raw = new Deflater(Deflater.BEST_COMPRESSION, true);
        try (DeflaterOutputStream deflated = new DeflaterOutputStream(out, raw)) {
            deflated.write(body);
        } finally {
            raw.end();
        }
        return out.toByteArray();
    }

    /** 본문 레코드를 차례로 쌓는다 — 첫 인자가 단계다. */
    static final class Records {
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();

        /** @param holds 문단 앞머리에 놓인 개체의 제어 문자, 없으면 0 */
        Records paragraph(int level, char holds, String text) {
            record(level, 0x42, new byte[22]);
            StringBuilder chars = new StringBuilder();
            if (holds != 0) {
                chars.append(holds).append("\0".repeat(6)).append(holds);
            }
            return record(level + 1, 0x43, chars.append(text).append('\r').toString().getBytes(StandardCharsets.UTF_16LE));
        }

        Records control(int level, String id) {
            byte[] reversed = new StringBuilder(id).reverse().toString().getBytes(StandardCharsets.US_ASCII);
            return record(level, 0x47, reversed);
        }

        Records table(int level) {
            return record(level, 0x4D, new byte[18]);
        }

        Records list(int level, int row, int column) {
            return record(level, 0x48, ByteBuffer.allocate(34).order(ByteOrder.LITTLE_ENDIAN)
                    .putShort(8, (short) column).putShort(10, (short) row).array());
        }

        private Records record(int level, int tag, byte[] data) {
            out.writeBytes(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
                    .putInt(tag | level << 10 | data.length << 20).array());
            out.writeBytes(data);
            return this;
        }

        byte[] bytes() {
            return out.toByteArray();
        }
    }
}
