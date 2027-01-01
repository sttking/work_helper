package com.daquv.quvi.service.approval;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.entity.ApprovalAction;
import com.daquv.quvi.entity.ApprovalRequest;
import com.daquv.quvi.entity.ApprovalSource;
import com.daquv.quvi.entity.ApprovalState;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.util.StandardWebhooks;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import javax.net.ssl.SSLHandshakeException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: boundary — quvi-data 가 배포의 바깥 승인 주소로 신청을 보내고 결정을 묻는 HTTP 이음매. 본문은 신청 번호·Universe·동작·신청자·범위·사유·
 * 일수를 한 JSON 으로 싣고 배포의 비밀로 Standard Webhooks 서명한다. 사내 망(loopback 포함) 주소로도 닿는다 — 주소는 배포의 것이라 공인
 * 주소만이라는 규칙을 걸지 않는다. 2xx 의 답은 참조를 실을 수 있고, 실패는 분류 이름({@code timeout}·{@code refused}·{@code http_5xx} …)으로만
 * 나가며 주소와 비밀은 예외·log 어디에도 실리지 않는다. 읽을 수 없는 답은 결정이 아니다.
 *
 * <p>{@code @Isolated}: 로그를 붙잡는다.
 *
 * Rule: AP-C1, AP-C3, AP-I6
 */
@Isolated
class ExternalApprovalClientTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SECRET = "whsec_" + Base64.getEncoder().encodeToString(secretBytes());
    private static final Instant NOW = Instant.parse("2026-03-02T09:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private final EgressHttpClient egress = new EgressHttpClient(2_000);
    private final UniverseRepository universes = mock(UniverseRepository.class);
    private final List<Seen> seen = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private volatile int status = 200;
    private volatile String answer = "";
    private volatile long delayMs = 0;

    private record Seen(String method, String path, Map<String, String> headers, byte[] body) {
    }

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", this::handle);
        server.start();
        Universe universe = Universe.builder().name("Acme Universe").build();
        when(universes.findById(anyLong())).thenReturn(Optional.of(universe));
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private static byte[] secretBytes() {
        byte[] bytes = new byte[32];
        for (int i = 0; i < bytes.length; i++) bytes[i] = (byte) (i * 7 + 3);
        return bytes;
    }

    private void handle(HttpExchange exchange) throws IOException {
        Map<String, String> headers = new HashMap<>();
        exchange.getRequestHeaders().forEach((k, v) -> headers.put(k.toLowerCase(), v.get(0)));
        seen.add(new Seen(exchange.getRequestMethod(), exchange.getRequestURI().toString(), headers,
                exchange.getRequestBody().readAllBytes()));
        if (delayMs > 0) {
            try {
                Thread.sleep(delayMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        byte[] out = answer.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, out.length == 0 ? -1 : out.length);
        if (out.length > 0) exchange.getResponseBody().write(out);
        exchange.close();
    }

    private String base() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private ExternalApprovalClient client(String url, String secret, String statusUrl, long timeoutMs) {
        return new ExternalApprovalClient(egress, universes, url, secret, statusUrl, "https://quvi.example.com/", timeoutMs,
                CLOCK);
    }

    private static ApprovalRequest request(String ref) {
        return ApprovalRequest.builder().approvalRequestId(41L).universeId(7L).action(ApprovalAction.MASKING_RELEASE)
                .source(ApprovalSource.EXTERNAL).requesterUserId("user1").workflowId("wf-9").itemIndex(2)
                .requestedDays(5).state(ApprovalState.PENDING).externalRef(ref)
                .createdAt(LocalDateTime.of(2026, 3, 2, 9, 0)).build();
    }

    @Test
    void theRequestLeavesAsOneSignedJsonBodyAndReachesAnAddressInsideTheCustomersNetwork() throws Exception {
        answer = "{\"ref\":\"EXT-77\"}";

        Optional<String> ref = client(base() + "/approve", SECRET, "", 5_000)
                .forward(request(null), "need the full numbers", "User One");

        assertThat(ref).contains("EXT-77");
        assertThat(seen).hasSize(1);
        Seen sent = seen.get(0);
        assertThat(sent.method()).isEqualTo("POST");
        assertThat(sent.path()).isEqualTo("/approve");
        assertThat(sent.headers().get("content-type")).startsWith("application/json");
        assertThat(sent.headers().get("webhook-timestamp")).isEqualTo(String.valueOf(NOW.getEpochSecond()));
        assertThat(sent.headers().get("webhook-id")).isNotBlank();
        assertThat(StandardWebhooks.verify(SECRET, sent.headers().get("webhook-id"), sent.headers().get("webhook-timestamp"),
                sent.headers().get("webhook-signature"), sent.body())).isTrue();
        JsonNode body = JSON.readTree(sent.body());
        assertThat(body.get("requestId").asLong()).isEqualTo(41L);
        assertThat(body.get("universeId").asLong()).isEqualTo(7L);
        assertThat(body.get("universeName").asText()).isEqualTo("Acme Universe");
        assertThat(body.get("action").asText()).isEqualTo("MASKING_RELEASE");
        assertThat(body.at("/requester/id").asText()).isEqualTo("user1");
        assertThat(body.at("/requester/name").asText()).isEqualTo("User One");
        assertThat(body.at("/scope/workflowId").asText()).isEqualTo("wf-9");
        assertThat(body.at("/scope/itemIndex").asInt()).isEqualTo(2);
        assertThat(body.get("reason").asText()).isEqualTo("need the full numbers");
        assertThat(body.get("days").asInt()).isEqualTo(5);
        assertThat(body.get("callbackUrl").asText()).isEqualTo("https://quvi.example.com/approval-callback/41");
    }

    @Test
    void aTwoHundredAnswerMayOrMayNotCarryAReference() {
        ExternalApprovalClient client = client(base(), SECRET, "", 5_000);

        answer = "";
        assertThat(client.forward(request(null), "why", "User One")).isEmpty();
        answer = "not json at all";
        assertThat(client.forward(request(null), "why", "User One")).isEmpty();
        answer = "{\"ref\":\"  \"}";
        assertThat(client.forward(request(null), "why", "User One")).isEmpty();
        answer = "{\"ref\":\"R-1\"}";
        assertThat(client.forward(request(null), "why", "User One")).contains("R-1");
    }

    @Test
    void failuresAreNamedByKindAndTheMessageNeverCarriesTheAddressOrTheSecret() throws Exception {
        List<String> categories = new ArrayList<>();
        List<String> messages = new ArrayList<>();
        record Trial(String url, long timeoutMs, int status, long delay) {
        }
        int closedPort;
        try (ServerSocket probe = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            closedPort = probe.getLocalPort();
        }
        List<Trial> trials = List.of(
                new Trial(base() + "/x?key=url-token-123", 5_000, 500, 0),
                new Trial(base() + "/x?key=url-token-123", 5_000, 404, 0),
                new Trial("http://127.0.0.1:" + closedPort + "/x?key=url-token-123", 5_000, 200, 0),
                new Trial(base() + "/x?key=url-token-123", 1_000, 200, 3_000),
                new Trial("ftp://127.0.0.1/x?key=url-token-123", 5_000, 200, 0));
        for (Trial trial : trials) {
            status = trial.status();
            delayMs = trial.delay();
            try {
                client(trial.url(), SECRET, "", trial.timeoutMs()).forward(request(null), "why", "User One");
                categories.add("none");
            } catch (ExternalApprovalException e) {
                categories.add(e.getCategory());
                messages.add(e.getMessage() + "|" + e);
            }
        }

        assertThat(categories).containsExactly("http_5xx", "http_4xx", "refused", "timeout", "url_unusable");
        assertThat(String.join("\n", messages)).doesNotContain("url-token-123").doesNotContain("127.0.0.1")
                .doesNotContain(SECRET).doesNotContain(SECRET.substring(6));
    }

    @Test
    void ioErrorsAreClassifiedIntoTheFourKinds() {
        assertThat(ExternalApprovalClient.categoryOf(new HttpTimeoutException("x"))).isEqualTo("timeout");
        assertThat(ExternalApprovalClient.categoryOf(new SSLHandshakeException("x"))).isEqualTo("tls");
        assertThat(ExternalApprovalClient.categoryOf(new ConnectException("x"))).isEqualTo("refused");
        assertThat(ExternalApprovalClient.categoryOf(new IOException("x"))).isEqualTo("io");
    }

    @Test
    void aSecretThatCannotSignSendsNothing() {
        for (String broken : new String[]{"", "plain-secret", "whsec_not base64!", "whsec_AAAA"}) {
            assertThatThrownBy(() -> client(base(), broken, "", 5_000).forward(request(null), "why", "User One"))
                    .isInstanceOfSatisfying(ExternalApprovalException.class,
                            e -> assertThat(e.getCategory()).isEqualTo("secret_unusable"));
        }
        assertThat(seen).isEmpty();
    }

    @Test
    void theStatusAddressIsAskedWithTheReferenceAndAnApprovedAnswerIsADecision() throws Exception {
        answer = "{\"decision\":\"approved\",\"approver\":\"ext boss\",\"days\":3,\"note\":\"ok\"}";

        ExternalDecision decision = client(base(), SECRET, base() + "/status/{ref}?x=1", 5_000)
                .poll(request("R 1/2"));

        assertThat(decision).isEqualTo(new ExternalDecision(ExternalDecision.Outcome.APPROVED, "ext boss", 3, "ok"));
        Seen asked = seen.get(0);
        assertThat(asked.method()).isEqualTo("GET");
        assertThat(asked.path()).isEqualTo("/status/R+1%2F2?x=1");
        assertThat(StandardWebhooks.verify(SECRET, asked.headers().get("webhook-id"), asked.headers().get("webhook-timestamp"),
                asked.headers().get("webhook-signature"), new byte[0])).isTrue();
    }

    @Test
    void silenceErrorsAndUnreadableAnswersNeverBecomeADecision() {
        ExternalApprovalClient client = client(base(), SECRET, base() + "/status/{ref}", 5_000);

        for (String unreadable : new String[]{"{\"decision\":\"PENDING\"}", "{\"decision\":\"MAYBE\",\"approver\":\"b\"}",
                "{\"approver\":\"b\"}", "[]", "not json", "", "{\"decision\":\"APPROVED\",\"approver\":\"b\",\"days\":\"x\"}",
                "{\"decision\":\"APPROVED\",\"approver\":\"b\",\"days\":1.5}"}) {
            answer = unreadable;
            assertThat(client.poll(request("R-1")).outcome()).as(unreadable).isEqualTo(ExternalDecision.Outcome.NONE);
        }
        answer = "{\"decision\":\"APPROVED\",\"approver\":\"b\"}";
        status = 500;
        assertThat(client.poll(request("R-1")).outcome()).isEqualTo(ExternalDecision.Outcome.NONE);
        status = 404;
        assertThat(client.poll(request("R-1")).outcome()).isEqualTo(ExternalDecision.Outcome.NONE);
        // 보낸 적 없는 신청에는 물을 참조가 없다.
        status = 200;
        int before = seen.size();
        assertThat(client.poll(request(null)).outcome()).isEqualTo(ExternalDecision.Outcome.NONE);
        assertThat(seen).hasSize(before);
        // 상태 주소가 없으면 묻지 않는다.
        assertThat(client(base(), SECRET, "", 5_000).poll(request("R-1")).outcome()).isEqualTo(ExternalDecision.Outcome.NONE);
        assertThat(seen).hasSize(before);
    }

    @Test
    void neitherTheSecretNorTheAddressIsEverWrittenToTheLog() throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger("com.daquv.quvi.service.approval");
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            status = 500;
            ExternalApprovalClient client = client(base() + "/x?key=url-token-123", SECRET,
                    base() + "/status/{ref}?key=status-token-456", 5_000);
            client.poll(request("R-1"));
            ExternalApprovalClient unsigned = client(base() + "/x?key=url-token-123", "whsec_broken", "", 5_000);
            unsigned.warnWhenTheSecretCannotSign();
            assertThatThrownBy(() -> client.forward(request(null), "why", "User One"))
                    .isInstanceOf(ExternalApprovalException.class);
        } finally {
            logger.detachAppender(appender);
        }

        String logged = appender.list.stream().map(ILoggingEvent::getFormattedMessage).reduce("", (a, b) -> a + "\n" + b);
        assertThat(logged).isNotBlank();
        assertThat(logged).doesNotContain(SECRET).doesNotContain(SECRET.substring(6)).doesNotContain("whsec_broken")
                .doesNotContain("url-token-123").doesNotContain("status-token-456").doesNotContain("127.0.0.1");
    }
}
