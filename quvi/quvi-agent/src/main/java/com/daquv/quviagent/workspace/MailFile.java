package com.daquv.quviagent.workspace;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLDecoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Calendar;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.james.mime4j.codec.DecodeMonitor;
import org.apache.james.mime4j.codec.DecoderUtil;
import org.apache.james.mime4j.dom.Body;
import org.apache.james.mime4j.dom.Entity;
import org.apache.james.mime4j.dom.Message;
import org.apache.james.mime4j.dom.Multipart;
import org.apache.james.mime4j.dom.SingleBody;
import org.apache.james.mime4j.dom.TextBody;
import org.apache.james.mime4j.field.LenientFieldParser;
import org.apache.james.mime4j.message.DefaultMessageBuilder;
import org.apache.james.mime4j.message.DefaultMessageWriter;
import org.apache.james.mime4j.stream.Field;
import org.apache.james.mime4j.stream.MimeConfig;
import org.apache.james.mime4j.stream.RawField;
import org.apache.james.mime4j.stream.RawFieldParser;
import org.apache.poi.hsmf.MAPIMessage;
import org.apache.poi.hsmf.datatypes.AttachmentChunks;
import org.apache.poi.hsmf.datatypes.PropertiesChunk;
import org.apache.poi.hsmf.exceptions.ChunkNotFoundException;
import org.apache.poi.poifs.filesystem.DirectoryEntry;
import org.apache.poi.poifs.filesystem.DocumentEntry;
import org.apache.poi.poifs.filesystem.DocumentInputStream;
import org.apache.poi.poifs.filesystem.Entry;
import org.apache.poi.poifs.filesystem.EntryUtils;
import org.apache.poi.poifs.filesystem.FileMagic;
import org.apache.poi.poifs.filesystem.POIFSFileSystem;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import com.daquv.quviagent.words.Words;
import com.daquv.quviagent.workspace.shell.CsvText;

/**
 * 저장한 메일 한 통({@code .eml}·{@code .msg}) — 누가 누구에게 언제 무엇을 보냈고 무엇이 붙었는지. 두 형식이 같은 모양으로 읽힌다.
 *
 * <p>무엇인지는 이름이 아니라 바이트로 가른다. 본문의 HTML 은 남이 쓴 것이다 — {@link #page} 는 script 가 돌지 않는 문서를 만들고, 그것을
 * 그리는 쪽이 네트워크 없는 frame 에 가둔다.
 */
record MailFile(Map<Header, String> headers, String text, String html, Map<String, Part> inline, List<Part> attached) {

    /** 통째로 메모리에 읽는다. */
    static final long MAX_BYTES = 50L * 1024 * 1024;
    private static final int MAX_DEPTH = 20;
    private static final int MAX_PARTS = 1000;
    private static final String NAMED_PROPERTIES = "__nameid_version1.0";
    private static final int MAX_PLACED_BYTES = 7 * 1024 * 1024;

    enum Header { SUBJECT, FROM, TO, CC, DATE }

    /** @param bytes 꺼낼 수 없는 것({@code .msg} 에 붙은 OLE 개체)은 null */
    record Part(String name, String type, byte[] bytes) {
    }

    static boolean isMail(String name) {
        String ext = WorkspaceFileKinds.extensionOf(name);
        return "eml".equals(ext) || "msg".equals(ext);
    }

    /** @throws IOException 메일이 아니거나 깨졌다 */
    static MailFile read(Path file) throws IOException {
        if (Files.size(file) > MAX_BYTES) {
            throw new IOException("the mail is over " + MAX_BYTES + " bytes");
        }
        try (InputStream in = new BufferedInputStream(Files.newInputStream(file))) {
            in.mark(16);
            FileMagic magic = FileMagic.valueOf(in.readNBytes(8));
            in.reset();
            return magic == FileMagic.OLE2 ? msg(in) : eml(in);
        } catch (RuntimeException e) {
            // 두 라이브러리 모두 깨진 파일에 검사하지 않는 예외를 던진다.
            throw new IOException("the mail could not be read", e);
        }
    }

    // ===== .eml =====

    private static MailFile eml(InputStream in) throws IOException {
        DefaultMessageBuilder reader = new DefaultMessageBuilder();
        reader.setMimeEntityConfig(MimeConfig.custom().setMaxLineLen(-1).setMaxHeaderLen(-1).setMaxHeaderCount(-1).setMaxContentLen(-1).build());
        reader.setDecodeMonitor(DecodeMonitor.SILENT);
        reader.setFieldParser(LenientFieldParser.getParser());
        Message mail = reader.parseMessage(in);
        Map<Header, String> headers = new LinkedHashMap<>();
        for (Header h : Header.values()) {
            Field field = mail.getHeader() == null ? null : mail.getHeader().getField(h.name().toLowerCase(Locale.ROOT));
            if (field != null) {
                put(headers, h, words(field, true));
            }
        }
        if (mail.getDate() != null) {
            put(headers, Header.DATE, when(mail.getDate()));
        }
        if (headers.isEmpty()) {
            throw new IOException("not a mail");
        }
        Parts parts = new Parts();
        parts.add(mail, 0);
        return new MailFile(headers, parts.text.toString(), parts.html.toString(), parts.inline, parts.attached);
    }

    // 옛 프로그램은 머리에 부호화하지 않은 MS949 를 그대로 적는다.
    private static String words(Field field, boolean decode) {
        byte[] raw = field.getRaw() == null ? null : field.getRaw().toByteArray();
        String body = field.getBody();
        if (raw != null) {
            for (byte b : raw) {
                if (b < 0) {
                    String whole = CsvText.decodeOrUtf8(raw);
                    body = whole.substring(whole.indexOf(':') + 1);
                    break;
                }
            }
        }
        String line = body.replaceAll("\\r?\\n[ \\t]*", " ").strip();
        return decode ? DecoderUtil.decodeEncodedWords(line, DecodeMonitor.SILENT) : line;
    }

    private static final class Parts {
        private final StringBuilder text = new StringBuilder();
        private final StringBuilder html = new StringBuilder();
        private final Map<String, Part> inline = new LinkedHashMap<>();
        private final List<Part> attached = new ArrayList<>();
        private int seen;

        void add(Entity entity, int depth) throws IOException {
            if (depth > MAX_DEPTH || ++seen > MAX_PARTS) {
                return;
            }
            Body body = entity.getBody();
            if (body instanceof Multipart multipart) {
                for (Entity part : multipart.getBodyParts()) {
                    add(part, depth + 1);
                }
                return;
            }
            String type = entity.getMimeType() == null ? "text/plain" : entity.getMimeType().toLowerCase(Locale.ROOT);
            String name = nameOf(entity);
            boolean aside = "attachment".equalsIgnoreCase(entity.getDispositionType()) || name != null;
            if (body instanceof Message inside) {
                attached.add(new Part(name != null ? name : named(inside.getSubject()), type, whole(inside)));
            } else if (body instanceof TextBody words && !aside && (type.equals("text/plain") || type.equals("text/html"))) {
                (type.equals("text/html") ? html : text).append(read(words, entity.getCharset())).append('\n');
            } else if (body instanceof SingleBody single) {
                Part part = new Part(name != null ? name : "part-" + seen + (type.startsWith("image/") ? "." + type.substring(6).replaceAll("\\W.*", "") : ""), type, bytes(single));
                Field id = entity.getHeader() == null ? null : entity.getHeader().getField("Content-ID");
                if (id != null && type.startsWith("image/")) {
                    inline.put(id.getBody().strip().replaceAll("^<|>$", ""), part);
                    if (!"attachment".equalsIgnoreCase(entity.getDispositionType())) {
                        return;
                    }
                }
                attached.add(part);
            }
        }

        private static final Pattern EXTENDED = Pattern.compile("(?i)^([\\w-]*)'[^']*'(.*)$");

        /** 붙은 파일의 이름 — 자리(Content-Disposition)에 없으면 형식(Content-Type)의 {@code name} 이다. 없으면 null. */
        private static String nameOf(Entity entity) {
            for (String field : List.of("Content-Disposition", "Content-Type")) {
                Field header = entity.getHeader() == null ? null : entity.getHeader().getField(field);
                if (header == null) {
                    continue;
                }
                Map<String, String> said = new LinkedHashMap<>();
                RawField raw = new RawField(field, words(header, false));
                RawFieldParser.DEFAULT.parseRawBody(raw).getParams().forEach(p -> said.put(p.getName().toLowerCase(Locale.ROOT), p.getValue()));
                String name = field.equals("Content-Disposition") ? "filename" : "name";
                String whole = said.get(name);
                String extended = said.get(name + "*");
                if (extended == null && whole == null) {
                    // 긴 이름은 name*0*, name*1* … 로 나뉜다.
                    StringBuilder pieces = new StringBuilder();
                    for (int i = 0; said.containsKey(name + "*" + i) || said.containsKey(name + "*" + i + "*"); i++) {
                        pieces.append(said.getOrDefault(name + "*" + i + "*", said.get(name + "*" + i)));
                    }
                    extended = pieces.isEmpty() ? null : pieces.toString();
                }
                if (extended != null) {
                    Matcher m = EXTENDED.matcher(extended);
                    whole = m.matches() ? percentDecoded(m.group(2), m.group(1)) : extended;
                }
                if (whole != null && !whole.isBlank()) {
                    return DecoderUtil.decodeEncodedWords(whole, DecodeMonitor.SILENT).strip();
                }
            }
            return null;
        }

        private static String percentDecoded(String value, String charset) {
            try {
                return URLDecoder.decode(value.replace("+", "%2B"), supported(charset) ? Charset.forName(charset) : StandardCharsets.UTF_8);
            } catch (IllegalArgumentException e) {
                return value;
            }
        }

        private static String named(String subject) {
            return (subject == null || subject.isBlank() ? "mail" : subject) + ".eml";
        }

        private static byte[] whole(Message mail) throws IOException {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            new DefaultMessageWriter().writeMessage(mail, out);
            return out.toByteArray();
        }

        private static byte[] bytes(SingleBody body) throws IOException {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            body.writeTo(out);
            return out.toByteArray();
        }

        // 말한 문자 집합이 틀렸거나 없는 메일이 흔하다 — 그때는 바이트로 가른다.
        private static String read(TextBody body, String charset) throws IOException {
            byte[] bytes = bytes(body);
            String said = charset == null ? "us-ascii" : charset.toLowerCase(Locale.ROOT);
            if (said.equals("us-ascii") || said.equals("utf-8") || said.equals("euc-kr") || said.startsWith("ks_c") || !supported(said)) {
                return CsvText.decodeOrUtf8(bytes);
            }
            return new String(bytes, Charset.forName(said));
        }

        private static boolean supported(String charset) {
            try {
                return Charset.isSupported(charset);
            } catch (IllegalArgumentException e) {
                return false;
            }
        }
    }

    // ===== .msg =====

    private static MailFile msg(InputStream in) throws IOException {
        try (MAPIMessage mail = new MAPIMessage(in)) {
            mail.setReturnNullOnMissingChunk(true);
            mail.guess7BitEncoding();
            Map<Header, String> headers = new LinkedHashMap<>();
            put(headers, Header.SUBJECT, mail.getSubject());
            put(headers, Header.FROM, sender(mail));
            put(headers, Header.TO, mail.getDisplayTo());
            put(headers, Header.CC, mail.getDisplayCC());
            Calendar at = mail.getMessageDate();
            put(headers, Header.DATE, at == null ? null : when(at.getTime()));
            Map<String, Part> inline = new LinkedHashMap<>();
            List<Part> attached = new ArrayList<>();
            for (AttachmentChunks a : mail.getAttachmentFiles()) {
                String name = a.getAttachLongFileName() != null ? a.getAttachLongFileName().getValue()
                        : a.getAttachFileName() != null ? a.getAttachFileName().getValue() : "attachment";
                String type = a.getAttachMimeTag() == null ? "" : a.getAttachMimeTag().getValue();
                byte[] bytes = a.getAttachData() == null ? null : a.getAttachData().getValue();
                DirectoryEntry inside = a.getAttachmentDirectory() == null ? null : a.getAttachmentDirectory().getDirectory();
                if (inside != null && inside.hasEntry(PropertiesChunk.NAME)) {
                    bytes = whole(inside);
                    name = insideName(a, name);
                }
                Part part = new Part(name, type, bytes);
                String id = a.getAttachContentId() == null ? null : a.getAttachContentId().getValue();
                if (id != null && !id.isBlank() && bytes != null && pictureType(part) != null) {
                    inline.put(id.replaceAll("^<|>$", ""), part);
                } else {
                    attached.add(part);
                }
            }
            String html = mail.getHtmlBody();
            String text = mail.getTextBody();
            return new MailFile(headers, text == null ? "" : text, html == null ? "" : html, inline, attached);
        } catch (ChunkNotFoundException e) {
            throw new IOException("the mail lacks a part it must have", e);
        }
    }

    /** 메일에 붙은 메일을 홀로 선 {@code .msg} 로 — 붙은 메일은 파일이 아니라 바깥 메일의 한 폴더로 들어 있다. */
    private static byte[] whole(DirectoryEntry inside) throws IOException {
        DirectoryEntry outer = inside.getParent().getParent();
        try (POIFSFileSystem alone = new POIFSFileSystem()) {
            DirectoryEntry root = alone.getRoot();
            root.setStorageClsid(outer.getStorageClsid());
            for (Entry entry : inside) {
                if (entry.getName().equals(PropertiesChunk.NAME) && entry instanceof DocumentEntry properties) {
                    root.createDocument(entry.getName(), new ByteArrayInputStream(standingAlone(properties)));
                } else {
                    EntryUtils.copyNodeRecursively(entry, root);
                }
            }
            // 이름 붙은 속성의 표는 맨 바깥 메일에만 있고 안의 메일도 그것을 쓴다.
            if (outer.hasEntry(NAMED_PROPERTIES) && !root.hasEntry(NAMED_PROPERTIES)) {
                EntryUtils.copyNodeRecursively(outer.getEntry(NAMED_PROPERTIES), root);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            alone.writeFilesystem(out);
            return out.toByteArray();
        }
    }

    // 속성의 머리는 붙은 메일에서 24바이트, 홀로 선 메일에서 32바이트다 — 그대로 옮기면 보낸 때가 어긋나 읽힌다.
    private static byte[] standingAlone(DocumentEntry properties) throws IOException {
        try (DocumentInputStream in = new DocumentInputStream(properties)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            out.write(in.readNBytes(24));
            out.write(new byte[8]);
            in.transferTo(out);
            return out.toByteArray();
        }
    }

    // Outlook 은 붙은 메일에 파일 이름 대신 제목만 적곤 한다.
    private static String insideName(AttachmentChunks a, String name) {
        boolean unnamed = a.getAttachLongFileName() == null && a.getAttachFileName() == null;
        String said = unnamed && a.getAttachDisplayName() != null ? a.getAttachDisplayName().getValue() : name;
        return isMail(said) ? said : said.strip() + ".msg";
    }

    private static String sender(MAPIMessage mail) throws ChunkNotFoundException {
        String name = mail.getDisplayFrom();
        String address = mail.getMainChunks().getEmailFromChunk() == null ? null : mail.getMainChunks().getEmailFromChunk().getValue();
        // 회사 안의 주소는 메일 주소가 아니라 서버의 경로다.
        if (address == null || !address.contains("@") || address.equals(name)) {
            return name;
        }
        return name == null ? address : name + " <" + address + ">";
    }

    // ===== 함께 쓰는 것 =====

    private static void put(Map<Header, String> headers, Header h, String value) {
        if (value != null && !value.isBlank()) {
            headers.put(h, value.strip());
        }
    }

    private static String when(Date at) {
        return DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm XXX").format(Instant.ofEpochMilli(at.getTime()).atZone(ZoneId.systemDefault()));
    }

    private static String pictureType(Part part) {
        String byName = WorkspaceImages.mediaType(part.name());
        return byName != null ? byName : part.type().matches("image/(png|jpeg|gif|webp|bmp)") ? part.type() : null;
    }

    /** 본문의 글 — 글 본문이 없으면 HTML 에서 뽑는다. */
    String words() {
        if (!text.isBlank() || html.isBlank()) {
            return text.strip();
        }
        Document page = Jsoup.parse(html);
        page.select("br").append("\\n");
        page.select("p, div, tr, li, h1, h2, h3, h4").prepend("\\n");
        page.select("td, th").append("\\t");
        return page.text().replace("\\n", "\n").replace("\\t", "\t").replaceAll("[ \\t]*\\n[ \\t]*(\\n[ \\t]*)+", "\n\n").strip();
    }

    /**
     * 머리와 본문을 한 장의 HTML 로 — 머리의 이름은 보는 사람의 말로. script 는 돌지 않고, 본문의 그림은 메일에 든 것만 선다. 메일에 들었으나
     * 본문에 서지 못한 그림은 첨부처럼 이름을 적는다.
     */
    String page(String language) {
        Document body = Jsoup.parse(html.isBlank() ? "" : html);
        body.select("script, base, meta, link, iframe, object, embed").remove();
        long placed = 0;
        List<Part> named = new ArrayList<>(attached);
        inline.values().stream().filter(p -> !attached.contains(p)).forEach(named::add);
        for (Element image : body.select("img[src^=cid:]")) {
            Part part = inline.get(image.attr("src").substring(4));
            if (part != null && pictureType(part) != null && (placed += part.bytes().length) <= MAX_PLACED_BYTES) {
                image.attr("src", "data:" + pictureType(part) + ";base64," + Base64.getEncoder().encodeToString(part.bytes()));
                if (!attached.contains(part)) {
                    named.remove(part);
                }
            }
        }
        if (html.isBlank()) {
            body.body().appendElement("pre").addClass("quring-mail-text").text(text.strip());
        }
        Document page = Document.createShell("");
        page.charset(StandardCharsets.UTF_8);
        page.head().appendElement("meta").attr("http-equiv", "Content-Security-Policy").attr("content", "script-src 'none'");
        page.head().append("<style>body{margin:0;padding:1rem;font-family:system-ui,sans-serif;background:#fff;color:#1c1c1e}"
                + ".quring-mail{border-bottom:1px solid #d8d8dc;margin-bottom:1rem;padding-bottom:.75rem;font-size:.875rem;line-height:1.6}"
                + ".quring-mail h1{font-size:1.125rem;margin:0 0 .5rem}.quring-mail div{overflow-wrap:anywhere}"
                + ".quring-mail-text{white-space:pre-wrap;overflow-wrap:anywhere;font:inherit;line-height:1.6}</style>");
        body.head().select("style").forEach(s -> page.head().appendChild(s.clone()));
        Element head = page.body().appendElement("div").addClass("quring-mail");
        head.appendElement("h1").text(headers.getOrDefault(Header.SUBJECT, ""));
        for (Header h : List.of(Header.FROM, Header.TO, Header.CC, Header.DATE)) {
            if (headers.containsKey(h)) {
                head.appendElement("div").text(label(h, language) + ": " + headers.get(h));
            }
        }
        if (!named.isEmpty()) {
            head.appendElement("div").text(Words.in(language, "mail.attached", "count", named.size(), "names",
                    String.join(", ", named.stream().map(Part::name).toList())));
        }
        Element whole = page.body().appendElement("div");
        whole.attr("style", body.body().attr("style"));
        List.copyOf(body.body().childNodes()).forEach(whole::appendChild);
        return page.outerHtml();
    }

    private static String label(Header h, String language) {
        return switch (h) {
            case SUBJECT -> Words.in(language, "mail.subject");
            case FROM -> Words.in(language, "mail.from");
            case TO -> Words.in(language, "mail.to");
            case CC -> Words.in(language, "mail.cc");
            case DATE -> Words.in(language, "mail.date");
        };
    }
}
