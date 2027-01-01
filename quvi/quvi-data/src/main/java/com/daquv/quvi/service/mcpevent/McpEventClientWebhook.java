package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.dto.mcpevent.McpEventSubscription;
import com.daquv.quvi.service.atrest.SecretCipher;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.PublicAddresses;
import com.daquv.quvi.util.StandardWebhooks;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import javax.net.ssl.SSLException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * client 가 {@code events/subscribe} 에 준 https 주소로 알림을 보낸다 — Standard Webhooks 서명(client 가 준 {@code whsec_}
 * 비밀로 HMAC-SHA256), 보내기 전 주소 확인(challenge), 받는 쪽 주소가 사내망을 가리키지 않는지 매번 확인.
 *
 * <p>싣는 것은 구독한 사람 자신의 데이터다 — 그 사람의 신원으로 돈 결과이고 Masking 을 거쳤다. 그래서 아무 https 주소나 받되,
 * 주소가 정말 그 client 의 것인지는 challenge 로, 사내망으로 새지 않는지는 주소 확인으로 막는다.
 *
 * <p><b>기본 꺼짐</b>({@code quvi.mcp-event.client-webhook-enabled}) — 밖으로 나가는 POST 를 승인된 Webhook 으로만 낼지가 정해지지
 * 않았다. 꺼진 배포에는 이 bean 이 없고, {@code events/list} 의 delivery 에 webhook 이 없으며 {@code events/subscribe} 는 Unsupported
 * 다. 걷어낼 때는 이 클래스와 그 property 만 지우면 된다.
 *
 * <p>POST 는 보내기 직전에 확인한 IP 로만 붙는다 — 이름을 다시 풀면 그 사이 DNS 가 바뀌어(rebinding) 확인하지 않은 곳에 닿는다.
 * 리다이렉트는 따라가지 않는다.
 */
@Slf4j
@Component
@ConditionalOnProperty(name = McpEventClientWebhook.PROPERTY_ENABLED, havingValue = "true")
public class McpEventClientWebhook implements McpEventDelivery {

    public static final String PROPERTY_ENABLED = "quvi.mcp-event.client-webhook-enabled";

    static final long TIMEOUT_MS = 5_000L;
    /** verify 가 읽는 건 challenge 한 줄짜리 JSON 이다 — 받는 쪽이 더 흘려도 이만큼만 받는다. */
    static final int MAX_RESPONSE_BYTES = 4 * 1024;
    static final String SECRET_PREFIX = "whsec_";
    static final String SECRET_UNREADABLE = "secret_unreadable";

    private static final ObjectMapper MAPPER = JsonMappers.DATE_AS_STRING;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final EgressHttpClient egress;
    private final SecretCipher cipher;
    private final boolean allowPrivateHosts;
    private final Clock clock;
    private final HostResolver resolver;

    @Autowired
    public McpEventClientWebhook(EgressHttpClient egress, SecretCipher cipher) {
        this(egress, cipher, false, Clock.systemUTC());
    }

    // 공인 주소만이라는 규칙을 끄는 길은 테스트(loopback 수신 서버)에만 있다 — 설정 값으로는 열지 않는다.
    McpEventClientWebhook(EgressHttpClient egress, SecretCipher cipher, boolean allowPrivateHosts) {
        this(egress, cipher, allowPrivateHosts, Clock.systemUTC());
    }

    McpEventClientWebhook(EgressHttpClient egress, SecretCipher cipher, boolean allowPrivateHosts, Clock clock) {
        this(egress, cipher, allowPrivateHosts, clock, InetAddress::getAllByName);
    }

    McpEventClientWebhook(EgressHttpClient egress, SecretCipher cipher, boolean allowPrivateHosts, Clock clock,
                          HostResolver resolver) {
        this.egress = egress;
        this.cipher = cipher;
        this.allowPrivateHosts = allowPrivateHosts;
        this.clock = clock;
        this.resolver = resolver;
    }

    @FunctionalInterface
    interface HostResolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    /** 확인을 마친 주소. {@code problem} 이 null 일 때만 {@code addresses} 가 있고, POST 는 그 IP 로만 붙는다. */
    private record Checked(String url, List<InetAddress> addresses, String problem) {
        static Checked refused(String problem) {
            return new Checked(null, List.of(), problem);
        }
    }

    @Override
    public boolean handles(McpEventSubscription subscription) {
        return subscription.getMode() == McpEventSubscription.Mode.WEBHOOK;
    }

    /** {@code whsec_} + base64(24~64 바이트). 틀리면 사유, 맞으면 null. */
    public static String secretProblem(String secret) {
        if (secret == null || !secret.startsWith(SECRET_PREFIX)) return "delivery.secret must start with whsec_";
        try {
            int n = Base64.getDecoder().decode(secret.substring(SECRET_PREFIX.length())).length;
            return n < 24 || n > 64 ? "delivery.secret must hold 24 to 64 random bytes" : null;
        } catch (IllegalArgumentException e) {
            return "delivery.secret is not base64 after whsec_";
        }
    }

    /** https 이고 사내망·loopback 을 가리키지 않는가. 틀리면 사유, 맞으면 null. */
    public String urlProblem(String url) {
        return check(url).problem();
    }

    private Checked check(String url) {
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException | NullPointerException e) {
            return Checked.refused("delivery.url is not a URL");
        }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null) {
            return Checked.refused("delivery.url must be https");
        }
        if (uri.getUserInfo() != null) return Checked.refused("delivery.url must not carry credentials");
        InetAddress[] addresses;
        try {
            addresses = resolver.resolve(uri.getHost());
        } catch (IOException e) {
            return Checked.refused("delivery.url host does not resolve");
        }
        if (addresses == null || addresses.length == 0) return Checked.refused("delivery.url host does not resolve");
        if (!allowPrivateHosts) {
            for (InetAddress address : addresses) {
                if (!PublicAddresses.isPublic(address)) {
                    return Checked.refused("delivery.url resolves to an address that is not public");
                }
            }
        }
        return new Checked(url, List.of(addresses), null);
    }

    /**
     * 보내기 전에 그 주소가 이 구독의 것인지 묻는다 — 서명한 {@code verification} envelope 에 일회용 challenge 를 실어 보내고, 2xx 와
     * 같은 challenge 를 돌려받아야 통과다.
     *
     * @return 실패 분류({@code challenge_failed}·연결 분류), 통과면 null
     */
    public String verify(String url, String secret, String subscriptionId) {
        Checked target = check(url);
        if (target.problem() != null) return "connection_refused";
        byte[] nonce = new byte[24];
        RANDOM.nextBytes(nonce);
        String challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(nonce);
        ObjectNode body = MAPPER.createObjectNode();
        body.put("type", "verification");
        body.put("challenge", challenge);
        try {
            HttpResponse<String> response = post(target, secret, "msg_verification_" + random(), subscriptionId,
                    body.toString());
            if (response.statusCode() / 100 != 2) return "challenge_failed";
            String echoed;
            try {
                echoed = MAPPER.readTree(response.body()).path("challenge").asText("");
            } catch (JsonProcessingException e) {
                return "challenge_failed";
            }
            return MessageDigest.isEqual(echoed.getBytes(StandardCharsets.UTF_8), challenge.getBytes(StandardCharsets.UTF_8))
                    ? null : "challenge_failed";
        } catch (IOException e) {
            return categoryOf(e);
        }
    }

    @Override
    public Result deliver(McpEventSubscription s, McpEventSubscription.Occurrence occurrence, String cursor) {
        Checked target = check(s.getUrl());
        if (target.problem() != null) {
            return new Result(false, true, false, "connection_refused");
        }
        String secret = signingSecret(s);
        if (secret == null) return new Result(false, true, false, SECRET_UNREADABLE);
        ObjectNode body = MAPPER.createObjectNode();
        body.put("eventId", occurrence.getEventId());
        body.put("name", s.getEventName());
        body.put("timestamp", occurrence.getTimestamp().toString());
        body.set("data", occurrence.getData());
        body.put("cursor", cursor);
        try {
            HttpResponse<String> response = post(target, secret, "msg_" + random(), s.getId(),
                    MAPPER.writeValueAsString(body));
            int status = response.statusCode();
            if (status / 100 == 2) return Result.ok(status);
            if (status == 410) return new Result(false, false, true, "http_4xx");
            if (status == 413) return new Result(false, false, false, "http_4xx");
            return new Result(false, true, false, status / 100 == 4 ? "http_4xx" : "http_5xx");
        } catch (IOException e) {
            String category = categoryOf(e);
            log.debug("[mcp-event] 알림을 보내지 못했다 (subscription={}): {} ({})", s.getId(), category, e.getClass().getName());
            return new Result(false, true, false, category);
        }
    }

    @Override
    public void terminated(McpEventSubscription s, int code, String message) {
        if (s.getUrl() == null) return;
        Checked target = check(s.getUrl());
        if (target.problem() != null) return;
        String secret = signingSecret(s);
        if (secret == null) {
            log.info("[mcp-event] 끝남 알림을 보내지 못했다 (subscription={}): {}", s.getId(), SECRET_UNREADABLE);
            return;
        }
        ObjectNode body = MAPPER.createObjectNode();
        body.put("type", "terminated");
        ObjectNode error = body.putObject("error");
        error.put("code", code);
        error.put("message", message);
        try {
            post(target, secret, "msg_terminated_" + random(), s.getId(), body.toString());
        } catch (IOException e) {
            log.info("[mcp-event] 끝남 알림을 보내지 못했다 (subscription={}): {}", s.getId(), categoryOf(e));
        }
    }

    /**
     * 서명에 쓸 비밀, 못 쓰면 null — at-rest 키가 바뀌었거나 없어졌거나 저장된 값이 상했다. tick 이 시도로 세도록 예외 대신 null 이고,
     * 비밀이 log 에 실리지 않도록 사유도 싣지 않는다.
     */
    private String signingSecret(McpEventSubscription s) {
        try {
            String secret = cipher.open(s.getSecret());
            // open 은 열지 못한 marker 없는 값을 그대로 돌려준다 — whsec_ 꼴이 아니면 sign 이 예외로 터진다.
            return secretProblem(secret) == null ? secret : null;
        } catch (IllegalStateException e) {
            return null;
        }
    }

    private HttpResponse<String> post(Checked target, String secret, String messageId, String subscriptionId, String body)
            throws IOException {
        String timestamp = String.valueOf(clock.millis() / 1000);
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", "application/json");
        headers.put("webhook-id", messageId);
        headers.put("webhook-timestamp", timestamp);
        headers.put("webhook-signature", sign(secret, messageId, timestamp, body));
        if (subscriptionId != null) headers.put("X-MCP-Subscription-Id", subscriptionId);
        // client 가 준 주소는 SQL Proxy·MCP server·MCP OAuth 가 아니라 검증 skip 대상이 아니다 — 플래그가 켜져도 검증한다.
        // 받는 쪽은 믿을 수 없다 — 본문 크기와 본문까지의 시간을 묶어 tick thread·요청 thread 를 붙잡지 못하게 한다.
        return egress.postPinnedCapped(target.url(), target.addresses(), body, headers, TIMEOUT_MS, MAX_RESPONSE_BYTES);
    }

    public static String sign(String secret, String messageId, String timestamp, String body) {
        return StandardWebhooks.sign(secret, messageId, timestamp, body);
    }

    private static String categoryOf(IOException e) {
        if (e instanceof HttpTimeoutException) return "timeout";
        if (e instanceof SSLException) return "tls_error";
        if (e instanceof ConnectException) return "connection_refused";
        // 이름을 못 풂·연결이 중간에 끊김·egress 가 감싼 비IO 원인 — 거절로 묶으면 진짜 원인을 찾을 단서가 사라진다.
        return "io_error";
    }

    private static String random() {
        byte[] b = new byte[16];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }
}
