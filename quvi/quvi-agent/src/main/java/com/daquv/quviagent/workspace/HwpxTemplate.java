package com.daquv.quviagent.workspace;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.xml.XMLConstants;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;
import org.apache.commons.compress.archivers.zip.ZipFile;
import org.apache.commons.compress.utils.SeekableInMemoryByteChannel;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.w3c.dom.Text;
import org.xml.sax.SAXException;

import com.daquv.quviagent.workspace.fileextract.SafeXml;

/**
 * 올린 한글 문서(hwpx)를 복사해 글과 표를 고친다. 본문(section)의 xml 만 다시 쓰고 나머지 part — 그림, 서식 정의, 설정 — 는 바이트 그대로
 * 옮긴다.
 *
 * <p>함정: 문단에는 한글이 셈해 둔 줄의 자리({@code linesegarray})가 저장돼 있다. 글을 바꾸고 그것을 두면 한글이 옛 자리에 새 글을 겹쳐
 * 그린다 — 바꾼 문단과 그것을 품은 문단의 것을 지우면 열 때 다시 셈한다(SBX-I29).
 */
final class HwpxTemplate {

    static final String HP = "http://www.hancom.co.kr/hwpml/2011/paragraph";
    private static final String MANIFEST = "META-INF/manifest.xml";
    private static final String PREVIEW = "Preview/PrvText.txt";
    private static final int PREVIEW_CHARS = 1000;
    /** 풀린 본문 하나의 상한 — DOM 으로 펼치면 몇 배가 된다. */
    private static final int MAX_SECTION_BYTES = 32 * 1024 * 1024;
    private static final long MAX_SECTIONS_BYTES = 64L * 1024 * 1024;

    private HwpxTemplate() {
    }

    static WorkspaceTemplateFiller.Result fill(byte[] template, List<WriteFileArgs.Replacement> reps,
                                               List<WriteFileArgs.TableEdit> tableEdits) throws IOException {
        try (ZipFile zip = open(template)) {
            Map<String, Document> sections = sections(zip);
            List<Map<String, Object>> edited = new ArrayList<>();
            List<Element> roots = sections.values().stream().map(Document::getDocumentElement).toList();
            Runnable editTables = tableEdits == null ? () -> { } : new HwpxTableEdits(roots).prepare(tableEdits, edited);
            int[] counts = new int[reps.size()];
            for (Element root : roots) {
                NodeList paragraphs = root.getElementsByTagNameNS(HP, "p");
                for (int i = 0; i < paragraphs.getLength(); i++) {
                    replaceIn((Element) paragraphs.item(i), reps, counts);
                }
            }
            editTables.run();
            return new WorkspaceTemplateFiller.Result(write(zip, sections), WorkspaceTemplateFiller.textReport(reps, counts, edited));
        } catch (ParserConfigurationException | SAXException | TransformerException e) {
            throw new IllegalArgumentException("The template cannot be read as an .hwpx document: " + e.getMessage(), e);
        }
    }

    private static ZipFile open(byte[] template) {
        try {
            return ZipFile.builder().setSeekableByteChannel(new SeekableInMemoryByteChannel(template)).get();
        } catch (IOException e) {
            throw new IllegalArgumentException("The template cannot be read as an .hwpx document: " + e.getMessage(), e);
        }
    }

    private static Map<String, Document> sections(ZipFile zip) throws IOException, ParserConfigurationException, SAXException {
        ZipArchiveEntry manifest = zip.getEntry(MANIFEST);
        if (manifest != null && new String(read(zip, manifest), StandardCharsets.UTF_8).contains("encryption-data")) {
            throw new IllegalArgumentException("The template is locked with a password — ask the user for a copy without one.");
        }
        Map<String, Document> out = new LinkedHashMap<>();
        long total = 0;
        for (int i = 0; ; i++) {
            ZipArchiveEntry entry = zip.getEntry("Contents/section" + i + ".xml");
            if (entry == null) {
                break;
            }
            byte[] xml = read(zip, entry);
            total += xml.length;
            if (xml.length > MAX_SECTION_BYTES || total > MAX_SECTIONS_BYTES) {
                throw new IllegalArgumentException("The template's text is too large to change here (over "
                        + MAX_SECTION_BYTES / (1024 * 1024) + " MB unpacked)");
            }
            out.put(entry.getName(), SafeXml.documentBuilderFactory().newDocumentBuilder().parse(new ByteArrayInputStream(xml)));
        }
        if (out.isEmpty()) {
            throw new IllegalArgumentException("The template is not an .hwpx document — it has no Contents/section0.xml");
        }
        return out;
    }

    private static byte[] read(ZipFile zip, ZipArchiveEntry entry) throws IOException {
        try (InputStream in = zip.getInputStream(entry)) {
            return in.readNBytes(MAX_SECTION_BYTES + 1);
        }
    }

    // 고치지 않은 part 는 압축된 바이트째 같은 순서로 옮긴다 — mimetype 은 눌리지 않은 첫 항목이어야 한다.
    private static byte[] write(ZipFile zip, Map<String, Document> sections) throws IOException, TransformerException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(1 << 15);
        try (ZipArchiveOutputStream out = new ZipArchiveOutputStream(bytes)) {
            for (ZipArchiveEntry entry : Collections.list(zip.getEntriesInPhysicalOrder())) {
                Document section = sections.get(entry.getName());
                if (section == null && !PREVIEW.equals(entry.getName())) {
                    try (InputStream raw = zip.getRawInputStream(entry)) {
                        out.addRawArchiveEntry(entry, raw);
                    }
                    continue;
                }
                out.putArchiveEntry(new ZipArchiveEntry(entry.getName()));
                out.write(section == null ? preview(sections).getBytes(StandardCharsets.UTF_8) : xml(section));
                out.closeArchiveEntry();
            }
        }
        return bytes.toByteArray();
    }

    private static byte[] xml(Document section) throws TransformerException {
        TransformerFactory factory = TransformerFactory.newInstance();
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
        Transformer plain = factory.newTransformer();
        plain.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes");
        plain.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
        ByteArrayOutputStream out = new ByteArrayOutputStream(1 << 15);
        out.writeBytes("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\" ?>".getBytes(StandardCharsets.UTF_8));
        plain.transform(new DOMSource(section), new StreamResult(out));
        return out.toByteArray();
    }

    // 탐색기가 보이는 글 — 두면 바꾸기 전의 값이 남는다.
    private static String preview(Map<String, Document> sections) {
        StringBuilder out = new StringBuilder();
        for (Document section : sections.values()) {
            NodeList paragraphs = section.getElementsByTagNameNS(HP, "p");
            for (int i = 0; i < paragraphs.getLength() && out.length() < PREVIEW_CHARS; i++) {
                for (List<Text> part : parts((Element) paragraphs.item(i))) {
                    part.forEach(t -> out.append(t.getData()));
                }
                out.append("\r\n");
            }
        }
        return out.length() > PREVIEW_CHARS ? out.substring(0, PREVIEW_CHARS) : out.toString();
    }

    private static void replaceIn(Element paragraph, List<WriteFileArgs.Replacement> reps, int[] counts) {
        for (List<Text> part : parts(paragraph)) {
            for (int i = 0; i < reps.size(); i++) {
                counts[i] += WorkspaceTemplateFiller.replaceInRuns(part.size(), k -> part.get(k).getData(), (k, text) -> {
                    part.get(k).setData(written(text));
                    forgetLayout(paragraph);
                }, reps.get(i));
            }
            part.forEach(HwpxTemplate::breakLines);
        }
    }

    /** 문단의 글 — 줄바꿈과 탭에서 나뉜다. 문단 안에 놓인 표·글상자·머리말의 문단은 저마다의 것이다. */
    private static List<List<Text>> parts(Element paragraph) {
        List<List<Text>> out = new ArrayList<>();
        out.add(new ArrayList<>());
        collect(paragraph, false, out);
        out.removeIf(List::isEmpty);
        return out;
    }

    private static void collect(Node from, boolean said, List<List<Text>> out) {
        for (Node n = from.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Text t) {
                if (said) {
                    out.get(out.size() - 1).add(t);
                }
            } else if (n instanceof Element e && !is(e, "p")) {
                if (said && List.of("lineBreak", "tab", "nbSpace", "fwSpace", "hyphen").contains(e.getLocalName())) {
                    out.add(new ArrayList<>());
                } else {
                    collect(e, said || is(e, "t"), out);
                }
            }
        }
    }

    static boolean is(Node n, String name) {
        return n instanceof Element && name.equals(n.getLocalName()) && HP.equals(n.getNamespaceURI());
    }

    /** XML 에 담을 수 없는 제어 문자를 뺀다. */
    static String written(String text) {
        return text.replaceAll("[\\p{Cntrl}&&[^\n\t]]", "");
    }

    /** 글의 줄바꿈은 {@code lineBreak} 요소다 — 글자로 두면 빈칸으로 보인다. */
    static void breakLines(Text text) {
        if (text.getData().indexOf('\n') < 0) {
            return;
        }
        String[] lines = text.getData().split("\n", -1);
        Element t = (Element) text.getParentNode();
        String prefix = t.getPrefix() == null ? "" : t.getPrefix() + ":";
        for (int i = 0; i < lines.length - 1; i++) {
            t.insertBefore(t.getOwnerDocument().createTextNode(lines[i]), text);
            t.insertBefore(t.getOwnerDocument().createElementNS(HP, prefix + "lineBreak"), text);
        }
        text.setData(lines[lines.length - 1]);
    }

    /** 이 자리를 품은 모든 문단의, 저장된 줄의 자리를 지운다. */
    static void forgetLayout(Node at) {
        for (Node n = at; n != null; n = n.getParentNode()) {
            if (!is(n, "p")) {
                continue;
            }
            for (Node c = n.getFirstChild(); c != null; ) {
                Node next = c.getNextSibling();
                if (is(c, "linesegarray")) {
                    n.removeChild(c);
                }
                c = next;
            }
        }
    }
}
