package com.daquv.quviagent.nativeapp;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.nativeapp.AssetOpener.Opened;
import com.daquv.quviagent.nativeapp.AssetOpener.PartOpener;
import com.daquv.quviagent.nativeapp.Release.ReleaseFile;
import com.daquv.quviagent.support.JsonMappers;

import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;

/** 앱의 파일(설치 파일·갱신 파일)을 응답으로 흘려 보내는 두 컨트롤러의 공통 부분. */
@Slf4j
final class NativeFiles {

    // 바이트 구간 하나 이상 — 그 밖의 값은 무시하고 전체를 보낸다.
    private static final Pattern RANGE = Pattern.compile("bytes=\\d*-\\d*(\\s*,\\s*\\d*-\\d*)*");

    // 여럿 가운데 하나는 앞뒤가 다 있어야 한다.
    private static final Pattern CLOSED = Pattern.compile("(\\d{1,18})-(\\d{1,18})");
    // 이보다 많은 구간은 전체로 답한다 — 구간마다 출처에 한 번씩 묻는다.
    private static final int PARTS_MAX = 200;

    private NativeFiles() {
    }

    /**
     * 열어서 흘린다. 열지 못하면 재시도 가능한 502 다. 구간이 여럿이면 출처에는 하나씩 묻고 {@code multipart/byteranges} 로 묶어 준다:
     * Windows 앱의 갱신이 바뀐 부분을 한 요청으로 물어보는데, 여러 구간에 답하지 못하는 출처가 있다.
     */
    static void relay(AssetOpener assets, ReleaseFile file, String range, boolean attachment, HttpServletResponse response)
            throws IOException {
        String asked = range != null && RANGE.matcher(range.trim()).matches() ? range.trim() : null;
        List<Part> parts = asked == null || asked.indexOf(',') < 0 ? null : parts(asked, file.size());
        PartOpener opener = null;
        if (parts != null) {
            opener = parts.isEmpty() ? null : assets.parts(file.handle());
            asked = parts.isEmpty() ? null : parts.get(0).range();
        }
        Opened opened;
        try {
            opened = opener == null ? assets.open(file.handle(), asked) : opener.open(asked);
        } catch (IOException e) {
            log.warn("[native] release file not opened: {}", e.getClass().getSimpleName());
            error(response, HttpStatus.BAD_GATEWAY, "native.releasesUnavailable", "the release file could not be opened", true);
            return;
        }
        try (opened) {
            if (opened.status() != 200 && opened.status() != 206 && opened.status() != 416) {
                error(response, HttpStatus.BAD_GATEWAY, "native.releasesUnavailable", "the release file could not be opened", true);
                return;
            }
            if (opener != null && opened.status() == 206) {
                relayParts(opener, opened, parts, file, attachment, response);
                return;
            }
            response.setStatus(opened.status());
            opened.headers().forEach(response::setHeader);
            response.setContentType(contentType(file.name()));
            describe(file, attachment, response);
            OutputStream out = response.getOutputStream();
            try {
                opened.body().transferTo(out);
            } catch (IOException e) {
                // 받는 쪽이 멈췄거나 출처가 끊었다 — 응답은 이미 나가고 있다.
                log.debug("[native] release file transfer ended: {}", e.getClass().getSimpleName());
            }
        }
    }

    /** 이미 읽어 둔 바이트로 답한다. */
    static void send(byte[] body, ReleaseFile file, HttpServletResponse response) throws IOException {
        response.setContentType(contentType(file.name()));
        response.setContentLength(body.length);
        describe(file, false, response);
        response.getOutputStream().write(body);
    }

    private static void describe(ReleaseFile file, boolean attachment, HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "private, no-store");
        if (attachment) {
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''"
                    + URLEncoder.encode(file.name(), StandardCharsets.UTF_8).replace("+", "%20"));
        }
    }

    // 길이를 미리 말하지 않는다: 도중에 출처가 끊기면 닫는 경계 없이 끝나고, 받는 쪽은 그것으로 다 오지 않았음을 안다.
    private static void relayParts(PartOpener opener, Opened first, List<Part> parts, ReleaseFile file, boolean attachment,
                                   HttpServletResponse response) throws IOException {
        if (!holds(first, parts.get(0))) {
            error(response, HttpStatus.BAD_GATEWAY, "native.releasesUnavailable", "the release file could not be opened", true);
            return;
        }
        String boundary = UUID.randomUUID().toString().replace("-", "");
        response.setStatus(206);
        response.setContentType("multipart/byteranges; boundary=" + boundary);
        response.setHeader(HttpHeaders.ACCEPT_RANGES, "bytes");
        describe(file, attachment, response);
        OutputStream out = response.getOutputStream();
        try {
            String before = "--";
            for (Part part : parts) {
                try (Opened opened = part == parts.get(0) ? first : opener.open(part.range())) {
                    if (!holds(opened, part)) {
                        log.warn("[native] release file part not opened: {}", opened.status());
                        return;
                    }
                    out.write((before + boundary + "\r\nContent-Type: " + contentType(file.name()) + "\r\nContent-Range: bytes "
                            + part.first() + "-" + part.last() + "/" + file.size() + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                    if (copy(opened.body(), out, part.last() - part.first() + 1) > 0) {
                        log.warn("[native] release file part ended early");
                        return;
                    }
                }
                before = "\r\n--";
            }
            out.write((before + boundary + "--\r\n").getBytes(StandardCharsets.US_ASCII));
        } catch (IOException e) {
            log.debug("[native] release file transfer ended: {}", e.getClass().getSimpleName());
        }
    }

    private static boolean holds(Opened opened, Part part) {
        return opened.status() == 206
                && opened.headers().getOrDefault("content-range", "").startsWith("bytes " + part.first() + "-" + part.last() + "/");
    }

    // 못 채운 바이트 수.
    private static long copy(InputStream in, OutputStream out, long length) throws IOException {
        byte[] buffer = new byte[16 * 1024];
        long left = length;
        while (left > 0) {
            int n = in.read(buffer, 0, (int) Math.min(buffer.length, left));
            if (n < 0) {
                break;
            }
            out.write(buffer, 0, n);
            left -= n;
        }
        return left;
    }

    /** 파일 안의 구간 하나 — 끝 포함. */
    record Part(long first, long last) {
        String range() {
            return "bytes=" + first + "-" + last;
        }
    }

    /**
     * 여러 구간을 파일 안의 것으로 푼 목록. 앞에서 뒤로 겹치지 않게 가는 것만 푼다 — 그 밖의 것, 파일 밖인 것, 너무 많은 것은 빈 목록이고
     * 받는 쪽에 전체를 준다.
     */
    static List<Part> parts(String range, long size) {
        String[] specs = range.substring(range.indexOf('=') + 1).split(",");
        if (specs.length > PARTS_MAX) {
            return List.of();
        }
        List<Part> parts = new ArrayList<>();
        long next = 0;
        for (String spec : specs) {
            Matcher m = CLOSED.matcher(spec.trim());
            if (!m.matches()) {
                return List.of();
            }
            long first = Long.parseLong(m.group(1));
            long last = Long.parseLong(m.group(2));
            if (first < next || last < first || last >= size) {
                return List.of();
            }
            parts.add(new Part(first, last));
            next = last + 1;
        }
        return parts;
    }

    static String contentType(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".apk")) {
            return "application/vnd.android.package-archive";
        }
        return lower.endsWith(".yml") || lower.endsWith(".yaml") ? "text/yaml; charset=utf-8" : MediaType.APPLICATION_OCTET_STREAM_VALUE;
    }

    static void error(HttpServletResponse response, HttpStatus status, String code, String message, boolean retryable) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        JsonMappers.DEFAULT.writeValue(response.getOutputStream(), new ErrorEnvelope(code, message, retryable, null));
    }
}
