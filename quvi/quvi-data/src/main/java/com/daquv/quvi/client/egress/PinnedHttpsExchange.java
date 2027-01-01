package com.daquv.quvi.client.egress;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * 이름을 다시 풀지 않고 호출자가 준 IP 로만 붙는 HTTPS/1.1 POST 한 번. SNI·hostname 검증·{@code Host} 는 URL 의 이름 그대로고,
 * 응답은 상태와 본문 앞부분만 읽는다. 리다이렉트는 따라가지 않는다(3xx 를 그대로 준다).
 */
// why: java.net.http 는 붙을 IP 를 받지 않고 연결할 때 이름을 다시 푼다 — 주소를 확인한 뒤 DNS 가 바뀌면(rebinding) 확인하지
// 않은 곳에 붙는다. 그 확인이 뜻을 갖는 호출만 이 길을 탄다.
final class PinnedHttpsExchange {

    private static final int DEFAULT_PORT = 443;
    private static final int MAX_HEAD_BYTES = 16 * 1024;
    // java.net.http 가 호출자에게 받지 않는 header 와 같다 — 요청의 틀은 여기서 정한다.
    private static final Set<String> RESTRICTED_HEADERS = Set.of("host", "content-length", "connection", "expect",
            "transfer-encoding", "upgrade");

    // 읽기 timeout 은 쓰기를 묶지 못한다 — 받는 쪽이 받기를 멈추면 write 가 끝나지 않으므로 전체 한도에서 소켓을 닫는다.
    private static final ScheduledExecutorService DEADLINE = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "egress-pinned-deadline");
        thread.setDaemon(true);
        return thread;
    });

    private PinnedHttpsExchange() {
    }

    /** 계약: {@code addresses} 는 앞에서부터 시도하고 연결이 거절되면 다음으로 간다. 비면 {@link UnknownHostException}. */
    static HttpResponse<String> post(SSLSocketFactory tls, URI uri, List<InetAddress> addresses, byte[] body,
            Map<String, String> headers, long totalTimeoutMs, int maxBodyBytes) throws IOException {
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null) {
            throw new IllegalArgumentException("https URL required: " + EgressHttpClient.shown(uri));
        }
        byte[] head = requestHead(uri, headers, body.length);
        if (addresses.isEmpty()) {
            throw new UnknownHostException(uri.getHost());
        }
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(totalTimeoutMs);
        int port = uri.getPort() >= 0 ? uri.getPort() : DEFAULT_PORT;
        ConnectException refused = null;
        for (InetAddress address : addresses) {
            Socket raw = new Socket();
            ScheduledFuture<?> guard = DEADLINE.schedule(() -> closeQuietly(raw), remainingMs(deadline), TimeUnit.MILLISECONDS);
            try {
                raw.connect(new InetSocketAddress(address, port), (int) Math.max(1, remainingMs(deadline)));
                try (SSLSocket socket = (SSLSocket) tls.createSocket(raw, bare(uri.getHost()), port, true)) {
                    return exchange(socket, uri, head, body, maxBodyBytes);
                }
            } catch (SocketTimeoutException e) {
                throw timeout(uri, totalTimeoutMs);
            } catch (ConnectException e) {
                if (expired(deadline)) throw timeout(uri, totalTimeoutMs);
                refused = e;
            } catch (IOException e) {
                if (expired(deadline)) throw timeout(uri, totalTimeoutMs);
                throw e;
            } finally {
                guard.cancel(false);
                closeQuietly(raw);
            }
        }
        throw refused;
    }

    private static HttpResponse<String> exchange(SSLSocket socket, URI uri, byte[] head, byte[] body, int maxBodyBytes)
            throws IOException {
        SSLParameters parameters = socket.getSSLParameters();
        parameters.setEndpointIdentificationAlgorithm("HTTPS");
        String host = bare(uri.getHost());
        if (!isLiteral(host)) {
            try {
                parameters.setServerNames(List.of(new SNIHostName(host)));
            } catch (IllegalArgumentException notAnSniName) {
                // SNI 에 실을 수 없는 이름(밑줄 등)은 SNI 없이 간다 — hostname 검증은 그대로 한다.
            }
        }
        socket.setSSLParameters(parameters);
        socket.startHandshake();

        OutputStream out = socket.getOutputStream();
        out.write(head);
        out.write(body);
        out.flush();

        InputStream in = new BufferedInputStream(socket.getInputStream());
        int[] headBudget = {MAX_HEAD_BYTES};
        int status;
        Map<String, List<String>> fields;
        do {
            status = statusOf(readLine(in, headBudget));
            fields = readFields(in, headBudget);
        } while (status / 100 == 1);  // 1xx 중간 응답은 건너뛴다
        String text = status == 204 || status == 304 ? "" : readBody(in, fields, maxBodyBytes);
        return new PinnedResponse(status, uri, HttpHeaders.of(fields, (name, value) -> true), text, socket.getSession());
    }

    private static byte[] requestHead(URI uri, Map<String, String> headers, int contentLength) {
        String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
        if (uri.getRawQuery() != null) path += "?" + uri.getRawQuery();
        StringBuilder head = new StringBuilder("POST ").append(path).append(" HTTP/1.1\r\n");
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
        head.append("Content-Length: ").append(contentLength).append("\r\n");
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

    private static String readBody(InputStream in, Map<String, List<String>> fields, int max) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        String encoding = last(fields, "transfer-encoding");
        String length = last(fields, "content-length");
        if (encoding != null && encoding.toLowerCase(Locale.ROOT).contains("chunked")) {
            int[] budget = {MAX_HEAD_BYTES};
            while (buffer.size() < max) {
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
        return buffer.toString(StandardCharsets.UTF_8);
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

    private static String bare(String host) {
        return host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
    }

    private static boolean isLiteral(String host) {
        return host.indexOf(':') >= 0 || host.chars().allMatch(c -> c == '.' || Character.isDigit(c));
    }

    private static long remainingMs(long deadline) {
        return Math.max(0, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()));
    }

    private static boolean expired(long deadline) {
        return System.nanoTime() - deadline >= 0;
    }

    private static HttpTimeoutException timeout(URI uri, long totalTimeoutMs) {
        return new HttpTimeoutException("egress response not complete within " + totalTimeoutMs + "ms: "
                + EgressHttpClient.shown(uri));
    }

    private static void closeQuietly(Socket socket) {
        try {
            socket.close();
        } catch (IOException ignored) {
            // 닫는 중의 실패는 볼 것이 없다
        }
    }

    private record PinnedResponse(int statusCode, URI uri, HttpHeaders headers, String body, SSLSession session)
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
            return Optional.of(session);
        }

        @Override
        public HttpClient.Version version() {
            return HttpClient.Version.HTTP_1_1;
        }
    }
}
