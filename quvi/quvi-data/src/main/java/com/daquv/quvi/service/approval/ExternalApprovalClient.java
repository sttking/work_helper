package com.daquv.quvi.service.approval;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.client.egress.EgressHttpException;
import com.daquv.quvi.client.egress.EgressTarget;
import com.daquv.quvi.entity.ApprovalRequest;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.StandardWebhooks;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Conditional;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import javax.net.ssl.SSLException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * 배포가 설정한 바깥 승인 주소로 신청을 보내고 결정을 묻는 문. 보낸 본문은 배포의 비밀로 Standard Webhooks 서명한다.
 *
 * <p>invariant: 주소는 배포 설정에서만 오고 Universe 의 설정이 아니다. 그래서 공인 주소만이라는 규칙을 걸지 않는다 — 고객 망 안의 주소가
 * 이 문의 정상 대상이다. 호출은 고객 경계 전송({@link EgressTarget#CUSTOMER_BOUNDARY})으로 나간다. 주소·비밀은 log·예외·Audit Log 어디에도
 * 싣지 않고 실패는 분류 이름({@code timeout}·{@code tls}·{@code refused}·{@code io}·{@code http_4xx}·{@code http_5xx} …)으로만 남는다.
 */
@Slf4j
@Component
@Conditional(ExternalEndpointConfigured.Present.class)
public class ExternalApprovalClient implements ExternalApprovalGateway {

    static final String REF_PLACEHOLDER = "{ref}";
    /** 받는 쪽을 믿을 수 없다 — 참조 한 줄이 들어갈 만큼만 받는다. */
    static final int MAX_RESPONSE_BYTES = 16 * 1024;

    private static final ObjectMapper MAPPER = JsonMappers.DATE_AS_STRING;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final EgressHttpClient egress;
    private final UniverseRepository universes;
    private final String url;
    private final String secret;
    private final String statusUrl;
    private final String callbackBaseUrl;
    private final long timeoutMs;
    private final Clock clock;

    /** 마지막으로 log 에 남긴 묻기 실패 분류 — 같은 실패가 tick 마다 같은 줄을 쌓지 않게 바뀔 때만 남긴다. */
    private volatile String lastPollFailure;

    @Autowired
    public ExternalApprovalClient(EgressHttpClient egress, UniverseRepository universes,
                                  @Value("${quvi.approval.external.url:}") String url,
                                  @Value("${quvi.approval.external.secret:}") String secret,
                                  @Value("${quvi.approval.external.status-url:}") String statusUrl,
                                  @Value("${quvi.approval.external.callback-base-url:}") String callbackBaseUrl,
                                  @Value("${quvi.approval.external.timeout-ms:10000}") long timeoutMs) {
        this(egress, universes, url, secret, statusUrl, callbackBaseUrl, timeoutMs, Clock.systemUTC());
    }

    ExternalApprovalClient(EgressHttpClient egress, UniverseRepository universes, String url, String secret,
                           String statusUrl, String callbackBaseUrl, long timeoutMs, Clock clock) {
        this.egress = egress;
        this.universes = universes;
        this.url = url.strip();
        this.secret = secret == null ? "" : secret.strip();
        this.statusUrl = statusUrl == null ? "" : statusUrl.strip();
        this.callbackBaseUrl = callbackBaseUrl == null ? "" : callbackBaseUrl.strip();
        this.timeoutMs = Math.max(1_000L, timeoutMs);
        this.clock = clock;
    }

    @PostConstruct
    void warnWhenTheSecretCannotSign() {
        String problem = StandardWebhooks.secretProblem(secret);
        if (problem != null) {
            // 사유만 남긴다 — 값은 한 글자도 싣지 않는다.
            log.warn("[approval] quvi.approval.external.secret {} — 바깥으로 보내지도 받지도 못한다", problem);
        }
    }

    @Override
    public boolean available() {
        return true;
    }

    @Override
    public boolean polls() {
        return !statusUrl.isEmpty();
    }

    @Override
    public Optional<String> forward(ApprovalRequest request, String reason, String requesterNm) {
        String body = bodyOf(request, reason, requesterNm);
        HttpResponse<String> response;
        try {
            response = egress.postRawCapped(EgressTarget.CUSTOMER_BOUNDARY, url, body, signedHeaders(body, true),
                    timeoutMs, MAX_RESPONSE_BYTES);
        } catch (IOException e) {
            throw new ExternalApprovalException(categoryOf(e));
        } catch (IllegalArgumentException e) {
            // 주소를 읽을 수 없다(URI 오류·http 가 아닌 scheme) — 메시지에 주소가 들어 있어 싣지 않는다.
            throw new ExternalApprovalException("url_unusable");
        }
        int status = response.statusCode();
        if (status / 100 != 2) {
            throw new ExternalApprovalException(status / 100 == 4 ? "http_4xx" : "http_5xx");
        }
        return refOf(response.body());
    }

    @Override
    public ExternalDecision poll(ApprovalRequest request) {
        String ref = request.getExternalRef();
        if (!polls() || ref == null || ref.isBlank()) {
            return ExternalDecision.none();
        }
        try {
            String answer = egress.getJsonCapped(EgressTarget.CUSTOMER_BOUNDARY, statusUrlFor(ref),
                    signedHeaders("", false), timeoutMs, MAX_RESPONSE_BYTES);
            lastPollFailure = null;
            return ExternalDecision.readFrom(MAPPER.readTree(answer));
        } catch (EgressHttpException e) {
            noteFailure(e.statusCode() / 100 == 4 ? "http_4xx" : "http_5xx");
        } catch (IOException e) {
            noteFailure(e instanceof JsonProcessingException ? "unreadable" : categoryOf(e));
        } catch (ExternalApprovalException e) {
            noteFailure(e.getCategory());
        } catch (RuntimeException e) {
            noteFailure("url_unusable");
        }
        return ExternalDecision.none();
    }

    private void noteFailure(String category) {
        if (!category.equals(lastPollFailure)) {
            lastPollFailure = category;
            log.warn("[approval] 바깥 승인 시스템에 결정을 묻지 못했다: {}", category);
        }
    }

    // 주소의 {ref} 자리에 참조를 넣는다 — 참조는 바깥 시스템이 준 값이라 경로·질의를 깨지 않게 인코딩한다.
    private String statusUrlFor(String ref) {
        String encoded = URLEncoder.encode(ref, StandardCharsets.UTF_8);
        return statusUrl.replace(REF_PLACEHOLDER, encoded);
    }

    private String bodyOf(ApprovalRequest request, String reason, String requesterNm) {
        ObjectNode body = MAPPER.createObjectNode();
        body.put("requestId", request.getApprovalRequestId());
        body.put("universeId", request.getUniverseId());
        universes.findById(request.getUniverseId()).map(Universe::getName).ifPresent(n -> body.put("universeName", n));
        body.put("action", request.getAction().name());
        ObjectNode requester = body.putObject("requester");
        requester.put("id", request.getRequesterUserId());
        requester.put("name", requesterNm);
        ObjectNode scope = body.putObject("scope");
        scope.put("workflowId", request.getWorkflowId());
        scope.put("itemIndex", request.getItemIndex());
        body.put("reason", reason);
        body.put("days", request.getRequestedDays());
        if (!callbackBaseUrl.isEmpty()) {
            String base = callbackBaseUrl.endsWith("/") ? callbackBaseUrl.substring(0, callbackBaseUrl.length() - 1)
                    : callbackBaseUrl;
            body.put("callbackUrl", base + "/approval-callback/" + request.getApprovalRequestId());
        }
        return body.toString();
    }

    private Map<String, String> signedHeaders(String body, boolean json) {
        String problem = StandardWebhooks.secretProblem(secret);
        if (problem != null) {
            throw new ExternalApprovalException("secret_unusable");
        }
        String messageId = "msg_" + randomId();
        String timestamp = String.valueOf(clock.millis() / 1000);
        Map<String, String> headers = new LinkedHashMap<>();
        if (json) headers.put("Content-Type", "application/json");
        headers.put(StandardWebhooks.HEADER_ID, messageId);
        headers.put(StandardWebhooks.HEADER_TIMESTAMP, timestamp);
        headers.put(StandardWebhooks.HEADER_SIGNATURE, StandardWebhooks.sign(secret, messageId, timestamp, body));
        return headers;
    }

    private static Optional<String> refOf(String responseBody) {
        if (!StringUtils.hasText(responseBody)) return Optional.empty();
        try {
            JsonNode ref = MAPPER.readTree(responseBody).path("ref");
            return ref.isTextual() && StringUtils.hasText(ref.asText()) ? Optional.of(ref.asText().strip())
                    : Optional.empty();
        } catch (JsonProcessingException e) {
            // 2xx 면 받은 것이다 — 답이 JSON 이 아니어도 보냈다는 사실은 바뀌지 않는다.
            return Optional.empty();
        }
    }

    static String categoryOf(IOException e) {
        if (e instanceof HttpTimeoutException) return "timeout";
        if (e instanceof SSLException) return "tls";
        if (e instanceof ConnectException) return "refused";
        return "io";
    }

    private static String randomId() {
        byte[] b = new byte[16];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }
}
