package com.daquv.quvi.service.mcp.webhook;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.client.egress.EgressTarget;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.mcp.McpServerVersionService;
import com.daquv.quvi.service.mcp.McpServerVersionService.WebhookTarget;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.http.HttpResponse;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * 등록된 Webhook 으로 POST 를 한 번 보낸다 — 다른 기능이 밖으로 알릴 때 부르는 자리다. 주소가 아니라 Alias 로 고른다:
 * 승인을 거친 URL 말고는 나가지 않는다.
 *
 * <p>invariant: 본문과 헤더 값은 로그·Audit Log 어디에도 남지 않는다. 남는 것은 한 번 보낼 때마다 Audit Log 한 줄
 * (Alias·통과 여부·상태)뿐이다. 다시 보내지 않는다 — 다시 보낼지는 부른 쪽이 정한다.
 *
 * <p>transport 는 단일 egress 다(TLS 신뢰를 다른 바깥 호출과 함께 탄다). redirect 를 따라가지 않는다 — 따라가면 비밀
 * 헤더가 승인하지 않은 주소로 실린다.
 */
@Slf4j
@Service
public class WebhookSender {

    /**
     * 비밀 값 한 칸. 값은 {@code secret} 이라는 이름의 칸으로만 받는다 — 요청 기록이 그 이름의 값을 가린다. 다른
     * 이름의 칸에 실으면 요청 요약에 평문으로 남는다.
     */
    public record SecretValue(String name, String secret) {

        /** 헤더 이름 → 값. 이름이 없는 칸은 빠진다. */
        public static Map<String, String> byName(List<SecretValue> secrets) {
            Map<String, String> out = new LinkedHashMap<>();
            if (secrets != null) secrets.forEach(s -> {
                if (s != null && s.name() != null) out.put(s.name(), s.secret());
            });
            return out;
        }
    }

    public record SecretValues(List<SecretValue> secrets) {}

    /** 저장 전 정의의 시험 발송. {@code id} 를 주면 안 친 비밀 값은 그 Webhook 에 저장된 것을 쓴다(URL 이 같을 때만). */
    public record DraftTest(WebhookDefinition webhook, List<SecretValue> secrets, Long id) {}

    public static final String ACTION_SEND = "webhook.send";
    /** 보낸 것을 모르는 발송의 행위자. */
    public static final String ACTOR_SYSTEM = "system";
    public static final int RESPONSE_HEAD_CHARS = 200;
    // 앞 200자만 남기니 그만큼만 읽는다 — UTF-8 한 글자는 4바이트를 넘지 않는다.
    private static final int RESPONSE_HEAD_BYTES = RESPONSE_HEAD_CHARS * 4;

    private final McpServerVersionService versionService;
    private final WebhookSecretStore secretStore;
    private final EgressHttpClient egress;
    private final AuditLogService auditLogService;
    private final long readTimeoutMs;

    public WebhookSender(McpServerVersionService versionService, WebhookSecretStore secretStore,
                         EgressHttpClient egress, AuditLogService auditLogService,
                         @Value("${quvi.webhook.read-timeout-ms:10000}") long readTimeoutMs) {
        this.versionService = versionService;
        this.secretStore = secretStore;
        this.egress = egress;
        this.auditLogService = auditLogService;
        this.readTimeoutMs = readTimeoutMs;
    }

    /**
     * {@code alias} 의 Webhook 이 지금 쓰는 정의로 보낸다. 승인된 적 없거나 꺼졌거나 없는 Alias 면 보내지 않고 실패로
     * 돌려준다 — 예외를 던지지 않는다.
     *
     * <p>계약: 응답을 기다린다(연결 시간 상한은 egress 의 것, 응답 본문을 다 받을 때까지의 상한은
     * {@code quvi.webhook.read-timeout-ms}).
     *
     * @param actor 이 발송을 한 것 — null 이면 {@link #ACTOR_SYSTEM}. 스레드의 신원으로 대신하지 않는다: 예약·사건·Trigger 가
     *              보내는 알림은 보내지 않은 사람의 신원으로 돈다
     */
    public WebhookSendResult send(String alias, WebhookVariables vars, String actor) {
        Optional<WebhookTarget> target = versionService.webhook(alias);
        WebhookSendResult result;
        if (target.isEmpty() || target.get().active() == null) {
            result = WebhookSendResult.notSent("쓰는 중인 Webhook 이 없습니다: " + alias);
        } else if (!target.get().enabled()) {
            result = WebhookSendResult.notSent("꺼진 Webhook 입니다: " + alias);
        } else {
            result = sendWithStoredSecrets(target.get(), vars);
        }
        log.info("Webhook 발송: alias={} ok={} status={} {}ms", alias, result.ok(), result.status(), result.latencyMs());
        auditLogService.recordAs(actor == null ? ACTOR_SYSTEM : actor, ACTION_SEND, alias, result.ok(),
                result.status() != null ? "HTTP " + result.status() : result.error(), null);
        return result;
    }

    private WebhookSendResult sendWithStoredSecrets(WebhookTarget target, WebhookVariables vars) {
        Map<String, String> secrets;
        try {
            secrets = openSecrets(target.id());
        } catch (RuntimeException e) {
            // 메시지를 싣지 않는다 — 복호화 예외는 저장된 값의 조각을 담을 수 있다.
            return WebhookSendResult.notSent("비밀 헤더의 값을 읽지 못했습니다 (" + e.getClass().getSimpleName() + ")");
        }
        return post(target.active(), secrets, vars);
    }

    /** [시험 발송] — 저장된 Webhook 의 지금 쓰는 정의로, 가짜 값을 싣는다. 켬/끔과 무관하다. */
    public WebhookSendResult testStored(Long id) {
        WebhookTarget target = versionService.webhook(id);
        if (target.active() == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "승인된 정의가 없습니다. 폼에서 시험 발송하세요");
        }
        return post(target.active(), openSecrets(id), WebhookVariables.sample());
    }

    /**
     * 저장 전 정의로 시험한다. 비밀 값은 폼에 친 것이 이기고, 안 친 것은 {@code existingId} 의 저장된 값을 쓴다.
     *
     * <p>저장된 비밀 값은 URL 이 그 Webhook 의 쓰는 정의의 URL 과 같을 때만 싣는다 — 아니면 승인을 거치지 않은 주소로
     * 저장된 토큰을 내보내는 길이 된다. 승인 대기 정의의 URL 도 아직 아무도 승인하지 않았으니 같은 까닭으로 빠진다.
     */
    public WebhookSendResult testDraft(WebhookDefinition draft, Map<String, String> typedSecrets, Long existingId) {
        WebhookDefinition definition = draft == null ? null : draft.normalized();
        if (definition == null) throw new BusinessException(ExceptionMessage.INVALID_INPUT, "정의가 없습니다");
        Map<String, String> secrets = new HashMap<>();
        if (existingId != null) {
            WebhookTarget target = versionService.webhook(existingId);
            if (sameUrl(definition, target.active())) {
                secrets.putAll(openSecrets(existingId));
            }
        }
        if (typedSecrets != null) {
            typedSecrets.forEach((name, value) -> {
                if (name != null && value != null && !value.isBlank()) {
                    secrets.put(name.trim().toLowerCase(Locale.ROOT), value.trim());
                }
            });
        }
        return post(definition, secrets, WebhookVariables.sample());
    }

    private static boolean sameUrl(WebhookDefinition a, WebhookDefinition b) {
        return b != null && a.url().equals(b.url());
    }

    private Map<String, String> openSecrets(Long id) {
        return secretStore.open(id);
    }

    // secrets 의 key 는 소문자 헤더 이름이다.
    private WebhookSendResult post(WebhookDefinition definition, Map<String, String> secrets, WebhookVariables vars) {
        String body;
        try {
            body = WebhookTemplate.fill(definition.bodyTemplate(), vars);
        } catch (BusinessException e) {
            return WebhookSendResult.notSent(e.getMessage());
        } catch (RuntimeException e) {
            // 메시지를 싣지 않는다 — 행 값을 JSON 으로 못 쓴 예외는 그 값을 담을 수 있다.
            return WebhookSendResult.notSent("본문 템플릿을 채우지 못했습니다 (" + e.getClass().getSimpleName() + ")");
        }
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", "application/json");
        for (WebhookDefinition.Header h : definition.headersOrEmpty()) {
            String value = h.secret() ? secrets.get(h.name().toLowerCase(Locale.ROOT)) : h.value();
            if (value == null || value.isBlank()) {
                return WebhookSendResult.notSent("비밀 헤더의 값이 없습니다: " + h.name());
            }
            if (h.name().equalsIgnoreCase("Content-Type")) headers.remove("Content-Type");
            headers.put(h.name(), value);
        }
        long start = System.nanoTime();
        try {
            // Webhook 은 SQL Proxy·MCP server·MCP OAuth 가 아니라 검증 skip 대상이 아니다 — 플래그가 켜져도 검증한다.
            // skip 하면 비밀 헤더가 인증서를 확인하지 않은 상대에게 실린다.
            // 받는 쪽은 믿을 수 없다 — 본문을 흘리는 받는 쪽이 발송(과 그것을 기다리는 Notification)을 붙잡지 못하게
            // 본문까지의 시간과 본문 크기를 묶는다.
            HttpResponse<String> response = egress.postRawCapped(EgressTarget.PUBLIC, definition.url(),
                    body, headers, readTimeoutMs, RESPONSE_HEAD_BYTES);
            long ms = elapsedMs(start);
            int status = response.statusCode();
            boolean ok = status >= 200 && status < 300;
            return new WebhookSendResult(ok, status, ms, head(response.body()), ok ? null : "HTTP " + status);
        } catch (IOException e) {
            return new WebhookSendResult(false, null, elapsedMs(start), null, failureOf(e, definition.url()));
        } catch (RuntimeException e) {
            // 메시지를 싣지 않는다 — 헤더를 못 실은 예외는 그 값을 메시지에 담을 수 있다.
            return new WebhookSendResult(false, null, elapsedMs(start), null,
                    "보내지 못했습니다 (" + e.getClass().getSimpleName() + ")");
        }
    }

    // 사유는 Audit Log·최근 알림·화면으로 나간다. URL 은 대개 그 자체가 인증 토큰인데 예외 문구가 그것을 통째로 실을 수 있다
    // (중단된 요청이 그렇다) — 걷되, 무엇이 틀렸는지(TLS·timeout 등)는 남긴다.
    static String failureOf(IOException e, String url) {
        String message = e.getMessage();
        if (message == null || message.isBlank()) return e.getClass().getSimpleName();
        if (url != null && !url.isBlank()) message = message.replace(url, "(Webhook URL)");
        return e.getClass().getSimpleName() + ": " + message;
    }

    private static String head(String body) {
        if (body == null) return null;
        return body.length() <= RESPONSE_HEAD_CHARS ? body : body.substring(0, RESPONSE_HEAD_CHARS);
    }

    private static long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000L;
    }
}
