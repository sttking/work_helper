package com.daquv.quviagent.llm.common;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.UnaryOperator;

import lombok.extern.slf4j.Slf4j;

import com.daquv.quviagent.llm.egress.EgressTarget;
import com.daquv.quviagent.llm.egress.EndpointCandidates;
import com.daquv.quviagent.llm.egress.EndpointHealth;
import com.daquv.quviagent.llm.auth.RequestSigner;

@Slf4j
public class LlmHttpClient {

    /**
     * 백그라운드 메타데이터 조회(context window 등)용 기본 GET 타임아웃 — 빠르게 포기하고 fallback.
     * 질의 turn 중 캐시 miss 로 타는 경로라 길면 사용자 응답이 그만큼 늦어진다.
     */
    public static final Duration METADATA_TIMEOUT = Duration.ofSeconds(3);

    /**
     * 사용자가 버튼을 누르고 결과를 기다리는 진단 GET(모델 목록 조회 = 연결 테스트)용 타임아웃.
     * 백그라운드 fallback 이 없는 경로라 느린 회선/프록시에서 3s 로 잘리면 "연결 실패" 오진이 된다.
     */
    public static final Duration DIAGNOSTIC_TIMEOUT = Duration.ofSeconds(10);

    private static final ScheduledExecutorService STREAM_IDLE_WATCHDOG = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "llm-stream-idle-watchdog");
        t.setDaemon(true);
        return t;
    });

    private final HttpClient httpClient;
    private final LlmCallGate callGate;
    private final Duration requestTimeout;
    private final boolean useByteArrayBody;
    private final RequestSigner signer;
    // 후보 서버의 failover 점검이 받을 검증 skip 판단 — 이 client 가 skip 하는 곳(내부망 LLM provider)이면 점검도 skip 하고, 아니면 검증한다.
    private final EgressTarget egressTarget;
    /** 서버에 닿지 못한 호출을 이어 보낼 수 있는 곳 — 이 client 를 쓰는 LLM 설정에 적힌 후보뿐이다. */
    private final List<String> candidates;
    private final List<UnaryOperator<String>> urlModes;

    /** 기본 설정({@link Options#DEFAULT}). */
    public LlmHttpClient(LlmHttpTransport transport) {
        this(transport, RequestSigner.NONE);
    }

    /** 기본 설정에 요청 인증을 얹는다. */
    public LlmHttpClient(LlmHttpTransport transport, RequestSigner signer) {
        this(transport, Options.DEFAULT, signer);
    }

    public LlmHttpClient(LlmHttpTransport transport, Options options) {
        this(transport, options, RequestSigner.NONE);
    }

    /**
     * 공유 transport({@link LlmHttpTransport})에서 (version, connectTimeout, insecureTls) 키에 맞는
     * HttpClient 를 가져온다. requestTimeout·byteArrayBody 는 인스턴스별 상태.
     */
    public LlmHttpClient(LlmHttpTransport transport, Options options, RequestSigner signer) {
        this.httpClient = transport.clientFor(options.version(), options.connectTimeout(), options.insecureTls());
        this.callGate = transport.callGate();
        this.requestTimeout = options.requestTimeout();
        this.useByteArrayBody = options.byteArrayBody();
        this.signer = signer;
        this.egressTarget = options.insecureTls() ? EgressTarget.CUSTOMER_BOUNDARY : EgressTarget.PUBLIC;
        this.candidates = List.of();
        this.urlModes = List.of();
    }

    /**
     * 이 client 의 HTTP 설정 — {@link #DEFAULT} 에서 바꿀 것만 {@code with*} 로 고친다.
     *
     * @param insecureTls 서버 인증서 검증을 건너뛴다 — 고객사 사내 CA·self-signed 내부망 전용(vLLM/gateway). cert 체인만
     *        끄며 hostname 검증은 java.net.http 특성상 JVM 인자
     *        {@code -Djdk.internal.httpclient.disableHostnameVerification=true} 로만 확실히 꺼진다(EgressTls 참고).
     */
    public record Options(HttpClient.Version version, Duration connectTimeout, Duration requestTimeout,
                          boolean byteArrayBody, boolean insecureTls) {

        public static final Options DEFAULT =
                new Options(HttpClient.Version.HTTP_2, Duration.ofSeconds(30), Duration.ofSeconds(300), false, false);

        public Options withVersion(HttpClient.Version version) {
            return new Options(version, connectTimeout, requestTimeout, byteArrayBody, insecureTls);
        }

        public Options withConnectTimeout(Duration connectTimeout) {
            return new Options(version, connectTimeout, requestTimeout, byteArrayBody, insecureTls);
        }

        public Options withRequestTimeout(Duration requestTimeout) {
            return new Options(version, connectTimeout, requestTimeout, byteArrayBody, insecureTls);
        }

        public Options withByteArrayBody() {
            return new Options(version, connectTimeout, requestTimeout, true, insecureTls);
        }

        public Options withInsecureTls(boolean insecureTls) {
            return new Options(version, connectTimeout, requestTimeout, byteArrayBody, insecureTls);
        }
    }

    private LlmHttpClient(LlmHttpClient base, List<String> candidates, List<UnaryOperator<String>> urlModes) {
        this.httpClient = base.httpClient;
        this.callGate = base.callGate;
        this.requestTimeout = base.requestTimeout;
        this.useByteArrayBody = base.useByteArrayBody;
        this.signer = base.signer;
        this.egressTarget = base.egressTarget;
        this.candidates = candidates;
        this.urlModes = urlModes;
    }

    /**
     * 운영자가 적은 LLM 주소(LlmConfig#getUrlSpec — 쉼표로 이은 후보 목록)의 후보 사이에서 failover 하는 사본.
     * 이것을 거치지 않은 client 는 서버에 닿지 못하면 다른 서버로 보내지 않고 그대로 실패한다.
     */
    public LlmHttpClient withEndpoints(String urlSpec) {
        return withEndpoints(urlSpec, List.of());
    }

    /**
     * {@link #withEndpoints(String)} 에 이 client 가 운영자 주소에서 endpoint 를 만드는 규칙(예:
     * {@link OpenAiUrlNormalizer#chatCompletions})을 얹는다 — 후보마다 적은 형태가 달라도 다음 후보의 주소가 같은 endpoint 로
     * 수렴한다. 규칙을 주지 않으면 첫 후보 뒤에 붙인 경로를 다음 후보에 그대로 붙인다.
     */
    public LlmHttpClient withEndpoints(String urlSpec, List<UnaryOperator<String>> urlModes) {
        return new LlmHttpClient(this, List.copyOf(EndpointCandidates.parse(urlSpec)), List.copyOf(urlModes));
    }

    /**
     * HTTP GET 요청을 실행하고 2xx 응답이면 body를, 그 외이면 예외를 던집니다.
     *
     * <p>모델 메타데이터 조회(예: context window) 같은 부가 호출용 — LLM 응답 대기와 달리
     * 빠르게 실패해야 하므로 인스턴스 requestTimeout 대신 짧은 고정 타임아웃(3s)을 사용한다.</p>
     */
    public String get(String url, Map<String, String> headers) {
        return get(url, headers, METADATA_TIMEOUT);
    }

    /**
     * 타임아웃을 지정하는 GET. 실패 판정이 곧 사용자 응답인 진단 경로({@link #DIAGNOSTIC_TIMEOUT})처럼
     * 기본값(3s)이 부적절한 호출용. 그 외 동작·예외 매핑은 {@link #get(String, Map)} 과 동일하다.
     */
    public String get(String url, Map<String, String> headers, Duration timeout) {
        return overCandidates(url, target -> getOnce(target, headers, timeout));
    }

    private String getOnce(String url, Map<String, String> headers, Duration timeout) {
        return exchange("HTTP GET request", url, () -> {
            URI uri = URI.create(url);
            HttpRequest request = request(uri, timeout, new byte[0], null, headers);
            return successBody("HTTP GET request", url, sendBounded(request, timeout), Function.identity());
        });
    }

    // 요청의 timeout 은 응답 header 까지만 잰다 — header 를 보낸 뒤 본문에서 멈춘 provider 앞에서 send 는 돌아오지 않고, 쥔
    // 호출 상한의 자리도 돌려주지 않는다(취소할 turn 이 없는 호출은 재시작까지). 본문에 같은 길이를 한 번 더 주고, 넘기면 요청을 거둔다.
    private HttpResponse<String> sendBounded(HttpRequest request, Duration timeout) throws IOException, InterruptedException {
        CompletableFuture<HttpResponse<String>> future = httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString());
        try {
            return future.get(timeout.multipliedBy(2).toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new HttpTimeoutException("response body not received within " + timeout.multipliedBy(2));
        } catch (InterruptedException e) {
            future.cancel(true);
            throw e;
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof IOException io) throw io;
            if (cause instanceof RuntimeException re) throw re;
            throw new IOException(cause);
        }
    }

    /**
     * HTTP POST 요청을 실행하고 2xx 응답이면 body를, 그 외이면 RuntimeException을 던집니다.
     */
    public String post(String url, String body, Map<String, String> headers) {
        return post(url, body, headers, requestTimeout);
    }

    /**
     * 타임아웃을 지정하는 POST — 토큰 세기처럼 본 호출 앞에 끼는 부가 호출용. 그 외 동작·예외 매핑은
     * {@link #post(String, String, Map)} 과 같다.
     */
    public String post(String url, String body, Map<String, String> headers, Duration timeout) {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        return post(url, bytes, publisherOf(body, bytes), headers, timeout);
    }

    /**
     * 바이트 본문 그대로의 POST — multipart(받아쓰기의 녹음)처럼 문자열이 아닌 본문용. {@code Content-Type} 은
     * 호출자가 headers 에 싣는다. 그 외 동작·예외 매핑은 {@link #post(String, String, Map)} 과 같다.
     */
    public String post(String url, byte[] body, Map<String, String> headers, Duration timeout) {
        return post(url, body, HttpRequest.BodyPublishers.ofByteArray(body), headers, timeout);
    }

    /** @param bodyBytes {@code bodyPublisher} 가 내보내는 바이트 그대로 — 서명이 그 해시를 싣는다 */
    private String post(String url, byte[] bodyBytes, HttpRequest.BodyPublisher bodyPublisher,
                        Map<String, String> headers, Duration timeout) {
        return overCandidates(url, target -> postOnce(target, bodyBytes, bodyPublisher, headers, timeout));
    }

    private String postOnce(String url, byte[] bodyBytes, HttpRequest.BodyPublisher bodyPublisher,
                            Map<String, String> headers, Duration timeout) {
        return exchange("HTTP request", url, () -> {
            URI uri = URI.create(url);
            try (LlmCallGate.Permit ignored = callGate.enter()) {
                // 서명·토큰은 자리를 쥔 뒤에 만든다 — 자리를 기다리는 동안 SigV4 서명 시각(5분)과 토큰 수명이 지나간다
                HttpRequest request = request(uri, timeout, bodyBytes, bodyPublisher, headers);
                return successBody("HTTP request", url, sendBounded(request, timeout), Function.identity());
            }
        });
    }

    /**
     * HTTP POST 요청을 실행하고 응답 body 를 라인 단위로 {@code onLine} 에 전달한다.
     *
     * <p>SSE 스트림 전용. 2xx 가 아닌 경우 전체 body 를 수집하여 예외로 던지며,
     * 이는 {@link #post(String, String, Map)} 과 동일한 Exception 체계를 재사용한다.</p>
     */
    public void postStream(String url, String body, Map<String, String> headers, Consumer<String> onLine) {
        overCandidates(url, target -> {
            streamOnce(target, body, headers, onLine);
            return null;
        });
    }

    private void streamOnce(String url, String body, Map<String, String> headers, Consumer<String> onLine) {
        exchange("HTTP stream request", url, () -> {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            URI uri = URI.create(url);
            // 자리는 교환 전체(본문을 다 읽을 때까지)를 쥔다 — 스트림이 열려 있는 동안 provider 는 일하고 있다
            try (LlmCallGate.Permit ignored = callGate.enter()) {
                // 서명·토큰은 자리를 쥔 뒤에 만든다 — 자리를 기다리는 동안 SigV4 서명 시각(5분)과 토큰 수명이 지나간다
                HttpRequest request = request(uri, requestTimeout, bytes, publisherOf(body, bytes), headers);
                HttpResponse<InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
                readLines(successBody("HTTP stream request", url, response, this::readErrorBody), onLine);
            }
            return null;
        });
    }

    // 세 교환(GET·POST·stream)이 같은 취소·예외 분류를 받는 단 한 곳 — label 은 예외 문구의 머리("HTTP request" 등)다.
    private <T> T exchange(String label, String url, Exchange<T> attempt) {
        LlmAbortScope.Binding inFlight = LlmAbortScope.enterCurrent();
        try {
            LlmAbortScope.checkAborted("HTTP", null);
            return attempt.run();
        } catch (Exception e) {
            throw failure(label, url, e);
        } finally {
            inFlight.close();
        }
    }

    @FunctionalInterface
    private interface Exchange<T> {
        T run() throws Exception;
    }

    private static RuntimeException failure(String label, String url, Exception e) {
        if (e instanceof LlmException llm) {
            return llm;
        }
        if (e instanceof HttpTimeoutException timeout) {
            observeTimeout(url, timeout);
            return new LlmTimeoutException(label + " timed out", "HTTP", e);
        }
        if (e instanceof InterruptedException) {
            LlmAbortScope.checkAborted("HTTP", e);   // 취소가 건 인터럽트면 취소로 보고한다
            Thread.currentThread().interrupt();
            // 취소가 아닌 인터럽트는 기다려서 낫는 실패가 아니다 — LlmTimeoutException 이면 timeout 횟수만큼 다시 하고 시간 초과 안내가 간다
            return new RuntimeException(label + " interrupted", e);
        }
        // 스트림 read 중 인터럽트는 InterruptedIOException 으로 온다 — 여기서 취소로 번역된다.
        LlmAbortScope.checkAborted("HTTP", e);
        LlmException transport = LlmErrorTaxonomy.fromTransport(label + " failed", "HTTP", e);
        // 서버에 닿지 못한 실패만 제외 사유다 — 읽다가 끊긴 연결은 아니다(EndpointHealth#observeFailure).
        EndpointHealth.shared().observeFailure(url, e);
        return transport != null ? transport : new RuntimeException(label + " failed", e);
    }

    // 2xx 가 아니면 provider 가 보낸 오류 본문을 실어 분류한다 — errorText 는 그 본문을 글로 읽는 법이다.
    private static <B> B successBody(String label, String url, HttpResponse<B> response, Function<B, String> errorText) {
        int sc = response.statusCode();
        EndpointHealth.shared().observeStatus(url, sc);
        if (sc >= 200 && sc < 300) {
            return response.body();
        }
        String respBody = errorText.apply(response.body());
        String msg = label + " failed: " + sc + " - " + respBody;
        throw LlmErrorTaxonomy.fromStatus(msg, "HTTP", sc, respBody, retryAfterOf(response), null);
    }

    /** @param bodyPublisher null 이면 GET, 아니면 POST */
    private HttpRequest request(URI uri, Duration timeout, byte[] bodyBytes, HttpRequest.BodyPublisher bodyPublisher,
                                Map<String, String> headers) {
        HttpRequest.Builder builder = HttpRequest.newBuilder().uri(uri).timeout(timeout);
        String method = bodyPublisher == null ? "GET" : "POST";
        builder.method(method, bodyPublisher == null ? HttpRequest.BodyPublishers.noBody() : bodyPublisher);
        for (Map.Entry<String, String> header : signed(method, uri, bodyBytes, headers).entrySet()) {
            builder.header(header.getKey(), header.getValue());
        }
        return builder.build();
    }

    private HttpRequest.BodyPublisher publisherOf(String body, byte[] bytes) {
        return useByteArrayBody
                ? HttpRequest.BodyPublishers.ofByteArray(bytes)
                : HttpRequest.BodyPublishers.ofString(body);
    }

    /**
     * 줄 사이가 {@code requestTimeout} 넘게 비면 본문을 닫고 시간 초과로 끝낸다. 요청의 timeout 은 응답 header 까지만 재므로,
     * header 를 보낸 뒤 멈춘 provider 앞에서 읽기는 끝없이 서고 그동안 호출 상한의 자리를 쥔다 — 아무도 취소하지 않는 백그라운드
     * 호출이면 자리는 영영 돌아오지 않는다. 다른 스레드에서 본문을 닫는 것이 막힌 read 를 푸는 길이다.
     */
    private void readLines(InputStream body, Consumer<String> onLine) throws IOException {
        long idleNanos = requestTimeout.toNanos();
        AtomicLong lastLine = new AtomicLong(System.nanoTime());
        AtomicBoolean idledOut = new AtomicBoolean();
        long checkMs = Math.max(10, requestTimeout.toMillis() / 4);
        ScheduledFuture<?> watchdog = STREAM_IDLE_WATCHDOG.scheduleWithFixedDelay(() -> {
            if (System.nanoTime() - lastLine.get() >= idleNanos && idledOut.compareAndSet(false, true)) {
                try {
                    body.close();
                } catch (IOException ignored) {
                    // 닫다 실패해도 읽는 쪽이 idledOut 을 보고 시간 초과로 끝낸다
                }
            }
        }, checkMs, checkMs, TimeUnit.MILLISECONDS);
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                lastLine.set(System.nanoTime());
                // 라인 경계 취소 확인 — 토큰이 흐르는 동안은 이 확인이 인터럽트보다 결정적이다.
                // 여기서 빠져나가면 try-with-resources 가 스트림을 닫아 교환 자체가 취소된다.
                LlmAbortScope.checkAborted("HTTP", null);
                onLine.accept(line);
            }
        } catch (IOException e) {
            if (idledOut.get()) throw streamIdle(e);
            throw e;
        } finally {
            watchdog.cancel(false);
        }
        // 닫힌 본문은 끝(EOF)으로 읽힐 수도 있다 — 잘린 답을 끝난 답으로 넘기지 않는다.
        if (idledOut.get()) throw streamIdle(null);
    }

    private LlmTimeoutException streamIdle(Throwable cause) {
        return new LlmTimeoutException("HTTP stream stalled: no data for " + requestTimeout.toSeconds() + "s", "HTTP", cause);
    }

    // 서버에 닿지 못한 호출은 같은 호출 안에서 이 설정의 다음 후보로 보낸다 — 요청이 서버에 닿기 전이라 어떤 메서드든 두 번 돌지
    // 않는다. 재시도 정책에 맡기면 연결 시간 초과(재시도 0회)는 답을 잃고, 정책 밖의 호출(연결 테스트·메타데이터·받아쓰기)은 영영 닿지 못한다.
    private <T> T overCandidates(String url, Function<String, T> attempt) {
        List<String> targets = new ArrayList<>();
        targets.add(url);
        EndpointHealth.shared().declare(candidates, egressTarget);
        targets.addAll(EndpointHealth.shared().alternativesOf(candidates, url, urlModes));
        for (int i = 0; ; i++) {
            try {
                return attempt.apply(targets.get(i));
            } catch (RuntimeException e) {
                if (i + 1 >= targets.size() || !EndpointHealth.isUnreachable(e)) {
                    throw e;
                }
                log.warn("LLM 서버에 닿지 못해 다음 후보로 보낸다 - {} → {}",
                        EndpointCandidates.originOf(targets.get(i)), EndpointCandidates.originOf(targets.get(i + 1)));
            }
        }
    }

    // 호출자의 map 에 쓰지 않는다 — 불변 map(Map.of)일 수 있고, 서명 header 가 호출자 쪽에 남을 이유도 없다.
    private Map<String, String> signed(String method, URI uri, byte[] body, Map<String, String> headers) {
        if (signer == RequestSigner.NONE) {
            return headers;
        }
        Map<String, String> copy = new LinkedHashMap<>(headers);
        signer.sign(method, uri, body, copy);
        return copy;
    }

    // 읽기 시간 초과는 서버가 일하는 중일 수 있어 제외 사유가 아니다 — 연결 시간 초과만 본다.
    private static void observeTimeout(String url, HttpTimeoutException e) {
        if (e instanceof HttpConnectTimeoutException) {
            EndpointHealth.shared().reportFailure(url);
        }
    }

    private static String retryAfterOf(HttpResponse<?> response) {
        return response.headers().firstValue("Retry-After").orElse(null);
    }

    // 2xx 가 아닌 스트림의 오류 본문도 같은 줄 사이 한도로 읽는다 — 끝까지 기다리면 본문에서 멈춘 provider 앞에서 자리를 재시작까지
    // 쥔다. 실패의 이유는 상태 코드라, 멈추거나 끊기면 시간 초과로 바꾸지 않고 그때까지 읽은 만큼만 싣는다.
    private String readErrorBody(InputStream body) {
        if (body == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        try {
            readLines(body, line -> {
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                sb.append(line);
            });
        } catch (IOException | LlmTimeoutException ignored) {
            // 읽은 만큼만 싣는다
        }
        return sb.toString();
    }
}
