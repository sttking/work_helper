package com.daquv.quviagent.llm.egress;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * 이미 열린 연결 하나로 보내는 HTTP/1.1 요청 한 번 — https 면 TLS 를 여기서 맺는다(상대의 이름은 연결한 쪽이 아니라 URL 이 정한다).
 * 연결은 이 요청에만 쓰고 닫는다. 리다이렉트는 따라가지 않는다(3xx 를 그대로 준다).
 */
// why: java.net.http 는 호출자가 연 연결을 받지 않는다 — 주소를 고정한 호출과 다른 기계를 거쳐 연 연결이 이 길을 탄다.
public final class SocketHttpExchange {

    private static final int MAX_HEAD_BYTES = 16 * 1024;
    // java.net.http 가 호출자에게 받지 않는 header 와 같다 — 요청의 틀은 여기서 정한다.
    private static final Set<String> RESTRICTED_HEADERS = Set.of("host", "content-length", "connection", "expect",
            "transfer-encoding", "upgrade");

    private SocketHttpExchange() {
    }

    /**
     * 계약: {@code raw} 는 {@code uri} 의 host·port 로 이미 연결돼 있고, 어떻게 끝나든 이 메서드가 닫는다. 본문은 {@code maxBodyBytes} 에서
     * 읽기를 끊고 앞부분만 준다.
     *
     * @param body          없는 요청이면 null
     * @param verify        https 상대의 인증서와 이름을 확인한다
     * @param headTimeoutMs 응답의 머리를 다 받을 때까지의 한도
     * @param bodyBounded   본문까지 {@code headTimeoutMs} 안에 받아야 한다. 아니면 본문에는 한도가 없다 — 오래 걸리는 도구의 응답 스트림이다
     */
    public static HttpResponse<String> send(Socket raw, String method, URI uri, Map<String, String> headers, byte[] body,
            boolean verify, long headTimeoutMs, boolean bodyBounded, int maxBodyBytes) throws IOException {
        return send(raw, method, uri, headers, body, verify, headTimeoutMs, bodyBounded ? headTimeoutMs : 0, maxBodyBytes);
    }

    /** @param wholeTimeoutMs 본문까지 다 받을 때까지의 한도. 0 이면 본문에는 한도가 없다 */
    public static HttpResponse<String> send(Socket raw, String method, URI uri, Map<String, String> headers, byte[] body,
            boolean verify, long headTimeoutMs, long wholeTimeoutMs, int maxBodyBytes) throws IOException {
        return within(raw, uri, verify, headTimeoutMs, wholeTimeoutMs, (socket, headRead) ->
                exchange(socket, uri, requestHead(method, uri, headers, body), body, maxBodyBytes, headRead));
    }

    /** {@link #get} 의 응답 — 본문은 받은 바이트 그대로다. {@code cut} 이면 상한에서 끊은 앞부분이다. */
    public record Bytes(int status, HttpHeaders headers, byte[] body, boolean cut) {}

    /**
     * 본문을 글로 읽지 않고 바이트로 받는 GET 한 번. 계약: {@code raw} 는 {@link #send} 와 같고, https 상대의 인증서와 이름을 늘
     * 확인하며, 본문까지 {@code timeoutMs} 안에 받아야 한다.
     */
    public static Bytes get(Socket raw, URI uri, Map<String, String> headers, long timeoutMs, int maxHeadBytes,
            int maxBodyBytes) throws IOException {
        return within(raw, uri, true, timeoutMs, timeoutMs, (socket, headRead) -> {
            // 한 바이트 더 읽어 본다 — 상한과 크기가 똑같은 본문은 잘린 것이 아니다.
            Received r = roundTrip(socket, requestHead("GET", uri, headers, null), null, maxHeadBytes, maxBodyBytes + 1,
                    headRead);
            boolean cut = r.body().length > maxBodyBytes;
            return new Bytes(r.status(), headersOf(r.fields()), cut ? Arrays.copyOf(r.body(), maxBodyBytes) : r.body(), cut);
        });
    }

    private interface Exchange<T> {
        T over(Socket socket, Runnable headRead) throws IOException;
    }

    private static <T> T within(Socket raw, URI uri, boolean verify, long headTimeoutMs, long wholeTimeoutMs,
            Exchange<T> exchange) throws IOException {
        AtomicLong late = new AtomicLong();
        ScheduledFuture<?> head = closeAfter(raw, headTimeoutMs, late);
        ScheduledFuture<?> whole = wholeTimeoutMs > 0 ? closeAfter(raw, wholeTimeoutMs, late) : null;
        Runnable headRead = () -> head.cancel(false);
        try {
            if (!"https".equalsIgnoreCase(uri.getScheme())) {
                return exchange.over(raw, headRead);
            }
            SSLSocketFactory factory = verify ? SSLContext.getDefault().getSocketFactory()
                    : EgressTls.trustAllContext().getSocketFactory();
            try (SSLSocket socket = tls(factory, raw, uri, verify)) {
                return exchange.over(socket, headRead);
            }
        } catch (IOException e) {
            if (late.get() > 0) {
                throw new HttpTimeoutException("egress response not complete within " + late.get() + "ms: "
                        + EgressHttpClient.shown(uri));
            }
            throw e;
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("default SSLContext unavailable", e);
        } finally {
            head.cancel(false);
            if (whole != null) {
                whole.cancel(false);
            }
            PinnedHttpsExchange.closeQuietly(raw);
        }
    }

    private static ScheduledFuture<?> closeAfter(Socket raw, long timeoutMs, AtomicLong late) {
        return PinnedHttpsExchange.DEADLINE.schedule(() -> {
            late.compareAndSet(0, timeoutMs);
            PinnedHttpsExchange.closeQuietly(raw);
        }, timeoutMs, TimeUnit.MILLISECONDS);
    }

    static SSLSocket tls(SSLSocketFactory factory, Socket raw, URI uri, boolean verify) throws IOException {
        String host = bare(uri.getHost());
        int port = uri.getPort() >= 0 ? uri.getPort() : 443;
        SSLSocket socket = (SSLSocket) factory.createSocket(raw, host, port, true);
        SSLParameters parameters = socket.getSSLParameters();
        if (verify) {
            parameters.setEndpointIdentificationAlgorithm("HTTPS");
        }
        if (!isLiteral(host)) {
            try {
                parameters.setServerNames(List.of(new SNIHostName(host)));
            } catch (IllegalArgumentException notAnSniName) {
                // SNI 에 실을 수 없는 이름(밑줄 등)은 SNI 없이 간다 — hostname 검증은 그대로 한다.
            }
        }
        socket.setSSLParameters(parameters);
        socket.startHandshake();
        return socket;
    }

    /** @param headRead 응답의 머리를 다 읽었을 때 한 번 부른다 */
    static HttpResponse<String> exchange(Socket socket, URI uri, byte[] head, byte[] body, int maxBodyBytes,
            Runnable headRead) throws IOException {
        Received r = roundTrip(socket, head, body, MAX_HEAD_BYTES, maxBodyBytes, headRead);
        return new Response(r.status(), uri, headersOf(r.fields()), new String(r.body(), StandardCharsets.UTF_8),
                socket instanceof SSLSocket secured ? secured.getSession() : null);
    }

    private record Received(int status, Map<String, List<String>> fields, byte[] body) {}

    private static HttpHeaders headersOf(Map<String, List<String>> fields) {
        return HttpHeaders.of(fields, (name, value) -> true);
    }

    private static Received roundTrip(Socket socket, byte[] head, byte[] body, int maxHeadBytes, int maxBodyBytes,
            Runnable headRead) throws IOException {
        OutputStream out = socket.getOutputStream();
        out.write(head);
        if (body != null) {
            out.write(body);
        }
        out.flush();

        InputStream in = new BufferedInputStream(socket.getInputStream());
        int[] headBudget = {maxHeadBytes};
        int status;
        Map<String, List<String>> fields;
        do {
            status = statusOf(readLine(in, headBudget));
            fields = readFields(in, headBudget);
        } while (status / 100 == 1);  // 1xx 중간 응답은 건너뛴다
        headRead.run();
        return new Received(status, fields,
                status == 204 || status == 304 ? new byte[0] : readBody(in, fields, maxBodyBytes));
    }

    static byte[] requestHead(String method, URI uri, Map<String, String> headers, byte[] body) {
        String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
        if (uri.getRawQuery() != null) path += "?" + uri.getRawQuery();
        StringBuilder head = new StringBuilder(method).append(' ').append(path).append(" HTTP/1.1\r\n");
        head.append("Host: ").append(uri.getHost()).append(uri.getPort() >= 0 ? ":" + uri.getPort() : "").append("\r\n");
        if (headers != null) {
            headers.forEach((name, value) -> {
                if (name == null || value == null) return;
                if (RESTRICTED_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
                    throw new IllegalArgumentException("restricted header name: " + name);
                }
                if (!isToken(name) || value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0) {
                    throw new IllegalArgumentException("invalid header: " + name);
                }
                head.append(name).append(": ").append(value).append("\r\n");
            });
        }
        if (body != null) {
            head.append("Content-Length: ").append(body.length).append("\r\n");
        }
        head.append("Connection: close\r\n\r\n");
        return head.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static int statusOf(String line) throws IOException {
        // "HTTP/1.1 200 OK" — reason 은 없어도 된다.
        if (!line.startsWith("HTTP/1.") || line.length() < 12 || line.charAt(8) != ' ') {
            throw new IOException("malformed HTTP status line");
        }
        try {
            return Integer.parseInt(line.substring(9, 12));
        } catch (NumberFormatException e) {
            throw new IOException("malformed HTTP status line");
        }
    }

    private static Map<String, List<String>> readFields(InputStream in, int[] budget) throws IOException {
        Map<String, List<String>> fields = new LinkedHashMap<>();
        for (String line = readLine(in, budget); !line.isEmpty(); line = readLine(in, budget)) {
            int colon = line.indexOf(':');
            if (colon <= 0) throw new IOException("malformed HTTP header line");
            String name = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
            fields.computeIfAbsent(name, k -> new ArrayList<>()).add(line.substring(colon + 1).trim());
        }
        return fields;
    }

    private static byte[] readBody(InputStream in, Map<String, List<String>> fields, int max) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        String encoding = last(fields, "transfer-encoding");
        String length = last(fields, "content-length");
        if (encoding != null && encoding.toLowerCase(Locale.ROOT).contains("chunked")) {
            while (buffer.size() < max) {
                // 조각마다 새로 센다 — 긴 응답은 조각이 수천 개다.
                int[] budget = {MAX_HEAD_BYTES};
                String sizeLine = readLine(in, budget);
                int semicolon = sizeLine.indexOf(';');
                long size;
                try {
                    size = Long.parseLong((semicolon >= 0 ? sizeLine.substring(0, semicolon) : sizeLine).trim(), 16);
                } catch (NumberFormatException e) {
                    throw new IOException("malformed chunk size");
                }
                if (size <= 0) break;
                long room = max - buffer.size();
                copy(in, buffer, Math.min(size, room), true);
                if (size > room) break;
                readLine(in, budget);
            }
        } else if (length != null) {
            long declared;
            try {
                declared = Long.parseLong(length);
            } catch (NumberFormatException e) {
                throw new IOException("malformed Content-Length");
            }
            copy(in, buffer, Math.min(declared, max), true);
        } else {
            copy(in, buffer, max, false);
        }
        return buffer.toByteArray();
    }

    private static void copy(InputStream in, ByteArrayOutputStream to, long count, boolean exact) throws IOException {
        byte[] chunk = new byte[1024];
        long left = count;
        while (left > 0) {
            int n = in.read(chunk, 0, (int) Math.min(chunk.length, left));
            if (n < 0) {
                if (exact) throw new EOFException("response body ended early");
                return;
            }
            to.write(chunk, 0, n);
            left -= n;
        }
    }

    private static String readLine(InputStream in, int[] budget) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        for (int b = in.read(); b != '\n'; b = in.read()) {
            if (b < 0) throw new EOFException("response ended inside its head");
            if (--budget[0] < 0) throw new IOException("response head too large");
            line.write(b);
        }
        String text = line.toString(StandardCharsets.ISO_8859_1);
        return text.endsWith("\r") ? text.substring(0, text.length() - 1) : text;
    }

    private static String last(Map<String, List<String>> fields, String name) {
        List<String> values = fields.get(name);
        return values == null || values.isEmpty() ? null : values.get(values.size() - 1);
    }

    private static boolean isToken(String name) {
        if (name.isEmpty()) return false;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c <= ' ' || c >= 0x7f || "()<>@,;:\\\"/[]?={}".indexOf(c) >= 0) return false;
        }
        return true;
    }

    static String bare(String host) {
        return host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
    }

    private static boolean isLiteral(String host) {
        return host.indexOf(':') >= 0 || host.chars().allMatch(c -> c == '.' || Character.isDigit(c));
    }

    private record Response(int statusCode, URI uri, HttpHeaders headers, String body, SSLSession session)
            implements HttpResponse<String> {

        @Override
        public HttpRequest request() {
            return HttpRequest.newBuilder(uri).POST(HttpRequest.BodyPublishers.noBody()).build();
        }

        @Override
        public Optional<HttpResponse<String>> previousResponse() {
            return Optional.empty();
        }

        @Override
        public Optional<SSLSession> sslSession() {
            return Optional.ofNullable(session);
        }

        @Override
        public HttpClient.Version version() {
            return HttpClient.Version.HTTP_1_1;
        }
    }
}
