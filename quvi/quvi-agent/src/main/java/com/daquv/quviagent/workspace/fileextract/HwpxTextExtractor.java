package com.daquv.quviagent.workspace.fileextract;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import javax.xml.parsers.ParserConfigurationException;

import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipFile;
import org.apache.commons.compress.utils.SeekableInMemoryByteChannel;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

/** hwpx(OWPML, KS X 6101) → markdown. 긁는 범위는 {@link HwpTextExtractor} 와 같다. */
final class HwpxTextExtractor {

    private static final int MAX_DEPTH = 1024;
    private static final String MANIFEST = "META-INF/manifest.xml";

    private HwpxTextExtractor() {
    }

    static HangulText extract(byte[] content) throws IOException {
        return extract(content, OoxmlLimits.DEFAULT);
    }

    static HangulText extract(byte[] content, OoxmlLimits limits) throws IOException {
        // 그림은 풀지 않는다 — 읽을 part 만 풀어 재므로 사진이 많은 문서가 상한에 걸리지 않는다.
        try (ZipFile zip = ZipFile.builder().setSeekableByteChannel(new SeekableInMemoryByteChannel(content)).get()) {
            ZipArchiveEntry manifest = zip.getEntry(MANIFEST);
            if (manifest != null
                    && new String(read(zip, manifest, limits.partBytes()), StandardCharsets.UTF_8).contains("encryption-data")) {
                return new HangulText("", FileTextExtractor.ENCRYPTED_REASON, null);
            }
            if (zip.getEntry("Contents/section0.xml") == null) {
                throw new IOException("not an hwpx — it has no Contents/section0.xml");
            }
            HangulMarkdown out = new HangulMarkdown(new HangulMarkdown.Budget(limits.chars()));
            long total = 0;
            for (int i = 0; ; i++) {
                ZipArchiveEntry section = zip.getEntry("Contents/section" + i + ".xml");
                if (section == null) {
                    return new HangulText(out.toString(), null, null);
                }
                byte[] xml = read(zip, section, limits.partBytes());
                total += xml.length;
                if (xml.length > limits.partBytes() || total > limits.totalBytes()) {
                    return new HangulText(out.toString(), null, HwpTextExtractor.inflateLimit("hwpx", limits));
                }
                try (InputStream in = new ByteArrayInputStream(xml)) {
                    SafeXml.saxParserFactory().newSAXParser().parse(new InputSource(in), new Section(out));
                } catch (HangulMarkdown.Full e) {
                    return new HangulText(out.toString(), null, limits.charLimit("hwpx", null));
                } catch (SAXException | ParserConfigurationException e) {
                    throw new IOException("section " + i + " is not readable: " + e.getMessage(), e);
                }
            }
        }
    }

    private static byte[] read(ZipFile zip, ZipArchiveEntry entry, long cap) throws IOException {
        try (InputStream in = zip.getInputStream(entry)) {
            return in.readNBytes((int) Math.min(cap + 1, Integer.MAX_VALUE - 8));
        }
    }

    private static final class Section extends DefaultHandler {

        /** 읽는 중인 표 — 칸의 자리({@code cellAddr})는 칸의 글 뒤에 온다. */
        private static final class OpenTable {
            private final HangulMarkdown.Table table = new HangulMarkdown.Table();
            private int row;
            private int column;
        }

        private final Deque<String> path = new ArrayDeque<>();
        private final Deque<HangulMarkdown> outs = new ArrayDeque<>();
        private final Deque<OpenTable> tables = new ArrayDeque<>();
        // 문단마다 그 안에 놓인 머리말·각주·글상자의 글 — 문단이 끝난 뒤에 잇는다.
        private final Deque<List<HangulMarkdown>> asides = new ArrayDeque<>();
        private boolean said;

        Section(HangulMarkdown out) {
            outs.push(out);
        }

        @Override
        public void startElement(String uri, String name, String qName, Attributes a) throws SAXException {
            String parent = path.peek();
            if (path.size() >= MAX_DEPTH) {
                throw new SAXException("elements nest past " + MAX_DEPTH + " levels");
            }
            path.push(name);
            said = isSaid();
            HangulMarkdown out = outs.peek();
            switch (name) {
                case "p" -> asides.push(new ArrayList<>());
                case "tbl" -> {
                    out.endParagraph();
                    tables.push(new OpenTable());
                }
                case "tc" -> outs.push(out.inner());
                case "cellAddr" -> {
                    if (!tables.isEmpty()) {
                        tables.peek().row = number(a.getValue("rowAddr"));
                        tables.peek().column = number(a.getValue("colAddr"));
                    }
                }
                case "subList" -> {
                    if (isAside(parent)) {
                        outs.push(out.inner());
                    }
                }
                case "lineBreak" -> out.text("\n");
                case "tab" -> out.text("\t");
                case "nbSpace", "fwSpace" -> out.text(" ");
                case "hyphen" -> out.text("-");
                default -> { }
            }
        }

        @Override
        public void endElement(String uri, String name, String qName) {
            path.pop();
            said = isSaid();
            switch (name) {
                case "p" -> {
                    outs.peek().endParagraph();
                    asides.pop().forEach(outs.peek()::append);
                }
                case "tbl" -> outs.peek().table(tables.pop().table);
                case "tc" -> {
                    HangulMarkdown cell = outs.pop();
                    if (!tables.isEmpty()) {
                        tables.peek().table.cell(tables.peek().row, tables.peek().column, cell);
                    }
                }
                case "subList" -> {
                    if (isAside(path.peek())) {
                        HangulMarkdown aside = outs.pop();
                        if (asides.isEmpty()) {
                            outs.peek().append(aside);
                        } else {
                            asides.peek().add(aside);
                        }
                    }
                }
                default -> { }
            }
        }

        @Override
        public void characters(char[] ch, int start, int length) {
            if (said) {
                outs.peek().text(new String(ch, start, length));
            }
        }

        private boolean isSaid() {
            return "t".equals(path.peek()) || "script".equals(path.peek());
        }

        /** 칸과 캡션의 글은 제자리에, 나머지(머리말·각주·글상자)는 문단 뒤에. */
        private static boolean isAside(String parent) {
            return !"tc".equals(parent) && !"caption".equals(parent);
        }

        private static int number(String value) {
            try {
                return value == null ? 0 : Math.max(0, Integer.parseInt(value));
            } catch (NumberFormatException e) {
                return 0;
            }
        }
    }
}
