package com.daquv.quvi.service.mcp.webhook;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.mcp.McpServerVersionService;
import com.daquv.quvi.service.mcp.McpServerVersionService.WebhookTarget;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: boundary — quvi-data 가 Webhook URL 로 실제로 내보내는 HTTP 요청. 지금 쓰는 정의로 POST 한 번이 나가고,
 * Content-Type 은 JSON, 비밀 헤더는 저장된 값이 복호화돼 실리며, 본문은 값에 따옴표·줄바꿈이 섞여도 JSON 이다.
 * 꺼진 Webhook 으로는 아무것도 나가지 않는다. 응답 본문은 앞 200자만 돌아오고, 본문을 흘리는 받는 쪽도 응답 시간 상한을
 * 넘겨 발송을 붙잡지 못한다. 보내지 못한 사유(결과·Audit Log)에는 Webhook URL 이
 * 실리지 않는다 — URL 이 곧 인증 토큰인 receiver 가 흔하다.
 *
 * Rule: MC-C8, MC-I13
 */
class WebhookSenderPostTest {

    private static final String ALIAS = "routine_sales";
    private static final String TOKEN = "Bearer sk-test-123";

    private HttpServer server;
    private final List<Received> received = new CopyOnWriteArrayList<>();
    private final ObjectMapper mapper = new ObjectMapper();
    private final McpServerVersionService versions = mock(McpServerVersionService.class);
    private final WebhookSecretStore secrets = mock(WebhookSecretStore.class);

    private record Received(String method, String contentType, String authorization, String version, String body) {}

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/fire", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            received.add(new Received(exchange.getRequestMethod(),
                    exchange.getRequestHeaders().getFirst("Content-Type"),
                    exchange.getRequestHeaders().getFirst("Authorization"),
                    exchange.getRequestHeaders().getFirst("anthropic-version"), body));
            byte[] out = ("{\"type\":\"routine_fire\",\"pad\":\"" + "x".repeat(400) + "\"}").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, out.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(out);
            }
        });
        server.createContext("/drip", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream os = exchange.getResponseBody()) {
                for (int i = 0; i < 50; i++) {
                    os.write('x');
                    os.flush();
                    Thread.sleep(100);
                }
            } catch (IOException | InterruptedException cut) {
                // 보내는 쪽이 상한에서 끊었다 — 기대한 일이다
            }
        });
        server.start();
        when(secrets.open(7L)).thenReturn(Map.of("authorization", TOKEN));
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void sendPostsTheFilledBodyWithDecryptedSecretHeader() throws IOException {
        when(versions.webhook(ALIAS)).thenReturn(Optional.of(target(true)));
        Map<String, Object> row = Map.of("store", "강남\"1호\"점", "memo", "line1\nline2");
        WebhookVariables vars = new WebhookVariables("sales.daily_drop \"quoted\"", "sub-1",
                Instant.parse("2026-10-29T00:10:00Z"), 1, List.of(row));

        WebhookSendResult result = sender().send(ALIAS, vars, null);

        assertThat(result.ok()).isTrue();
        assertThat(result.status()).isEqualTo(200);
        assertThat(result.responseHead()).hasSize(WebhookSender.RESPONSE_HEAD_CHARS);
        assertThat(received).hasSize(1);
        Received r = received.get(0);
        assertThat(r.method()).isEqualTo("POST");
        assertThat(r.contentType()).isEqualTo("application/json");
        assertThat(r.authorization()).isEqualTo(TOKEN);
        assertThat(r.version()).isEqualTo("2023-06-01");
        JsonNode body = mapper.readTree(r.body());
        assertThat(body.get("text").asText())
                .isEqualTo("[sales.daily_drop \"quoted\"] 1 rows (2026-10-29T09:10:00+09:00)");
        assertThat(body.get("count").asInt()).isEqualTo(1);
        assertThat(body.get("rows").get(0).get("store").asText()).isEqualTo("강남\"1호\"점");
        assertThat(body.get("rows").get(0).get("memo").asText()).isEqualTo("line1\nline2");
    }

    @Test
    void aSendLeavesTheAliasAsTargetAndTheHttpStatusAsReasonEvenWhen2xx() {
        when(versions.webhook(ALIAS)).thenReturn(Optional.of(target(true)));
        AuditLogService audit = mock(AuditLogService.class);

        new WebhookSender(versions, secrets, new EgressHttpClient(5000), audit, 5000)
                .send(ALIAS, WebhookVariables.sample(), null);

        verify(audit).recordAs(eq(WebhookSender.ACTOR_SYSTEM), eq(WebhookSender.ACTION_SEND), eq(ALIAS), eq(true),
                eq("HTTP 200"), isNull());
    }

    @Test
    void aReceiverThatDripsTheBodyPastTheReadTimeoutFailsTheSend() {
        when(versions.webhook(ALIAS)).thenReturn(Optional.of(target(true, "/drip")));

        // 헤더는 곧바로 오고 본문은 5초에 걸쳐 온다 — 상한이 헤더까지만 재면 200 으로 끝난다.
        WebhookSendResult result = new WebhookSender(versions, secrets, new EgressHttpClient(5000),
                mock(AuditLogService.class), 500).send(ALIAS, WebhookVariables.sample(), null);

        assertThat(result.ok()).isFalse();
        assertThat(result.status()).isNull();
        assertThat(result.error()).contains("HttpTimeoutException");
    }

    @Test
    void aDisabledWebhookSendsNothing() {
        when(versions.webhook(ALIAS)).thenReturn(Optional.of(target(false)));

        WebhookSendResult result = sender().send(ALIAS, WebhookVariables.sample(), null);

        assertThat(result.ok()).isFalse();
        assertThat(result.status()).isNull();
        assertThat(received).isEmpty();
    }

    @Test
    void anUnknownAliasSendsNothing() {
        when(versions.webhook("nope")).thenReturn(Optional.empty());

        assertThat(sender().send("nope", WebhookVariables.sample(), null).ok()).isFalse();
        assertThat(received).isEmpty();
    }

    @Test
    void aSecretHeaderValueThatCannotBeOpenedIsAFailedSendWithOneAuditLine() {
        when(versions.webhook(ALIAS)).thenReturn(Optional.of(target(true)));
        when(secrets.open(7L)).thenThrow(new IllegalStateException("decrypt failed: " + TOKEN));
        AuditLogService audit = mock(AuditLogService.class);

        WebhookSendResult result = new WebhookSender(versions, secrets, new EgressHttpClient(5000), audit, 5000)
                .send(ALIAS, WebhookVariables.sample(), null);

        assertThat(result.ok()).isFalse();
        assertThat(result.status()).isNull();
        assertThat(result.error()).doesNotContain(TOKEN);
        assertThat(received).isEmpty();
        verify(audit).recordAs(any(), anyString(), anyString(), eq(false),
                argThat(reason -> reason != null && !reason.contains(TOKEN)), isNull());
    }

    @Test
    void aRowValueTheBodyCannotCarryIsAFailedSendWithOneAuditLine() {
        when(versions.webhook(ALIAS)).thenReturn(Optional.of(target(true)));
        AuditLogService audit = mock(AuditLogService.class);
        // JSON 으로 쓸 수 없는 값 — 자리표시자 거절이 아닌 실패로 본문 채우기가 멈춘다.
        WebhookVariables vars = new WebhookVariables("e", "sub-1", Instant.now(), 1,
                List.of(Map.of("unwritable", new Object())));

        WebhookSendResult result = new WebhookSender(versions, secrets, new EgressHttpClient(5000), audit, 5000)
                .send(ALIAS, vars, null);

        assertThat(result.ok()).isFalse();
        assertThat(result.status()).isNull();
        assertThat(result.error()).isNotBlank();
        assertThat(received).isEmpty();
        verify(audit).recordAs(any(), eq(WebhookSender.ACTION_SEND), anyString(), eq(false),
                argThat(reason -> reason != null && !reason.isBlank()), isNull());
    }

    @Test
    void aFailureReasonDoesNotCarryTheWebhookUrl() throws IOException {
        WebhookTarget t = target(true);
        String url = t.active().url();
        EgressHttpClient egress = mock(EgressHttpClient.class);
        when(egress.postRawCapped(any(), eq(url), anyString(), anyMap(), anyLong(), anyInt()))
                .thenThrow(new IOException("egress request interrupted: " + url));
        when(versions.webhook(ALIAS)).thenReturn(Optional.of(t));
        AuditLogService audit = mock(AuditLogService.class);

        WebhookSendResult result = new WebhookSender(versions, secrets, egress, audit, 5000)
                .send(ALIAS, WebhookVariables.sample(), null);

        assertThat(result.ok()).isFalse();
        assertThat(result.error()).doesNotContain(url).contains("IOException").contains("interrupted");
        verify(audit).recordAs(any(), anyString(), anyString(), eq(false),
                argThat(reason -> reason != null && !reason.contains(url)), isNull());
    }

    // 정의는 저장 때 https 로 걸러지지만 이 시험은 loopback http 서버에 보낸다 — 보내는 쪽은 저장된 정의를 다시 거르지 않는다.
    private WebhookTarget target(boolean enabled) {
        return target(enabled, "/fire");
    }

    private WebhookTarget target(boolean enabled, String path) {
        String url = "http://127.0.0.1:" + server.getAddress().getPort() + path;
        WebhookDefinition definition = new WebhookDefinition("routine-daily-sales", "매출 이상 시 Routine 실행", url,
                List.of(new WebhookDefinition.Header("Authorization", null, true),
                        new WebhookDefinition.Header("anthropic-version", "2023-06-01", false)),
                "{\"text\": \"[{{event.name}}] {{rows.count}} rows ({{fired_at}})\", \"count\": {{rows.count}},"
                        + " \"rows\": {{rows.json}}}");
        return new WebhookTarget(7L, ALIAS, enabled, definition, null);
    }

    private WebhookSender sender() {
        return new WebhookSender(versions, secrets, new EgressHttpClient(5000), mock(AuditLogService.class), 5000);
    }
}
