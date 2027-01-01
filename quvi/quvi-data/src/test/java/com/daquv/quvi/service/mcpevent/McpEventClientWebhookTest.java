package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.dto.mcpevent.McpEventSubscription;
import com.daquv.quvi.service.atrest.SecretCipher;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — client 주소로의 webhook 은 https 이고 자격증명을 싣지 않으며 공인 주소로만 풀리는 곳에만 가고(POST 는
 * 이름을 다시 풀지 않고 방금 확인한 IP 로 붙는다), 비밀은
 * {@code whsec_} 뒤 24~64 바이트이며, 서명은 Standard Webhooks 의 것({@code v1,} + HMAC-SHA256(id.timestamp.body))이다. 주소 확인·
 * 알림·끝남 알림 POST 는 모두 구독 id 와 매번 새 message id 를 싣는다. 받는 쪽이 410 이면 구독이 끝나고, 413 이면 그 알림은
 * 다시 보내지 않고 버리며, 그 밖의 2xx 아닌 답은 다시 보낼 대상이다.
 *
 * Rule: MEV-I7, MEV-I8
 */
class McpEventClientWebhookTest {

    private final McpEventClientWebhook webhook = new McpEventClientWebhook(null, null, false);

    @Test
    void onlyPublicHttpsAddressesWithoutCredentials() {
        assertThat(webhook.urlProblem("http://93.184.216.34/hook")).contains("https");
        assertThat(webhook.urlProblem("https://user:pw@93.184.216.34/hook")).contains("credentials");
        assertThat(webhook.urlProblem("https://127.0.0.1/hook")).contains("not public");
        assertThat(webhook.urlProblem("https://10.1.2.3/hook")).contains("not public");
        assertThat(webhook.urlProblem("https://169.254.169.254/latest")).contains("not public");
        assertThat(webhook.urlProblem("https://100.64.0.1/hook")).contains("not public");
        assertThat(webhook.urlProblem("https://[::1]/hook")).contains("not public");
        assertThat(webhook.urlProblem("https://[fd00::1]/hook")).contains("not public");
        assertThat(webhook.urlProblem("https://93.184.216.34/hook")).isNull();
    }

    @Test
    void theConstructorSpringUsesHasNoWayToAllowPrivateAddresses() {
        McpEventClientWebhook built = new McpEventClientWebhook(null, null);
        assertThat(built.urlProblem("https://127.0.0.1/hook")).contains("not public");
        assertThat(built.urlProblem("https://10.1.2.3/hook")).contains("not public");
    }

    @Test
    void anIpv6AddressCarryingAPrivateIpv4IsNotPublic() {
        // NAT64 가 있는 망에서 64:ff9b::a9fe:a9fe 는 게이트웨이를 지나 169.254.169.254(metadata)에 닿는다.
        assertThat(webhook.urlProblem("https://[64:ff9b::a9fe:a9fe]/latest")).contains("not public");
        assertThat(webhook.urlProblem("https://[64:ff9b::a00:1]/hook")).contains("not public");
        assertThat(webhook.urlProblem("https://[2002:a00:1::1]/hook")).contains("not public");
        assertThat(webhook.urlProblem("https://[::a9fe:a9fe]/hook")).contains("not public");
        assertThat(webhook.urlProblem("https://[::ffff:10.0.0.1]/hook")).contains("not public");
        assertThat(webhook.urlProblem("https://[2001:0:5db8:d822::f5ff:fffe]/hook")).contains("not public"); // Teredo client 10.0.0.1
        assertThat(webhook.urlProblem("https://[64:ff9b:1::5db8:d822]/hook")).contains("not public");
        assertThat(webhook.urlProblem("https://[100::1]/hook")).contains("not public");
        assertThat(webhook.urlProblem("https://[2001:db8::1]/hook")).contains("not public");
        assertThat(webhook.urlProblem("https://[fe80::1]/hook")).contains("not public");
        assertThat(webhook.urlProblem("https://[ff02::1]/hook")).contains("not public");
        assertThat(webhook.urlProblem("https://[64:ff9b::5db8:d822]/hook")).isNull();
        assertThat(webhook.urlProblem("https://[2002:5db8:d822::1]/hook")).isNull();
        assertThat(webhook.urlProblem("https://[2606:4700:4700::1111]/hook")).isNull();
    }

    @Test
    void aSecretIsWhsecWithTwentyFourToSixtyFourBytes() {
        assertThat(McpEventClientWebhook.secretProblem("whsec_" + Base64.getEncoder().encodeToString(new byte[32]))).isNull();
        assertThat(McpEventClientWebhook.secretProblem("whsec_" + Base64.getEncoder().encodeToString(new byte[16]))).isNotNull();
        assertThat(McpEventClientWebhook.secretProblem(Base64.getEncoder().encodeToString(new byte[32]))).isNotNull();
        assertThat(McpEventClientWebhook.secretProblem("whsec_not base64!")).isNotNull();
    }

    @Test
    void theSignatureIsTheStandardWebhooksOne() {
        // Standard Webhooks 의 공개 예제 — 같은 비밀·id·시각·본문이면 같은 서명이 나와야 받는 쪽 라이브러리가 검증한다.
        String signature = McpEventClientWebhook.sign("whsec_MfKQ9r8GKYqrTwjUPD8ILPZIo2LaLaSw",
                "msg_p5jXN8AQM9LWM0D4loKWxJek", "1614265330", "{\"test\": 2432232314}");
        assertThat(signature).isEqualTo("v1,g0hM9SsE+OTPJTGt/tmIKtSyZlE3uFJELVlNIOLJ1OE=");
    }

    @Test
    void theTimestampAndSignatureCoverTheBodyThatIsSent() throws Exception {
        List<Map<String, String>> headers = new ArrayList<>();
        List<String> bodies = new ArrayList<>();
        EgressHttpClient egress = egressAnswering(200, headers, bodies);
        Clock clock = Clock.fixed(Instant.ofEpochSecond(1614265330L, 999_000_000L), ZoneOffset.UTC);
        McpEventClientWebhook sender = new McpEventClientWebhook(egress, SecretCipher.disabled(), false, clock);

        McpEventDelivery.Result result = sender.deliver(subscription(), occurrence(), "cursor-1");

        assertThat(result.delivered()).isTrue();
        Map<String, String> sent = headers.get(0);
        String body = bodies.get(0);
        assertThat(sent).containsEntry("Content-Type", "application/json").containsEntry("webhook-timestamp", "1614265330");
        assertThat(sent.get("webhook-signature"))
                .isEqualTo(McpEventClientWebhook.sign(SECRET, sent.get("webhook-id"), "1614265330", body));
        assertThat(body).isEqualTo("{\"eventId\":\"ev-1\",\"name\":\"ev\",\"timestamp\":\"2026-11-15T00:00:00Z\","
                + "\"data\":{},\"cursor\":\"cursor-1\"}");
    }

    @Test
    void theReceiversStatusDecidesDeliveredEndedDroppedOrRetried() throws Exception {
        assertThat(deliverAnswering(204)).isEqualTo(McpEventDelivery.Result.ok(204));
        assertThat(deliverAnswering(410)).isEqualTo(new McpEventDelivery.Result(false, false, true, "http_4xx"));
        assertThat(deliverAnswering(413)).isEqualTo(new McpEventDelivery.Result(false, false, false, "http_4xx"));
        assertThat(deliverAnswering(404)).isEqualTo(new McpEventDelivery.Result(false, true, false, "http_4xx"));
        assertThat(deliverAnswering(503)).isEqualTo(new McpEventDelivery.Result(false, true, false, "http_5xx"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void everyPostCarriesTheSubscriptionIdAndAFreshMessageId() throws Exception {
        EgressHttpClient egress = mock(EgressHttpClient.class);
        List<Map<String, String>> sent = new ArrayList<>();
        when(egress.postPinnedCapped(anyString(), any(), anyString(), any(), anyLong(), anyInt()))
                .thenAnswer(call -> {
                    sent.add(Map.copyOf(call.getArgument(3)));
                    HttpResponse<String> response = mock(HttpResponse.class);
                    when(response.statusCode()).thenReturn(200);
                    when(response.body()).thenReturn("{}");
                    return response;
                });
        McpEventClientWebhook sender = new McpEventClientWebhook(egress, SecretCipher.disabled(), false);
        String secret = "whsec_" + Base64.getEncoder().encodeToString(new byte[32]);
        McpEventSubscription s = new McpEventSubscription();
        s.setId("sub-1");
        s.setEventName("ev");
        s.setMode(McpEventSubscription.Mode.WEBHOOK);
        s.setUrl("https://93.184.216.34/hook");
        s.setSecret(secret);

        sender.verify(s.getUrl(), secret, s.getId());
        sender.deliver(s, new McpEventSubscription.Occurrence(1, "ev-1", Instant.parse("2026-11-15T00:00:00Z"),
                JsonNodeFactory.instance.objectNode()), "cursor-1");
        sender.terminated(s, -32003, "ended");

        assertThat(sent).hasSize(3).allSatisfy(h -> assertThat(h).containsEntry("X-MCP-Subscription-Id", "sub-1"));
        assertThat(sent.stream().map(h -> h.get("webhook-id")).distinct()).hasSize(3).doesNotContain("ev-1");
    }

    @Test
    @SuppressWarnings("unchecked")
    void thePostGoesToTheAddressesJustCheckedNotToAFreshLookup() throws Exception {
        // TTL 0 으로 답을 바꾸는 DNS(rebinding) — 첫 풀이는 공인 주소, 그 뒤는 metadata 주소다.
        InetAddress checked = InetAddress.getByName("93.184.216.34");
        InetAddress metadata = InetAddress.getByName("169.254.169.254");
        AtomicInteger lookups = new AtomicInteger();
        McpEventClientWebhook.HostResolver rebinding =
                host -> new InetAddress[] {lookups.getAndIncrement() == 0 ? checked : metadata};
        EgressHttpClient egress = mock(EgressHttpClient.class);
        List<List<InetAddress>> connectedTo = new ArrayList<>();
        when(egress.postPinnedCapped(anyString(), any(), anyString(), any(), anyLong(), anyInt())).thenAnswer(call -> {
            connectedTo.add(List.copyOf((List<InetAddress>) call.getArgument(1)));
            HttpResponse<String> response = mock(HttpResponse.class);
            when(response.statusCode()).thenReturn(200);
            return response;
        });
        McpEventClientWebhook sender = new McpEventClientWebhook(egress, SecretCipher.disabled(), false,
                Clock.systemUTC(), rebinding);
        McpEventSubscription s = subscription();
        s.setUrl("https://hook.example/hook");

        assertThat(sender.deliver(s, occurrence(), "c1").delivered()).isTrue();
        assertThat(sender.deliver(s, occurrence(), "c2")).isEqualTo(new McpEventDelivery.Result(false, true, false,
                "connection_refused"));

        assertThat(connectedTo).containsExactly(List.of(checked));
        assertThat(lookups).hasValue(2);
    }

    private static final String SECRET = "whsec_" + Base64.getEncoder().encodeToString(new byte[32]);

    private static McpEventDelivery.Result deliverAnswering(int status) throws Exception {
        EgressHttpClient egress = egressAnswering(status, new ArrayList<>(), new ArrayList<>());
        return new McpEventClientWebhook(egress, SecretCipher.disabled(), false).deliver(subscription(), occurrence(), "c");
    }

    @SuppressWarnings("unchecked")
    private static EgressHttpClient egressAnswering(int status, List<Map<String, String>> headers, List<String> bodies)
            throws Exception {
        EgressHttpClient egress = mock(EgressHttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(response.body()).thenReturn("{}");
        when(egress.postPinnedCapped(eq("https://93.184.216.34/hook"), any(), anyString(), any(), anyLong(), anyInt()))
                .thenAnswer(call -> {
                    bodies.add(call.getArgument(2));
                    headers.add(Map.copyOf(call.getArgument(3)));
                    return response;
                });
        return egress;
    }

    private static McpEventSubscription subscription() {
        McpEventSubscription s = new McpEventSubscription();
        s.setId("sub-1");
        s.setEventName("ev");
        s.setMode(McpEventSubscription.Mode.WEBHOOK);
        s.setUrl("https://93.184.216.34/hook");
        s.setSecret(SECRET);
        return s;
    }

    private static McpEventSubscription.Occurrence occurrence() {
        return new McpEventSubscription.Occurrence(1, "ev-1", Instant.parse("2026-11-15T00:00:00Z"),
                JsonNodeFactory.instance.objectNode());
    }
}
