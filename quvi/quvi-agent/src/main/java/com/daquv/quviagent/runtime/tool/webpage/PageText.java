package com.daquv.quviagent.runtime.tool.webpage;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.daquv.quviagent.workspace.shell.CsvText;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;

/** 받은 응답을 모델이 읽는 글로. {@code title} 은 HTML 에만 있고 없으면 빈 글이다. {@code cut} 이면 끝이 빠진 앞부분이다. */
public record PageText(String title, String text, boolean cut) {

    private static final Pattern CHARSET = Pattern.compile("(?i)charset\\s*=\\s*[\"']?([^\"';\\s]+)");
    private static final Set<String> TEXT_TYPES = Set.of("application/json", "application/xml", "application/javascript",
            "application/x-javascript", "application/ecmascript", "application/yaml", "application/x-yaml",
            "application/toml", "application/sql", "application/x-ndjson", "application/graphql");
    private static final int SNIFFED = 1024;
    // Markdown 은 대개 HTML 보다 짧다 — 상대 주소가 길어지는 작은 문서의 몫만 넉넉히 둔다.
    private static final int MIN_MARKDOWN_CHARS = 1_000_000;

    /** @return 글로 읽을 수 없는 응답(PDF·그림 등)이면 null */
    public static PageText of(WebPages.Response response) {
        String type = mediaType(response.contentType());
        if (type.isEmpty()) {
            type = sniffed(response.body());
        }
        Charset charset = charset(response.contentType());
        if (type.equals("text/html") || type.equals("application/xhtml+xml")) {
            Document doc;
            try {
                // charset 이 없으면 BOM 과 문서 안의 meta 를 본다.
                doc = Jsoup.parse(new ByteArrayInputStream(response.body()), charset == null ? null : charset.name(),
                        response.url());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            // 변환이 head 를 지우므로 제목을 먼저 읽는다.
            String title = doc.title().strip();
            HtmlMarkdown.Result markdown = HtmlMarkdown.of(doc, Math.max(MIN_MARKDOWN_CHARS, response.body().length));
            return new PageText(title, markdown.text(), response.cut() || markdown.cut());
        }
        if (type.startsWith("text/") || TEXT_TYPES.contains(type) || type.endsWith("+json") || type.endsWith("+xml")
                && !type.startsWith("image/")) {
            String text = charset == null ? CsvText.decodeOrUtf8(response.body()) : new String(response.body(), charset);
            return new PageText("", text.startsWith("\uFEFF") ? text.substring(1) : text, response.cut());
        }
        return null;
    }

    public static String mediaType(String contentType) {
        int semicolon = contentType.indexOf(';');
        return (semicolon < 0 ? contentType : contentType.substring(0, semicolon)).strip().toLowerCase(Locale.ROOT);
    }

    private static Charset charset(String contentType) {
        Matcher m = CHARSET.matcher(contentType);
        try {
            return m.find() ? Charset.forName(m.group(1)) : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // 종류를 말하지 않은 응답만 본다.
    private static String sniffed(byte[] body) {
        String head = new String(body, 0, Math.min(body.length, SNIFFED), StandardCharsets.ISO_8859_1);
        if (head.indexOf('\0') >= 0 || head.startsWith("%PDF-")) {
            return "application/octet-stream";
        }
        String lower = head.toLowerCase(Locale.ROOT);
        return lower.contains("<html") || lower.contains("<!doctype html") ? "text/html" : "text/plain";
    }
}
