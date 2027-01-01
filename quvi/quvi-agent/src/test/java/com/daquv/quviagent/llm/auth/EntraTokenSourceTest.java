package com.daquv.quviagent.llm.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.llm.common.LlmAuthenticationException;
import com.daquv.quviagent.llm.common.LlmRetryPolicy;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * Purpose: invariant — Entra ID 토큰은 서비스 주체마다 한 번 받아 만료 5분 전까지 다시 쓰고, 그 뒤 첫 요청이 새로 받는다.
 * 토큰 endpoint 가 400 을 주면(틀린 tenant·client·secret) 재시도하지 않는 인증 실패이고, secret 은 오류 문구에 싣지 않는다.
 *
 * Rule: LLM-I19
 */
class EntraTokenSourceTest {

    private static final String SECRET = "s3cr3t-value";

    private final List<String> forms = new CopyOnWriteArrayList<>();
    private final AtomicInteger issued = new AtomicInteger();
    private HttpServer server;
    private String authority;
    private MutableClock clock;
    private EntraTokenSource source;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::respond);
        server.start();
        authority = "http://127.0.0.1:" + server.getAddress().getPort();
        clock = new MutableClock(Instant.parse("2026-11-09T00:00:00Z"));
        source = new EntraTokenSource(HttpClient::newHttpClient, clock);
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void tokenIsReusedUntilFiveMinutesBeforeExpiry_thenReissued() {
        EntraIdCredential credential = credential("tenant-1");

        assertThat(source.token(credential)).isEqualTo("tok-1");
        clock.advance(Duration.ofMinutes(54));
        assertThat(source.token(credential)).isEqualTo("tok-1");
        clock.advance(Duration.ofMinutes(1));   // 발급 후 55분 = 만료(60분) 5분 전
        assertThat(source.token(credential)).isEqualTo("tok-2");
        assertThat(issued).hasValue(2);
    }

    @Test
    void tokenRequestIsClientCredentialsGrantForTheScope() {
        source.token(credential("tenant-1"));

        assertThat(forms).singleElement().satisfies(form -> assertThat(form)
                .contains("grant_type=client_credentials", "client_id=client-1", "client_secret=" + SECRET,
                        "scope=https://cognitiveservices.azure.com/.default"));
    }

    @Test
    void differentServicePrincipalsHoldDifferentTokens() {
        source.token(credential("tenant-1"));
        source.token(new EntraIdCredential("tenant-1", "client-2", SECRET, null, authority));

        assertThat(issued).hasValue(2);
    }

    @Test
    void rejectedCredential_isNonRetryableAuthFailure_withoutTheSecret() {
        assertThatThrownBy(() -> source.token(credential("bad-tenant")))
                .isInstanceOfSatisfying(LlmAuthenticationException.class, e -> {
                    assertThat(LlmRetryPolicy.keyOf(e)).isNull();
                    assertThat(e.getMessage()).contains("AADSTS7000215").doesNotContain(SECRET);
                });
    }

    private EntraIdCredential credential(String tenant) {
        return new EntraIdCredential(tenant, "client-1", SECRET, null, authority);
    }

    private void respond(HttpExchange exchange) throws IOException {
        forms.add(URLDecoder.decode(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8),
                StandardCharsets.UTF_8));
        String path = exchange.getRequestURI().getPath();
        int status;
        String reply;
        if (path.equals("/bad-tenant/oauth2/v2.0/token")) {
            status = 400;
            reply = "{\"error\":\"invalid_client\",\"error_description\":\"AADSTS7000215: Invalid client secret "
                    + "provided.\\r\\nTrace ID: 0000\"}";
        } else {
            status = 200;
            reply = "{\"token_type\":\"Bearer\",\"expires_in\":3600,\"access_token\":\"tok-"
                    + issued.incrementAndGet() + "\"}";
        }
        byte[] bytes = reply.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static final class MutableClock extends Clock {
        private volatile Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
