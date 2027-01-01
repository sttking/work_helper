package com.daquv.quviagent.workspace.fileextract;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

import org.apache.poi.poifs.filesystem.DirectoryNode;
import org.apache.poi.poifs.filesystem.POIFSFileSystem;

/**
 * hwp(한글 5.0 이상) → markdown. 한글과컴퓨터가 공개한 「한글 문서 파일 형식 5.0」의 본문 레코드에서 글과 표만 읽는다.
 *
 * <p><b>긁는 범위</b>: 본문 문단 · 표 · 머리말/꼬리말 · 각주/미주 · 글상자 · 수식의 글. 그림과 바탕쪽은 읽지 않는다.
 */
final class HwpTextExtractor {

    private static final String SIGNATURE = "HWP Document File";
    private static final int COMPRESSED = 1;
    private static final int PASSWORD = 1 << 1;
    private static final int DISTRIBUTION = 1 << 2;
    private static final int DRM = 1 << 4 | 1 << 8 | 1 << 10;

    private static final int PARA_HEADER = 0x42;
    private static final int PARA_TEXT = 0x43;
    private static final int CTRL_HEADER = 0x47;
    private static final int LIST_HEADER = 0x48;
    private static final int TABLE = 0x4D;
    private static final int EQUATION = 0x58;
    private static final int TABLE_CONTROL = 't' << 24 | 'b' << 16 | 'l' << 8 | ' ';
    private static final int SECTION_CONTROL = 's' << 24 | 'e' << 16 | 'c' << 8 | 'd';

    // 겹친 표·글상자의 깊이. 레코드의 단계는 1023 까지 적을 수 있지만 사람이 만든 문서는 여기에 닿지 않는다.
    private static final int MAX_DEPTH = 256;
    // 압축된 몇 KB 가 네 바이트짜리 빈 레코드 수백만 개로 풀릴 수 있다. 살펴본 공개 문서에서 가장 큰 구역이 21만 개다.
    private static final int MAX_RECORDS = 1_000_000;

    private HwpTextExtractor() {
    }

    static HangulText extract(byte[] content) throws IOException {
        return extract(content, OoxmlLimits.DEFAULT);
    }

    static HangulText extract(byte[] content, OoxmlLimits limits) throws IOException {
        try (POIFSFileSystem fs = new POIFSFileSystem(new ByteArrayInputStream(content))) {
            DirectoryNode root = fs.getRoot();
            if (!root.hasEntry("FileHeader")) {
                throw new IOException("not a Hangul document — it has no FileHeader");
            }
            byte[] header = read(root.createDocumentInputStream("FileHeader"), 256);
            if (header.length < 40 || !new String(header, 0, SIGNATURE.length(), StandardCharsets.US_ASCII).equals(SIGNATURE)) {
                throw new IOException("not a Hangul document — its FileHeader is another kind's");
            }
            int flags = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN).getInt(36);
            if ((flags & PASSWORD) != 0) {
                return new HangulText("", FileTextExtractor.ENCRYPTED_REASON, null);
            }
            if ((flags & DISTRIBUTION) != 0) {
                return new HangulText("", "it is a Hangul document for distribution, whose text is locked against copying — "
                        + "ask for the original, or a pdf", null);
            }
            if ((flags & DRM) != 0) {
                return new HangulText("", "it is protected by DRM — ask for a copy without it, or a pdf", null);
            }
            return body((DirectoryNode) root.getEntry("BodyText"), (flags & COMPRESSED) != 0, limits);
        }
    }

    private static HangulText body(DirectoryNode sections, boolean compressed, OoxmlLimits limits) throws IOException {
        HangulMarkdown out = new HangulMarkdown(new HangulMarkdown.Budget(limits.chars()));
        long total = 0;
        for (int i = 0; sections.hasEntry("Section" + i); i++) {
            InputStream raw = sections.createDocumentInputStream("Section" + i);
            Inflater inflater = new Inflater(true);
            byte[] records;
            try (InputStream in = compressed ? new InflaterInputStream(raw, inflater) : raw) {
                records = read(in, limits.partBytes() + 1);
            } finally {
                inflater.end();
            }
            total += records.length;
            if (records.length > limits.partBytes() || total > limits.totalBytes()) {
                return new HangulText(out.toString(), null, inflateLimit("hwp", limits));
            }
            try {
                paragraphs(tree(records), out);
            } catch (HangulMarkdown.Full e) {
                return new HangulText(out.toString(), null, limits.charLimit("hwp", null));
            }
        }
        return new HangulText(out.toString(), null, null);
    }

    static String inflateLimit(String format, OoxmlLimits limits) {
        return format + " text inflates past " + limits.partBytes() + " bytes in one section or " + limits.totalBytes()
                + " in total — split the file and upload the parts";
    }

    private static byte[] read(InputStream in, long atMost) throws IOException {
        return in.readNBytes((int) Math.min(atMost, Integer.MAX_VALUE - 8));
    }

    /** 레코드 하나 — 뒤따르는 더 깊은 단계의 레코드가 그 자식이다. */
    private record Node(int tag, ByteBuffer data, List<Node> children) {

        int u16(int at) {
            return at + 2 <= data.limit() ? data.getShort(at) & 0xffff : 0;
        }

        Node child(int tag) {
            return children.stream().filter(c -> c.tag == tag).findFirst().orElse(null);
        }
    }

    private static List<Node> tree(byte[] records) throws IOException {
        ByteBuffer in = ByteBuffer.wrap(records).order(ByteOrder.LITTLE_ENDIAN);
        List<Node> top = new ArrayList<>();
        Deque<List<Node>> open = new ArrayDeque<>();
        open.push(top);
        int count = 0;
        while (in.remaining() >= 4) {
            int head = in.getInt();
            int level = head >>> 10 & 0x3ff;
            int size = head >>> 20;
            if (size == 0xfff) {
                size = in.remaining() >= 4 ? in.getInt() : -1;
            }
            if (size < 0 || size > in.remaining()) {
                throw new IOException("the body is cut short");
            }
            if (++count > MAX_RECORDS) {
                throw new IOException("a section holds more than " + MAX_RECORDS + " records");
            }
            Node node = new Node(head & 0x3ff, in.slice(in.position(), size).order(ByteOrder.LITTLE_ENDIAN), new ArrayList<>());
            in.position(in.position() + size);
            while (open.size() > level + 1) {
                open.pop();
            }
            open.peek().add(node);
            if (open.size() < MAX_DEPTH) {
                open.push(node.children);
            }
        }
        return top;
    }

    private static void paragraphs(List<Node> nodes, HangulMarkdown out) {
        for (Node node : nodes) {
            if (node.tag == PARA_HEADER) {
                paragraph(node, out);
            }
        }
    }

    private static void paragraph(Node paragraph, HangulMarkdown out) {
        List<Node> controls = paragraph.children.stream().filter(c -> c.tag == CTRL_HEADER).toList();
        int next = 0;
        List<Node> after = new ArrayList<>();
        Node text = paragraph.child(PARA_TEXT);
        if (text != null) {
            StringBuilder run = new StringBuilder();
            ByteBuffer data = text.data;
            for (int at = 0; at + 2 <= data.limit(); at += 2) {
                char c = data.getChar(at);
                if (c >= 32) {
                    run.append(c);
                    continue;
                }
                switch (c) {
                    case 9 -> run.append('\t');
                    case 10 -> run.append('\n');
                    case 24 -> run.append('-');
                    case 30, 31 -> run.append(' ');
                    default -> { }
                }
                if (isExtended(c) && next < controls.size()) {
                    Node control = controls.get(next++);
                    if (control.tag == CTRL_HEADER && idOf(control) == TABLE_CONTROL) {
                        out.text(run);
                        run.setLength(0);
                        table(control, out);
                    } else if (control.child(EQUATION) != null) {
                        run.append(equation(control.child(EQUATION)));
                    } else {
                        after.add(control);
                    }
                }
                // 글자 하나짜리 제어 문자(0·10·13·24~31) 말고는 여덟 자리를 차지한다.
                if (c != 0 && c != 10 && c != 13 && c < 24) {
                    at += 14;
                }
            }
            out.text(run);
        }
        out.endParagraph();
        after.addAll(controls.subList(next, controls.size()));
        for (Node control : after) {
            nested(control, out);
        }
    }

    /** 제 레코드를 갖는 제어 문자 — 문단 안의 차례가 그 레코드의 차례다. */
    private static boolean isExtended(char c) {
        return c >= 1 && c <= 3 || c == 11 || c == 12 || c >= 14 && c <= 18 || c >= 21 && c <= 23;
    }

    private static int idOf(Node control) {
        return control.data.limit() >= 4 ? control.data.getInt(0) : 0;
    }

    private static String equation(Node equation) {
        int chars = equation.u16(4);
        StringBuilder script = new StringBuilder();
        for (int i = 0; i < chars && 6 + i * 2 + 2 <= equation.data.limit(); i++) {
            script.append(equation.data.getChar(6 + i * 2));
        }
        return script.toString().strip();
    }

    /** 머리말·각주·글상자처럼 문단을 품은 것 — 문단이 있는 데까지 내려간다. */
    private static void nested(Node node, HangulMarkdown out) {
        // 구역 정의가 품은 문단은 바탕쪽이다 — 쪽마다 되풀이되는 장식이고 hwpx 는 본문 밖에 둔다.
        if (node.tag == CTRL_HEADER && idOf(node) == SECTION_CONTROL) {
            return;
        }
        if (node.tag == CTRL_HEADER && idOf(node) == TABLE_CONTROL) {
            table(node, out);
            return;
        }
        for (Node child : node.children) {
            if (child.tag == PARA_HEADER) {
                paragraph(child, out);
            } else {
                nested(child, out);
            }
        }
    }

    private static void table(Node control, HangulMarkdown out) {
        HangulMarkdown.Table table = new HangulMarkdown.Table();
        HangulMarkdown cell = null;
        boolean inTable = false;
        for (Node child : control.children) {
            if (child.tag == TABLE) {
                inTable = true;
                cell = null;
            } else if (child.tag == LIST_HEADER && inTable) {
                cell = out.inner();
                table.cell(child.u16(10), child.u16(8), cell);
            } else if (child.tag == PARA_HEADER) {
                // 표보다 앞에 온 문단은 캡션이다.
                paragraph(child, cell == null ? out : cell);
            }
        }
        out.table(table);
    }
}
