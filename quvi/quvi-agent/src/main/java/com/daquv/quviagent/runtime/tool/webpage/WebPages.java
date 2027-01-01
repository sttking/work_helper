package com.daquv.quviagent.runtime.tool.webpage;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.IDN;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MalformedURLException;
import java.net.Proxy;
import java.net.Socket;
import java.net.URI;
import java.net.URL;
import java.net.UnknownHostException;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

import com.daquv.quviagent.llm.egress.SocketHttpExchange;
import com.daquv.quviagent.support.PublicAddresses;

/**
 * 공개 웹의 주소 하나를 GET 으로 받는다. 요청이 이 서버에서 나가므로 사내망에 닿지 않아야 한다 — 이름이 풀린 주소가 모두 공인일 때만,
 * 확인한 그 주소로 붙고, 리다이렉트마다 처음부터 다시 확인한다. 사람의 것(토큰·쿠키)은 아무것도 싣지 않는다.
 */
public class WebPages {

    static final int MAX_URL_CHARS = 4_000;
    private static final int MAX_REDIRECTS = 10;
    // 공개 사이트는 보안 정책·쿠키 header 만으로 16KB 를 넘기도 한다.
    private static final int MAX_HEAD_BYTES = 128 * 1024;
    private static final long CONNECT_MS = 10_000;
    private static final Set<Integer> REDIRECTS = Set.of(301, 302, 303, 307, 308);
    private static final Pattern HOST = Pattern.compile("[A-Za-z0-9.-]+|\\[[0-9A-Fa-f:.]+]");
    private static final String URL_PUNCTUATION = "-._~:/?#[]@!$&'()*+,;=";
    private static final Map<String, String> HEADERS = Map.of(
            "User-Agent", "Mozilla/5.0 (compatible; quring)",
            "Accept", "text/html,application/xhtml+xml,text/markdown,text/plain;q=0.9,*/*;q=0.8",
            "Accept-Encoding", "identity");

    /**
     * @param url         리다이렉트를 따라간 마지막 주소
     * @param contentType 서버가 말한 그대로, 없으면 빈 글
     * @param cut         상한에서 끊은 앞부분이다
     */
    public record Response(String url, String contentType, String contentDisposition, byte[] body, boolean cut) {}

    /** 받지 못했다 — 글은 모델에게 그대로 간다. */
    public static class FetchException extends Exception {
        public FetchException(String message) {
            super(message);
        }
    }

    /** 부를 수 없는 주소다(꼴·scheme). */
    public static final class BadAddressException extends FetchException {
        BadAddressException(String message) {
            super(message);
        }
    }

    /** 공개 웹의 주소가 아니라 붙지 않았다. */
    public static final class NotPublicException extends FetchException {
        NotPublicException(String message) {
            super(message);
        }
    }

    interface Resolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    interface Connector {
        Socket connect(InetAddress address, int port, int timeoutMs) throws IOException;
    }

    private final long timeoutMs;
    private final int maxBytes;
    private final Resolver resolver;
    private final Connector connector;

    public WebPages(long timeoutMs, int maxBytes) {
        this(timeoutMs, maxBytes, InetAddress::getAllByName, WebPages::direct);
    }

    WebPages(long timeoutMs, int maxBytes, Resolver resolver, Connector connector) {
        if (timeoutMs <= 0 || maxBytes <= 0 || maxBytes == Integer.MAX_VALUE) {
            throw new IllegalArgumentException("web-fetch 의 timeout-ms·max-bytes 는 양수다");
        }
        this.timeoutMs = timeoutMs;
        this.maxBytes = maxBytes;
        this.resolver = resolver;
        this.connector = connector;
    }

    public Response get(String address) throws FetchException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        URI uri = parse(address);
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            SocketHttpExchange.Bytes r = once(uri, deadline);
            String location = r.headers().firstValue("location").orElse(null);
            if (REDIRECTS.contains(r.status()) && location != null) {
                uri = next(uri, location);
                continue;
            }
            if (r.status() / 100 != 2) {
                throw new FetchException("HTTP " + r.status() + " from " + uri);
            }
            return decoded(uri, r);
        }
        throw new FetchException("more than " + MAX_REDIRECTS + " redirects");
    }

    private SocketHttpExchange.Bytes once(URI uri, long deadline) throws FetchException {
        String host = uri.getHost();
        InetAddress[] addresses;
        try {
            addresses = resolver.resolve(host.startsWith("[") ? host.substring(1, host.length() - 1) : host);
        } catch (UnknownHostException e) {
            throw new FetchException("the name " + host + " could not be resolved");
        }
        for (InetAddress a : addresses) {
            if (!PublicAddresses.isPublic(a)) {
                throw new NotPublicException(host + " is not an address on the public web, so it was not opened");
            }
        }
        try {
            // 다시 이름을 풀지 않는다 — 확인한 뒤 DNS 가 바뀌면 확인하지 않은 곳에 붙는다.
            Socket socket = connect(addresses, uri, deadline);
            return SocketHttpExchange.get(socket, uri, HEADERS, remainingMs(deadline), MAX_HEAD_BYTES, maxBytes);
        } catch (HttpTimeoutException e) {
            throw new FetchException("no complete answer from " + host + " within " + timeoutMs + " ms");
        } catch (IOException e) {
            throw new FetchException("could not read from " + host + ": "
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
    }

    private Socket connect(InetAddress[] addresses, URI uri, long deadline) throws IOException {
        int port = uri.getPort() >= 0 ? uri.getPort() : "https".equals(uri.getScheme()) ? 443 : 80;
        IOException last = new UnknownHostException(uri.getHost());
        for (InetAddress address : addresses) {
            try {
                return connector.connect(address, port, (int) Math.min(CONNECT_MS, remainingMs(deadline)));
            } catch (IOException e) {
                last = e;
            }
        }
        throw last;
    }

    private static Socket direct(InetAddress address, int port, int timeoutMs) throws IOException {
        // JVM 의 SOCKS 설정을 타지 않는다 — 프록시를 거치면 확인한 주소로 붙는다고 말할 수 없다.
        Socket socket = new Socket(Proxy.NO_PROXY);
        try {
            socket.connect(new InetSocketAddress(address, port), timeoutMs);
            return socket;
        } catch (IOException e) {
            socket.close();
            throw e;
        }
    }

    private static long remainingMs(long deadline) {
        return Math.max(1, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()));
    }

    private static URI next(URI from, String location) throws FetchException {
        // header 는 ISO-8859-1 로 읽혔다 — 한글 주소를 그대로 싣는 서버는 UTF-8 바이트를 보낸다.
        String target = new String(location.getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.UTF_8);
        try {
            return parse(new URL(from.toURL(), target).toString());
        } catch (MalformedURLException e) {
            throw new BadAddressException("it redirected to an address that is not http or https");
        }
    }

    /** 사람이 붙여 넣는 꼴(한글 경로·도메인, 빈칸)을 요청에 실을 수 있는 주소로 — 이름과 port 는 여기서 정한 것으로만 붙는다. */
    static URI parse(String address) throws BadAddressException {
        String s = address.strip();
        if (s.length() > MAX_URL_CHARS) {
            throw new BadAddressException("the address is longer than " + MAX_URL_CHARS + " characters");
        }
        try {
            URL url = new URL(s);
            String scheme = url.getProtocol().toLowerCase(Locale.ROOT);
            if (!"http".equals(scheme) && !"https".equals(scheme)) {
                throw new BadAddressException("only http and https addresses are read");
            }
            if (url.getUserInfo() != null) {
                throw new BadAddressException("an address that carries a user name or password is not read");
            }
            String host = url.getHost().startsWith("[") ? url.getHost() : IDN.toASCII(url.getHost());
            if (!HOST.matcher(host).matches()) {
                throw new BadAddressException("the address has no valid host name");
            }
            String path = url.getPath().isEmpty() ? "/" : url.getPath();
            URI uri = URI.create(scheme + "://" + host.toLowerCase(Locale.ROOT)
                    + (url.getPort() >= 0 ? ":" + url.getPort() : "") + encoded(path)
                    + (url.getQuery() == null ? "" : "?" + encoded(url.getQuery())));
            if (uri.getHost() == null || uri.getPort() > 65_535) {
                throw new BadAddressException("the address has no valid host name");
            }
            return uri;
        } catch (MalformedURLException | IllegalArgumentException e) {
            throw new BadAddressException("not a complete http or https address");
        }
    }

    private static String encoded(String part) {
        StringBuilder out = new StringBuilder(part.length());
        for (int i = 0; i < part.length(); ) {
            int c = part.codePointAt(i);
            int width = Character.charCount(c);
            boolean escape = c == '%' && i + 2 < part.length() && Character.digit(part.charAt(i + 1), 16) >= 0
                    && Character.digit(part.charAt(i + 2), 16) >= 0;
            if (escape || c < 0x80 && (Character.isLetterOrDigit(c) || URL_PUNCTUATION.indexOf(c) >= 0 && c != '#'
                    && c != '[' && c != ']')) {
                out.append((char) c);
            } else {
                for (byte b : part.substring(i, i + width).getBytes(StandardCharsets.UTF_8)) {
                    out.append(String.format("%%%02X", b & 0xff));
                }
            }
            i += width;
        }
        return out.toString();
    }

    private Response decoded(URI uri, SocketHttpExchange.Bytes r) throws FetchException {
        String encoding = r.headers().firstValue("content-encoding").orElse("identity").strip().toLowerCase(Locale.ROOT);
        byte[] body = r.body();
        boolean cut = r.cut();
        if (encoding.equals("gzip") || encoding.equals("x-gzip")) {
            // 압축하지 말라고 해도 압축해 보내는 서버가 있다. 푼 크기에도 같은 상한이 걸린다.
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(body))) {
                byte[] chunk = new byte[8192];
                for (int n = in.read(chunk); n >= 0; n = in.read(chunk)) {
                    int room = maxBytes - out.size();
                    out.write(chunk, 0, Math.min(n, room));
                    if (n > room) {
                        cut = true;
                        break;
                    }
                }
            } catch (EOFException e) {
                cut = true;
            } catch (IOException e) {
                throw new FetchException("the answer from " + uri.getHost() + " could not be decompressed");
            }
            body = out.toByteArray();
        } else if (!encoding.isEmpty() && !encoding.equals("identity")) {
            throw new FetchException("the answer from " + uri.getHost() + " is compressed in a way that is not read ("
                    + encoding + ")");
        }
        return new Response(uri.toString(), r.headers().firstValue("content-type").orElse(""),
                r.headers().firstValue("content-disposition").orElse(""), body, cut);
    }
}
