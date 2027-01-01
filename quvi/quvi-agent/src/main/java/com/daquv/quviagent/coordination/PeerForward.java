package com.daquv.quviagent.coordination;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Collections;
import java.util.Locale;
import java.util.Set;

import com.daquv.quviagent.llm.egress.EgressTls;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 받은 HTTP 요청을 다른 인스턴스에 그대로 다시 보내고 그 답을 그대로 돌려준다. 신원은 요청이 든 것(토큰·쿠키) 그대로이고 받는 쪽이 다시
 * 검증한다 — 이 다리는 아무 권한도 더하지 않는다.
 *
 * <p>계약: 넘어온 요청({@link #forwarded})은 다시 넘기지 않는다. 헤더는 밖에서도 붙일 수 있지만, 붙이면 넘겨지지 않을 뿐이다.
 */
public final class PeerForward {

    public static final String HEADER = "X-Quring-Forwarded-By";
    // JDK 의 클라이언트가 스스로 정하거나 한 구간에만 뜻이 있는 헤더.
    private static final Set<String> NOT_PASSED = Set.of("host", "connection", "content-length", "expect", "upgrade",
            "transfer-encoding", "keep-alive", "te", "trailer", "proxy-connection", HEADER.toLowerCase(Locale.ROOT));

    /** 요청이 그 인스턴스에 닿지 않았다 — 아무 일도 일어나지 않았으므로 다시 보내도 된다. */
    public static final class Unreached extends IOException {
        Unreached(URI peer, IOException cause) {
            super("instance at " + peer.getAuthority() + " did not answer", cause);
        }
    }

    // 초당 64KB — 느린 회선의 휴대폰.
    private static final long SLOW_LINE_BYTES_PER_MS = 64;

    private final String self;
    private final Duration timeout;
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofSeconds(3))
            .sslParameters(EgressTls.verifyingParameters()).build();

    /** @param timeout 답의 머리가 올 때까지 기다리는 시간. 넘기는 요청은 본문이 큰 만큼 더 기다린다 */
    public PeerForward(AgentInstance self, Duration timeout) {
        this.self = self.instanceId();
        this.timeout = timeout;
    }

    public static boolean forwarded(HttpServletRequest request) {
        return request.getHeader(HEADER) != null;
    }

    /**
     * @throws Unreached 연결하지 못했다. 답은 아직 쓰지 않았다
     * @throws IOException 보낸 뒤에 끊겼다 — 저쪽이 했는지 모른다
     */
    public void send(URI peer, HttpServletRequest request, HttpServletResponse response) throws IOException {
        String query = request.getQueryString();
        URI target = URI.create(peer + request.getRequestURI() + (query == null ? "" : "?" + query));
        long length = request.getContentLengthLong();
        // 이 시계는 본문이 올라가는 동안에도 간다.
        HttpRequest.Builder out = HttpRequest.newBuilder(target)
                .timeout(timeout.plusMillis(Math.max(0, length) / SLOW_LINE_BYTES_PER_MS)).header(HEADER, self);
        for (String name : Collections.list(request.getHeaderNames())) {
            if (!NOT_PASSED.contains(name.toLowerCase(Locale.ROOT))) {
                Collections.list(request.getHeaders(name)).forEach(value -> out.header(name, value));
            }
        }
        InputStream body = request.getInputStream();
        out.method(request.getMethod(), length == 0 || length < 0 && request.getHeader("Transfer-Encoding") == null
                ? HttpRequest.BodyPublishers.noBody()
                : length > 0 ? HttpRequest.BodyPublishers.fromPublisher(HttpRequest.BodyPublishers.ofInputStream(() -> body), length)
                        : HttpRequest.BodyPublishers.ofInputStream(() -> body));
        HttpResponse<InputStream> answer = exchange(peer, out.build(), HttpResponse.BodyHandlers.ofInputStream());
        response.setStatus(answer.statusCode());
        answer.headers().map().forEach((name, values) -> {
            if (!name.startsWith(":") && !NOT_PASSED.contains(name.toLowerCase(Locale.ROOT))) {
                values.forEach(value -> response.addHeader(name, value));
            }
        });
        answer.headers().firstValueAsLong("content-length").ifPresent(response::setContentLengthLong);
        try (InputStream in = answer.body(); OutputStream to = response.getOutputStream()) {
            in.transferTo(to);
        }
    }

    /** 인스턴스끼리의 문({@code /internal/instance/…})에 JSON 을 보낸다. */
    public HttpResponse<String> post(URI peer, String path, String key, String json) throws IOException {
        return post(peer, path, key, json, timeout);
    }

    /** @param within 답이 올 때까지 기다리는 시간 */
    public HttpResponse<String> post(URI peer, String path, String key, String json, Duration within) throws IOException {
        return exchange(peer, HttpRequest.newBuilder(URI.create(peer + path)).timeout(within).header(HEADER, self)
                .header("Authorization", "Bearer " + key).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private <T> HttpResponse<T> exchange(URI peer, HttpRequest request, HttpResponse.BodyHandler<T> as)
            throws IOException {
        try {
            return http.send(request, as);
        } catch (ConnectException | HttpConnectTimeoutException e) {
            throw new Unreached(peer, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted while another instance answered", e);
        }
    }
}
