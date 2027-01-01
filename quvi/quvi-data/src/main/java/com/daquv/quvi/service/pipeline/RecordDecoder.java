package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition.ArchiveKind;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.RecordFormat;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import javax.xml.stream.Location;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipInputStream;

/**
 * 받은 바이트(HTTP 응답·올린 파일)를 레코드로 읽는다 — 압축을 풀고, 글자 집합을 읽고, CSV·XML 을 JSON 레코드로 바꾼다. 뒤의
 * 원본 보관·매핑·적재는 JSON 글만 안다. 실패 사유에는 값을 옮기지 않고 줄 번호·크기만 적는다 — 고객 데이터다.
 */
final class RecordDecoder {

    /** 풀어 낸 바이트의 기본 상한 — 압축 폭탄이 힙을 채우지 못하게 한다. */
    static final long DEFAULT_MAX_BYTES = 256L * 1024 * 1024;
    private static final int XML_MAX_DEPTH = 200;

    private RecordDecoder() {
    }

    // ===== 압축 =====

    /** @return 풀린 바이트. 압축이 없으면 받은 그대로 */
    static byte[] unpack(byte[] body, ArchiveKind archive, String entry, long maxBytes) {
        byte[] bytes = body == null ? new byte[0] : body;
        if (archive == null || archive == ArchiveKind.NONE) {
            if (bytes.length > maxBytes) throw tooBig(maxBytes);
            return bytes;
        }
        try {
            return archive == ArchiveKind.GZIP ? gunzip(bytes, maxBytes) : unzip(bytes, entry, maxBytes);
        } catch (ZipException e) {
            throw new PipelineRunFailure("압축을 풀 수 없습니다: " + e.getMessage(), e);
        } catch (IOException e) {
            throw new PipelineRunFailure("압축을 읽는 중 실패했습니다: " + e.getMessage(), e);
        }
    }

    private static byte[] gunzip(byte[] bytes, long maxBytes) throws IOException {
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(bytes))) {
            return readBounded(in, maxBytes);
        }
    }

    private static byte[] unzip(byte[] bytes, String entry, long maxBytes) throws IOException {
        String wanted = entry == null || entry.isBlank() ? null : entry.trim();
        List<String> names = new ArrayList<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry e;
            byte[] only = null;
            while ((e = zip.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                if (wanted != null) {
                    if (e.getName().equals(wanted)) return readBounded(zip, maxBytes);
                    names.add(e.getName());
                    continue;
                }
                names.add(e.getName());
                // 하나뿐인지 알려면 끝까지 본다 — 첫 파일만 읽고 멈추면 파일이 여럿인 ZIP 에서 엉뚱한 것을 싣는다.
                if (only == null) only = readBounded(zip, maxBytes);
            }
            if (wanted != null) {
                throw new PipelineRunFailure("ZIP 안에 파일 '" + wanted + "' 이(가) 없습니다 — 있는 파일: " + listOf(names));
            }
            if (names.size() > 1) {
                throw new PipelineRunFailure("ZIP 안에 파일이 " + names.size() + "개 있어 읽을 파일(archiveEntry)을 정해야 합니다: "
                        + listOf(names));
            }
            if (only == null) throw new PipelineRunFailure("ZIP 안에 파일이 없습니다.");
            return only;
        }
    }

    private static String listOf(List<String> names) {
        List<String> head = names.size() > 10 ? names.subList(0, 10) : names;
        return String.join(", ", head) + (names.size() > 10 ? " …" : "");
    }

    private static byte[] readBounded(InputStream in, long maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[64 * 1024];
        long total = 0;
        int n;
        while ((n = in.read(buffer)) >= 0) {
            total += n;
            if (total > maxBytes) throw tooBig(maxBytes);
            out.write(buffer, 0, n);
        }
        return out.toByteArray();
    }

    private static PipelineRunFailure tooBig(long maxBytes) {
        return new PipelineRunFailure("풀어 낸 크기가 상한(" + (maxBytes / (1024 * 1024)) + "MB)을 넘습니다.");
    }

    // ===== 글자 집합 =====

    /** 글자 집합으로 엄격하게 읽는다 — 읽을 수 없으면 {@code fallback}, 그것도 안 되면 실패한다. 맨 앞 BOM 은 뗀다. */
    static String text(byte[] bytes, String charset, String fallback) {
        String first = charset == null || charset.isBlank() ? "UTF-8" : charset.trim();
        String decoded = strict(bytes, first);
        if (decoded == null && fallback != null && !fallback.isBlank()) decoded = strict(bytes, fallback.trim());
        if (decoded == null) {
            throw new PipelineRunFailure("받은 바이트를 " + first
                    + (fallback == null || fallback.isBlank() ? "" : "·" + fallback.trim()) + " 글자 집합으로 읽을 수 없습니다.");
        }
        return decoded.startsWith("﻿") ? decoded.substring(1) : decoded;
    }

    private static String strict(byte[] bytes, String charsetName) {
        Charset cs;
        try {
            cs = Charset.forName(charsetName);
        } catch (RuntimeException e) {
            throw new PipelineRunFailure("글자 집합 '" + charsetName + "' 을(를) 알 수 없습니다.");
        }
        try {
            return cs.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }

    static boolean knownCharset(String name) {
        try {
            return Charset.isSupported(name.trim());
        } catch (RuntimeException e) {
            return false;
        }
    }

    // ===== HTTP 응답 =====

    /** @return 뒤의 단계가 읽는 JSON 글 — JSON 응답은 그대로, CSV 는 레코드 배열, XML 은 뿌리 원소 이름을 key 로 하는 객체 */
    static String toJson(byte[] body, RecordFormat format, long maxBytes, ObjectMapper json) {
        byte[] bytes = unpack(body, format.archiveOrNone(), format.archiveEntry(), maxBytes);
        try {
            return switch (format.kindOrJson()) {
                case JSON -> text(bytes, format.charset(), format.fallbackCharset());
                case CSV -> {
                    ArrayNode records = JsonNodeFactory.instance.arrayNode();
                    csv(text(bytes, format.charset(), format.fallbackCharset()), format, records::add);
                    yield json.writeValueAsString(records);
                }
                case XML -> {
                    String fallback = format.fallbackCharset();
                    boolean named = format.charset() != null && !format.charset().isBlank();
                    boolean hasFallback = fallback != null && !fallback.isBlank();
                    // 파서에 바이트를 맡기면 못 읽는 글자가 조용히 U+FFFD 로 바뀌는 글자 집합이 있다 — 대신 읽을 것이 있으면 엄격하게 읽는다.
                    JsonNode tree = !named && !hasFallback ? xml(new ByteArrayInputStream(bytes), null, null)
                            : xml(new StringReader(text(bytes, named ? format.charset() : xmlCharset(bytes), fallback)), null, null);
                    yield json.writeValueAsString(tree);
                }
            };
        } catch (IOException e) {
            throw new PipelineRunFailure("응답을 JSON 으로 바꿀 수 없습니다: " + e.getMessage(), e);
        }
    }

    // ===== CSV =====

    /** CSV 의 레코드마다 객체 하나 — 값은 모두 글이다. 빈 줄은 건너뛰고, 머리줄이 없으면 칸 이름은 c1, c2, … 다. */
    static void csv(String source, RecordFormat format, Consumer<ObjectNode> out) {
        String text = source.startsWith("\uFEFF") ? source.substring(1) : source;
        char delimiter = delimiter(format.delimiter());
        boolean header = format.headerOrTrue();
        List<String> names = null;
        int n = text.length();
        int i = 0;
        int line = 1;
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        boolean any = false;
        while (i <= n) {
            boolean end = i == n;
            char c = end ? '\n' : text.charAt(i);
            if (!end && quoted) {
                if (c == '"') {
                    if (i + 1 < n && text.charAt(i + 1) == '"') {
                        cell.append('"');
                        i += 2;
                        continue;
                    }
                    quoted = false;
                } else {
                    if (c == '\n') line++;
                    cell.append(c);
                }
                i++;
                continue;
            }
            if (end && quoted) {
                throw new PipelineRunFailure("CSV 의 따옴표가 닫히지 않았습니다 (줄 " + line + " 부근).");
            }
            if (!end && c == '"' && cell.length() == 0) {
                quoted = true;
                any = true;
                i++;
                continue;
            }
            if (!end && c == delimiter) {
                row.add(cell.toString());
                cell.setLength(0);
                any = true;
                i++;
                continue;
            }
            if (end || c == '\n' || c == '\r') {
                if (any || cell.length() > 0) {
                    row.add(cell.toString());
                    names = emit(row, names, header, line, out);
                }
                row = new ArrayList<>();
                cell.setLength(0);
                any = false;
                if (!end && c == '\r' && i + 1 < n && text.charAt(i + 1) == '\n') i++;
                if (!end) line++;
                i++;
                continue;
            }
            cell.append(c);
            any = true;
            i++;
        }
    }

    private static List<String> emit(List<String> row, List<String> names, boolean header, int line,
                                     Consumer<ObjectNode> out) {
        if (names == null) {
            names = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            if (header) {
                for (int k = 0; k < row.size(); k++) {
                    String name = row.get(k).trim();
                    if (name.isEmpty()) name = "c" + (k + 1);
                    if (!seen.add(name)) {
                        throw new PipelineRunFailure("CSV 머리줄에 같은 칸 이름이 두 번 있습니다 (" + (k + 1) + "번째 칸).");
                    }
                    names.add(name);
                }
                return names;
            }
            for (int k = 0; k < row.size(); k++) names.add("c" + (k + 1));
        }
        ObjectNode record = JsonNodeFactory.instance.objectNode();
        for (int k = 0; k < row.size(); k++) {
            record.put(k < names.size() ? names.get(k) : "c" + (k + 1), row.get(k));
        }
        out.accept(record);
        return names;
    }

    static char delimiter(String spec) {
        if (spec == null || spec.isEmpty()) return ',';
        if (spec.equals("\\t")) return '\t';
        if (spec.length() == 1) return spec.charAt(0);
        throw new PipelineRunFailure("CSV 구분자는 한 글자(탭은 \\t)여야 합니다.");
    }

    // ===== XML =====

    /**
     * XML 을 JSON 으로 읽는다 — 원소는 객체, 같은 이름이 거듭되면 배열, 속성은 {@code @이름}, 원소에 속성이나 자식이 있을 때의
     * 글은 {@code #text}, 자식도 속성도 없는 원소는 그 글(빈 원소는 빈 글)이다.
     *
     * @param recordPath 있으면 이 경로(뿌리 원소 이름부터 점으로 잇는다)의 원소마다 {@code sink} 로 넘기고 null 을 돌려준다.
     *                   없으면 {@code {뿌리 이름: 값}} 을 돌려준다
     */
    static JsonNode xml(Object source, String recordPath, Consumer<JsonNode> sink) {
        XMLStreamReader reader = null;
        try {
            XMLInputFactory factory = xmlFactory();
            reader = source instanceof Reader r ? factory.createXMLStreamReader(r)
                    : factory.createXMLStreamReader((InputStream) source);
            return walk(reader, recordPath, sink);
        } catch (XMLStreamException e) {
            // 파서의 문장은 값의 일부를 옮긴다(이스케이프하지 않은 & 뒤의 글을 개체 이름으로 적는다) — 위치만 적는다.
            Location at = e.getLocation() != null || reader == null ? e.getLocation() : reader.getLocation();
            String position = at == null || at.getLineNumber() < 1 ? ""
                    : " (줄 " + at.getLineNumber() + ", " + at.getColumnNumber() + "번째 글자 부근)";
            throw new PipelineRunFailure("XML 을 읽을 수 없습니다" + position + ".", e);
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (XMLStreamException ignored) {
                    // 닫기 실패는 읽은 결과와 무관하다.
                }
            }
        }
    }

    private static XMLInputFactory xmlFactory() {
        XMLInputFactory factory = XMLInputFactory.newFactory();
        // 외부 개체·DTD 는 읽지 않는다 — 원천이 서버의 파일이나 내부 주소를 읽게 하지 못한다.
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        return factory;
    }

    /** @return XML 선언이나 BOM 이 알리는 글자 집합. 알 수 없으면 null */
    private static String xmlCharset(byte[] bytes) {
        try {
            XMLStreamReader reader = xmlFactory().createXMLStreamReader(new ByteArrayInputStream(bytes));
            try {
                return reader.getEncoding();
            } finally {
                reader.close();
            }
        } catch (XMLStreamException e) {
            return null;
        }
    }

    private static final class Frame {
        final String name;
        ObjectNode object;
        final StringBuilder text = new StringBuilder();

        Frame(String name) {
            this.name = name;
        }

        ObjectNode object() {
            if (object == null) object = JsonNodeFactory.instance.objectNode();
            return object;
        }
    }

    private static JsonNode walk(XMLStreamReader r, String recordPath, Consumer<JsonNode> sink)
            throws XMLStreamException {
        Deque<Frame> stack = new ArrayDeque<>();
        List<String> names = new ArrayList<>();
        JsonNode rootValue = null;
        String rootName = null;
        int emitted = 0;
        while (r.hasNext()) {
            int event = r.next();
            switch (event) {
                case XMLStreamConstants.START_ELEMENT -> {
                    if (stack.size() >= XML_MAX_DEPTH) throw new PipelineRunFailure("XML 이 너무 깊습니다.");
                    Frame f = new Frame(r.getLocalName());
                    for (int k = 0; k < r.getAttributeCount(); k++) {
                        f.object().put("@" + r.getAttributeLocalName(k), r.getAttributeValue(k));
                    }
                    stack.push(f);
                    names.add(f.name);
                }
                case XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA, XMLStreamConstants.SPACE -> {
                    if (!stack.isEmpty()) stack.peek().text.append(textOf(r));
                }
                case XMLStreamConstants.END_ELEMENT -> {
                    Frame f = stack.pop();
                    String path = String.join(".", names);
                    names.remove(names.size() - 1);
                    JsonNode value;
                    if (f.object == null) {
                        value = JsonNodeFactory.instance.textNode(f.text.toString());
                    } else {
                        String text = f.text.toString().strip();
                        if (!text.isEmpty()) f.object.put("#text", text);
                        value = f.object;
                    }
                    if (recordPath != null && path.equals(recordPath)) {
                        sink.accept(value);
                        emitted++;
                    } else if (stack.isEmpty()) {
                        rootName = f.name;
                        rootValue = value;
                    } else {
                        add(stack.peek().object(), f.name, value);
                    }
                }
                default -> { }
            }
        }
        if (recordPath != null) {
            if (emitted == 0) throw new PipelineRunFailure("XML 에 레코드 경로 '" + recordPath + "' 가 없습니다.");
            return null;
        }
        if (rootValue == null) throw new PipelineRunFailure("XML 에 뿌리 원소가 없습니다.");
        ObjectNode root = JsonNodeFactory.instance.objectNode();
        root.set(rootName, rootValue);
        return root;
    }

    // 글을 미루어 읽는 파서(Woodstox)는 글의 오류를 next() 가 아니라 getText() 에서 RuntimeException 으로 던진다.
    private static String textOf(XMLStreamReader r) throws XMLStreamException {
        try {
            return r.getText();
        } catch (RuntimeException e) {
            if (e.getCause() instanceof XMLStreamException unread) throw unread;
            throw new XMLStreamException(e.getMessage(), r.getLocation(), e);
        }
    }

    private static void add(ObjectNode parent, String name, JsonNode value) {
        JsonNode existing = parent.get(name);
        if (existing == null) {
            parent.set(name, value);
        } else if (existing.isArray()) {
            ((ArrayNode) existing).add(value);
        } else {
            ArrayNode array = JsonNodeFactory.instance.arrayNode();
            array.add(existing);
            array.add(value);
            parent.set(name, array);
        }
    }
}
