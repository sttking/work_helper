package com.daquv.quviagent.llm.egress;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.charset.StandardCharsets;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;

import com.daquv.quviagent.support.RenewingHttpClient;

import lombok.extern.slf4j.Slf4j;

/**
 * quvi-side outbound HTTP 의 단일 egress transport. 모든 비-LLM outbound(SQL Proxy·MCP·
 * OAuth)가 이 하나의 transport 를 공유한다 — TLS 신뢰는 {@link EgressTls} 한 곳에서
 * 결정되어 검증 skip 이 단일 플래그/SSLContext 로 수렴한다. 모든 호출은 대상 종류({@link EgressTarget})를 넘긴다 —
 * skip 을 줄지는 플래그와 대상 종류가 함께 정한다.
 *
 * <p>스택은 java.net.http(blocking {@code send}) — 기존 소비자들이 모두 {@code WebClient.block()}/
 * 동기 호출이라 비동기 의미 변화 0. connect timeout 은 client 단위, read timeout 은 호출별
 * {@code .timeout()} 으로 전달한다. (HTTP/1.1 — 임의 고객사 엔드포인트 호환성 우선.)
 */
@Slf4j
public class EgressHttpClient {

    private static final int MESSAGE_BODY_MAX_CHARS = 300;

    private final HttpClient skippableClient;
    private final HttpClient verifyingClient;
    private final boolean insecure;

    public EgressHttpClient(long connectTimeoutMs) {
        this.insecure = EgressTls.insecureEnabled();
        Duration connectTimeout = Duration.ofMillis(connectTimeoutMs);
        this.skippableClient = new RenewingHttpClient(() -> {
            HttpClient.Builder builder = HttpClient.newBuilder()
                    .version(HttpClient.Version.HTTP_1_1)
                    .connectTimeout(connectTimeout);
            if (insecure) {
                // hostname 검증 설정과 경고는 EgressTls 가 건다 — 여기서 다시 걸면 경고가 겹친다.
                builder = builder.sslContext(EgressTls.trustAllContext());
            }
            return builder.build();
        });
        this.verifyingClient = new RenewingHttpClient(() -> HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(connectTimeout)
                .sslParameters(EgressTls.verifyingParameters())
                .build());
    }

    private HttpClient clientFor(EgressTarget target) {
        return EgressTls.skips(target) ? skippableClient : verifyingClient;
    }

    /** 검증 skip 활성 여부(진단/테스트용). */
    public boolean isInsecure() {
        return insecure;
    }

    /** JSON POST. 2xx 면 body 반환, 그 외엔 status+body 를 담아 IOException. */
    public String postJson(EgressTarget target, String url, String jsonBody, Map<String, String> headers, long readTimeoutMs)
            throws IOException {
        HttpRequest.Builder b = base(url, readTimeoutMs)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8));
        applyHeaders(b, headers);
        return send(clientFor(target), b.build());
    }

    /** form-urlencoded POST (OAuth token 엔드포인트 등). */
    public String postForm(EgressTarget target, String url, Map<String, String> form, Map<String, String> headers, long readTimeoutMs)
            throws IOException {
        HttpRequest.Builder b = base(url, readTimeoutMs)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(formBody(form), StandardCharsets.UTF_8));
        applyHeaders(b, headers);
        return send(clientFor(target), b.build());
    }

    static String formBody(Map<String, String> form) {
        StringJoiner sj = new StringJoiner("&");
        for (Map.Entry<String, String> e : form.entrySet()) {
            sj.add(enc(e.getKey()) + "=" + enc(e.getValue()));
        }
        return sj.toString();
    }

    /** JSON GET. 2xx 면 body 반환, 그 외엔 status+body 를 담아 IOException. */
    public String getJson(EgressTarget target, String url, Map<String, String> headers, long readTimeoutMs) throws IOException {
        HttpRequest.Builder b = base(url, readTimeoutMs)
                .header("Accept", "application/json")
                .GET();
        applyHeaders(b, headers);
        return send(clientFor(target), b.build());
    }

    /**
     * raw POST — status code·응답 헤더·body 가 *모두* 필요한 호출자용(예: MCP 의 {@code Mcp-Session-Id}
     * 헤더 추출 + 404/401 상태 분기). 2xx 체크/예외 변환을 하지 않고 {@link HttpResponse} 를 그대로 준다.
     * Content-Type·Accept·Authorization 등 모든 헤더는 호출 측이 {@code headers} 로 지정한다.
     */
    public HttpResponse<String> postRaw(EgressTarget target, String url, String body, Map<String, String> headers,
            long readTimeoutMs) throws IOException {
        HttpRequest.Builder b = base(url, readTimeoutMs)
                .POST(HttpRequest.BodyPublishers.ofString(body == null ? "" : body, StandardCharsets.UTF_8));
        applyHeaders(b, headers);
        try {
            return exchange(clientFor(target), b.build(), HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("egress request interrupted: " + shown(url), e);
        }
    }

    /**
     * {@link #postRaw} 의 응답 본문 상한 판 — 받는 쪽을 믿을 수 없는 호출자용. 본문이 {@code maxBodyBytes} 를 넘으면 거기서 읽기를
     * 끊고 앞부분만 준다(잘렸는지는 알려주지 않는다 — 앞부분만으로 판단하는 호출자가 쓴다).
     *
     * <p>{@code totalTimeoutMs} 는 요청부터 본문을 다 받을 때까지의 전체 한도다. {@code postRaw} 의 timeout 은 응답 헤더까지만
     * 재므로, 본문을 찔끔찔끔 흘리는 받는 쪽이 호출 thread 를 붙잡는 걸 막지 못한다.
     */
    public HttpResponse<String> postRawCapped(EgressTarget target, String url, String body, Map<String, String> headers,
            long totalTimeoutMs, int maxBodyBytes) throws IOException {
        HttpRequest.Builder b = base(url, totalTimeoutMs)
                .POST(HttpRequest.BodyPublishers.ofString(body == null ? "" : body, StandardCharsets.UTF_8));
        applyHeaders(b, headers);
        return sendCapped(clientFor(target), b.build(), totalTimeoutMs, maxBodyBytes);
    }

    /**
     * {@link #postRawCapped} 의 주소 고정 판 — 이름을 다시 풀지 않고 호출자가 확인한 {@code addresses} 로만 붙는다(앞에서부터, 연결이
     * 거절되면 다음). 대상은 늘 {@link EgressTarget#PUBLIC} 이라 검증 skip 이 없고, 리다이렉트는 따라가지 않는다.
     */
    // client 가 준 주소는 이중화 후보가 아니라 호출 관찰(EndpointHealth)을 거치지 않는다.
    public HttpResponse<String> postPinnedCapped(String url, List<InetAddress> addresses, String body,
            Map<String, String> headers, long totalTimeoutMs, int maxBodyBytes) throws IOException {
        SSLSocketFactory tls;
        try {
            tls = SSLContext.getDefault().getSocketFactory();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("default SSLContext unavailable", e);
        }
        return PinnedHttpsExchange.post(tls, uri(url), addresses,
                (body == null ? "" : body).getBytes(StandardCharsets.UTF_8), headers, totalTimeoutMs, maxBodyBytes);
    }

    /**
     * {@link #getJson} 의 응답 본문 상한 판 — 받는 쪽을 믿을 수 없는 호출자용. 본문은 {@code maxBodyBytes} 에서 읽기를 끊고 앞부분만
     * 준다(잘렸는지는 알려주지 않는다). 비-2xx 는 {@code getJson} 처럼 {@link EgressHttpException}. {@code totalTimeoutMs} 는
     * {@link #postRawCapped} 와 같이 본문을 다 받을 때까지의 전체 한도다.
     */
    public String getJsonCapped(EgressTarget target, String url, Map<String, String> headers, long totalTimeoutMs,
            int maxBodyBytes) throws IOException {
        HttpRequest.Builder b = base(url, totalTimeoutMs)
                .header("Accept", "application/json")
                .GET();
        applyHeaders(b, headers);
        HttpResponse<String> response = sendCapped(clientFor(target), b.build(), totalTimeoutMs, maxBodyBytes);
        int sc = response.statusCode();
        if (sc >= 200 && sc < 300) {
            return response.body();
        }
        throw failure(response);
    }

    // exchange() 를 지나지 않으므로 호출 관찰(EndpointHealth)을 여기서 따로 한다.
    private static HttpResponse<String> sendCapped(HttpClient client, HttpRequest request, long totalTimeoutMs,
            int maxBodyBytes) throws IOException {
        CompletableFuture<HttpResponse<String>> pending = client
                .sendAsync(request, info -> new CappedStringSubscriber(maxBodyBytes));
        try {
            HttpResponse<String> response = pending.get(totalTimeoutMs, TimeUnit.MILLISECONDS);
            EndpointHealth.shared().observeStatus(request.uri().toString(), response.statusCode());
            return response;
        } catch (TimeoutException e) {
            pending.cancel(true);
            throw new HttpTimeoutException("egress response not complete within " + totalTimeoutMs + "ms: "
                    + shown(request.uri()));
        } catch (InterruptedException e) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            throw new IOException("egress request interrupted: " + shown(request.uri()), e);
        } catch (ExecutionException e) {
            EndpointHealth.shared().observeFailure(request.uri().toString(), e.getCause());
            if (e.getCause() instanceof IOException io) throw io;
            throw new IOException("egress request failed: " + shown(request.uri()), e.getCause());
        }
    }

    /**
     * raw 바이너리 — 임의 method(PUT/GET/DELETE) + {@code byte[]} 요청/응답. form/JSON 이 아닌 바이너리 페이로드나 요청별 서명 헤더가 필요한 호출자용. {@code postRaw} 와 동형으로 2xx 체크/예외 변환을 하지 않고
     * {@link HttpResponse} 를 그대로 준다 — 상태 분기(예: GET 404→empty)는 호출 측이 한다.
     *
     * <p>{@code Host}·{@code Content-Length} 등 restricted header 는 java.net.http 가 URI·body 에서 자동
     * 생성하므로 {@code headers} 로 넘기면 안 된다(예외 발생) — SigV4 서명은 그 자동 host 를 canonical 로
     * 계산하면 일치한다.
     */
    public HttpResponse<byte[]> sendBytes(EgressTarget target, String method, String url, byte[] body,
            Map<String, String> headers, long readTimeoutMs) throws IOException {
        HttpRequest.Builder b = base(url, readTimeoutMs)
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                                             : HttpRequest.BodyPublishers.ofByteArray(body));
        applyHeaders(b, headers);
        try {
            return exchange(clientFor(target), b.build(), HttpResponse.BodyHandlers.ofByteArray());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("egress request interrupted: " + shown(url), e);
        }
    }

    /**
     * raw 바이너리의 <b>파일</b> 판 — 요청 본문을 파일에서, 응답 본문을 파일로 흘린다.
     * {@code sendBytes} 와 같은 계약(2xx 체크 없음)이지만 페이로드가 heap 을 안 지난다. GB 급
     * 객체를 올리고 받는 호출이 소비자다 — 그걸 {@code byte[]} 로 올리는 게 off-DB store 로
     * 피하려던 바로 그 OOM 이다.
     *
     * @param body     요청 본문 파일. null 이면 본문 없음(GET/HEAD/DELETE)
     * @param download 응답 본문을 받을 파일. null 이면 응답 본문을 버린다.
     *                 <b>덮어쓴다</b> — 호출자가 temp 를 준다
     * @return 상태·헤더만 든 응답. 본문은 {@code download} 에 있다
     */
    public HttpResponse<Path> sendFile(EgressTarget target, String method, String url, Path body, Path download,
            Map<String, String> headers, long readTimeoutMs) throws IOException {
        HttpRequest.Builder b = base(url, readTimeoutMs)
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                                             : HttpRequest.BodyPublishers.ofFile(body));
        applyHeaders(b, headers);
        HttpResponse.BodyHandler<Path> handler = download == null
                ? HttpResponse.BodyHandlers.replacing(null)
                : HttpResponse.BodyHandlers.ofFile(download,
                        StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                        StandardOpenOption.TRUNCATE_EXISTING);
        try {
            return exchange(clientFor(target), b.build(), handler);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("egress request interrupted: " + shown(url), e);
        }
    }

    /**
     * 롱리브 GET — 응답 본문을 그대로 흘려보낸다(SSE 수신용). 다른 메서드와 달리 <b>read timeout 을
     * 걸지 않는다</b>: 이벤트 사이 유휴가 곧 정상이라 timeout 은 살아있는 스트림을 끊는다. connect
     * timeout 은 client 단위로 그대로 적용된다.
     *
     * <p><b>계약</b>: 반환된 {@code InputStream} 은 열린 소켓을 쥔다 — 호출자가 반드시 close 해야 한다.
     * 소비는 blocking 이고, 끊기면 read 가 끝(-1)을 주거나 {@code IOException} 이 난다.
     */
    // 줄로 끊는 건 호출자 몫이다 — ofLines() 는 줄 끝을 볼 때까지 한 줄을 다 모으므로, 줄바꿈 없이 흘리는 받는 쪽이
    // heap 을 채운다. 호출자는 상한을 두고 직접 끊어 읽는다.
    public HttpResponse<InputStream> getStream(EgressTarget target, String url, Map<String, String> headers) throws IOException {
        HttpRequest.Builder b = HttpRequest.newBuilder().uri(uri(url)).GET();
        applyHeaders(b, headers);
        try {
            return exchange(clientFor(target), b.build(), HttpResponse.BodyHandlers.ofInputStream());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("egress stream interrupted: " + shown(url), e);
        }
    }

    /**
     * 요청 본문을 흘려 보내고 응답 본문을 흘려 받는 한 번 — 읽는 시간 제한이 없다(clone·push 는 오래 걸린다). 리다이렉트는 따라가지 않고
     * 상태·헤더·본문을 그대로 준다.
     *
     * <p>계약: 반환된 {@code InputStream} 은 열린 소켓을 쥔다 — 호출자가 반드시 close 해야 한다. {@code body} 가 null 이면 본문 없음.
     * {@code Host}·{@code Content-Length} 는 java.net.http 가 만든다.
     */
    public HttpResponse<InputStream> sendStreaming(EgressTarget target, String method, String url,
            HttpRequest.BodyPublisher body, Map<String, String> headers) throws IOException {
        HttpRequest.Builder b = HttpRequest.newBuilder().uri(uri(url))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : body);
        applyHeaders(b, headers);
        try {
            return exchange(clientFor(target), b.build(), HttpResponse.BodyHandlers.ofInputStream());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("egress stream interrupted: " + shown(url), e);
        }
    }

    /**
     * failover 점검 한 번 — 상태 코드만 돌려주고 본문은 읽지 않고 끊는다. 호출 관찰({@link EndpointHealth})을 거치지 않는다: 점검 결과는
     * 점검하는 쪽이 매긴다.
     */
    int probe(EgressTarget target, String url, long timeoutMs) throws IOException, InterruptedException {
        HttpRequest request = base(url, timeoutMs).GET().build();
        // timeout 은 응답 헤더까지만 잰다 — 본문 끝을 기다리면 본문을 끝내지 않는 서버 하나가 점검 회차 전체를 붙잡는다.
        HttpResponse<InputStream> response = clientFor(target).send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream unread = response.body()) {
            return response.statusCode();
        }
    }

    private HttpRequest.Builder base(String url, long readTimeoutMs) {
        return HttpRequest.newBuilder()
                .uri(uri(url))
                .timeout(Duration.ofMillis(readTimeoutMs));
    }

    // URI.create 의 오류 문구는 주소 전체를 싣는다 — query 에 든 key 가 그 문구를 찍는 ERROR 줄로 샌다. 까닭과 자리만 남기고 원인은 잇지 않는다.
    static URI uri(String url) {
        try {
            return new URI(url);
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("invalid URL: " + e.getReason() + " at index " + e.getIndex());
        }
    }

    private static void applyHeaders(HttpRequest.Builder b, Map<String, String> headers) {
        if (headers != null) {
            headers.forEach((k, v) -> {
                if (k != null && v != null) {
                    b.header(k, v);
                }
            });
        }
    }

    // 모든 호출이 지나는 자리 — 이중화 후보로 등록된 주소의 상태 판단이 호출 결과를 여기서 본다(EndpointHealth).
    private static <T> HttpResponse<T> exchange(HttpClient client, HttpRequest request,
            HttpResponse.BodyHandler<T> handler) throws IOException, InterruptedException {
        try {
            HttpResponse<T> response = client.send(request, handler);
            EndpointHealth.shared().observeStatus(request.uri().toString(), response.statusCode());
            return response;
        } catch (IOException e) {
            EndpointHealth.shared().observeFailure(request.uri().toString(), e);
            throw e;
        }
    }

    private static String send(HttpClient client, HttpRequest request) throws IOException {
        try {
            HttpResponse<String> response = exchange(client, request, HttpResponse.BodyHandlers.ofString());
            int sc = response.statusCode();
            if (sc >= 200 && sc < 300) {
                return response.body();
            }
            // 비-2xx 는 status 를 실어 던진다(EgressHttpException ⊂ IOException — 기존 catch 투명).
            // 외부 원천 소멸(404) 등 상태 분기가 필요한 호출자만 statusCode() 를 본다.
            throw failure(response);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("egress request interrupted: " + shown(request.uri()), e);
        }
    }

    static EgressHttpException failure(HttpResponse<String> response) {
        int sc = response.statusCode();
        return new EgressHttpException(sc,
                "HTTP " + sc + " from " + shown(response.uri()) + ": " + head(response.body()), response.body());
    }

    // 예외 메시지는 호출자가 그대로 log·API 응답에 싣는다 — query string·user-info 에 든 credential 과 받는 쪽 본문이
    // 거기로 새지 않게 주소는 scheme·host·port·path 만, 본문은 앞부분만 싣는다. 전체 본문은 EgressHttpException#body.
    static String shown(String url) {
        try {
            return shown(URI.create(url));
        } catch (IllegalArgumentException | NullPointerException e) {
            return "(invalid URL)";
        }
    }

    static String shown(URI uri) {
        if (uri.getScheme() == null || uri.getHost() == null) {
            return "(invalid URL)";
        }
        String port = uri.getPort() >= 0 ? ":" + uri.getPort() : "";
        String path = uri.getRawPath() == null ? "" : uri.getRawPath();
        return uri.getScheme() + "://" + uri.getHost() + port + path;
    }

    private static String head(String body) {
        if (body == null || body.length() <= MESSAGE_BODY_MAX_CHARS) {
            return body;
        }
        return body.substring(0, MESSAGE_BODY_MAX_CHARS) + "…";
    }

    private static String enc(String s) {
        return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8);
    }

    /** 본문을 UTF-8 로 {@code max} 바이트까지만 모으고, 넘으면 구독을 취소해 연결을 끊는다. */
    private static final class CappedStringSubscriber implements HttpResponse.BodySubscriber<String> {
        private final int max;
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        private final CompletableFuture<String> result = new CompletableFuture<>();
        private Flow.Subscription subscription;
        private boolean finished;

        CappedStringSubscriber(int max) {
            this.max = max;
        }

        @Override
        public CompletableFuture<String> getBody() {
            return result;
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            subscription.request(Long.MAX_VALUE);
        }

        @Override
        public void onNext(List<ByteBuffer> items) {
            if (finished) return;
            for (ByteBuffer item : items) {
                int room = max - buffer.size();
                int take = Math.min(room, item.remaining());
                byte[] chunk = new byte[take];
                item.get(chunk);
                buffer.write(chunk, 0, take);
                if (item.hasRemaining() || buffer.size() >= max) {
                    finish();
                    return;
                }
            }
        }

        @Override
        public void onError(Throwable throwable) {
            finished = true;
            result.completeExceptionally(throwable);
        }

        @Override
        public void onComplete() {
            if (finished) return;
            finished = true;
            result.complete(buffer.toString(StandardCharsets.UTF_8));
        }

        private void finish() {
            finished = true;
            subscription.cancel();
            result.complete(buffer.toString(StandardCharsets.UTF_8));
        }
    }
}
