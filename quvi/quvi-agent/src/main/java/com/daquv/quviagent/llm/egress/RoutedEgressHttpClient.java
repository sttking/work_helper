package com.daquv.quviagent.llm.egress;

import java.io.IOException;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 부르는 순간의 {@link EgressRoute} 를 거치는 {@link EgressHttpClient} — 길이 없거나 길이 직접 가라고 한 주소면 원래대로 간다.
 *
 * <p>함정: 여기 덮은 다섯 호출만 길을 거친다 — 이 client 로 다른 호출을 쓰기 시작하면 그것도 여기서 덮는다.
 */
public final class RoutedEgressHttpClient extends EgressHttpClient {

    // 상한을 두지 않는 호출의 본문 — 메타데이터와 token 응답이라 이보다 크지 않다.
    private static final int MAX_BODY_BYTES = 4 * 1024 * 1024;

    private final Supplier<EgressRoute> route;

    /** @param route 부를 때마다 읽는다. 길이 없으면 null 을 준다 */
    public RoutedEgressHttpClient(long connectTimeoutMs, Supplier<EgressRoute> route) {
        super(connectTimeoutMs);
        this.route = route;
    }

    @Override
    public String getJson(EgressTarget target, String url, Map<String, String> headers, long readTimeoutMs) throws IOException {
        HttpResponse<String> response = routed(target, "GET", url, accepting(null, headers), null, readTimeoutMs, MAX_BODY_BYTES);
        return response == null ? super.getJson(target, url, headers, readTimeoutMs) : bodyOf(response);
    }

    @Override
    public String getJsonCapped(EgressTarget target, String url, Map<String, String> headers, long totalTimeoutMs,
            int maxBodyBytes) throws IOException {
        HttpResponse<String> response = routed(target, "GET", url, accepting(null, headers), null, totalTimeoutMs, maxBodyBytes);
        return response == null ? super.getJsonCapped(target, url, headers, totalTimeoutMs, maxBodyBytes) : bodyOf(response);
    }

    @Override
    public String postForm(EgressTarget target, String url, Map<String, String> form, Map<String, String> headers,
            long readTimeoutMs) throws IOException {
        HttpResponse<String> response = routed(target, "POST", url, accepting("application/x-www-form-urlencoded", headers),
                formBody(form), readTimeoutMs, MAX_BODY_BYTES);
        return response == null ? super.postForm(target, url, form, headers, readTimeoutMs) : bodyOf(response);
    }

    @Override
    public String postJson(EgressTarget target, String url, String jsonBody, Map<String, String> headers, long readTimeoutMs)
            throws IOException {
        HttpResponse<String> response = routed(target, "POST", url, accepting("application/json", headers), jsonBody,
                readTimeoutMs, MAX_BODY_BYTES);
        return response == null ? super.postJson(target, url, jsonBody, headers, readTimeoutMs) : bodyOf(response);
    }

    @Override
    public HttpResponse<String> postRawCapped(EgressTarget target, String url, String body, Map<String, String> headers,
            long totalTimeoutMs, int maxBodyBytes) throws IOException {
        HttpResponse<String> response = routed(target, "POST", url, headers, body == null ? "" : body, totalTimeoutMs, maxBodyBytes);
        return response == null ? super.postRawCapped(target, url, body, headers, totalTimeoutMs, maxBodyBytes) : response;
    }

    /** @return 직접 갈 요청이면 null */
    private HttpResponse<String> routed(EgressTarget target, String method, String url, Map<String, String> headers,
            String body, long timeoutMs, int maxBodyBytes) throws IOException {
        EgressRoute through = route.get();
        if (through == null) {
            return null;
        }
        URI uri = uri(url);
        Socket connection = through.open(uri);
        return connection == null ? null : SocketHttpExchange.send(connection, method, uri, headers,
                body == null ? null : body.getBytes(StandardCharsets.UTF_8), through.alwaysVerifies() || !EgressTls.skips(target), timeoutMs, true, maxBodyBytes);
    }

    private static Map<String, String> accepting(String contentType, Map<String, String> headers) {
        Map<String, String> all = new LinkedHashMap<>();
        if (contentType != null) {
            all.put("Content-Type", contentType);
        }
        all.put("Accept", "application/json");
        if (headers != null) {
            all.putAll(headers);
        }
        return all;
    }

    private static String bodyOf(HttpResponse<String> response) throws IOException {
        if (response.statusCode() / 100 == 2) {
            return response.body();
        }
        throw failure(response);
    }
}
