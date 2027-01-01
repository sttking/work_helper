package com.daquv.quvi.service.approval;

import com.daquv.quvi.exception.ApprovalRefusal;
import com.daquv.quvi.exception.ApprovalRefusalException;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.StandardWebhooks;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.Clock;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 바깥 승인 시스템이 되불러 주는 결정을 받는 자리의 앞단 — 받는 줄 가운데 서명·시각(AP-C2 의 앞 두 줄)을 이곳이 가리고, 그 뒤는
 * {@link ApprovalRequestService#receiveExternal} 이 가린다. 문은 인증 없이 열려 있어 신원은 서명뿐이다.
 *
 * <p>invariant: 서명이 맞기 전에는 어떤 신청에도 손대지 않고, 거절은 이름({@code code}) 말고 아무것도 돌려주지 않는다. 같은
 * {@code webhook-id} 는 한 번만 받는다 — 다른 인스턴스로 간 재전송은 이 기억을 지나더라도 신청이 이미 PENDING 이 아니라 거절된다.
 */
@Service
public class ExternalApprovalCallback {

    /** 서명한 시각과 지금의 어긋남이 이 안이어야 한다. */
    static final long TOLERANCE_SECONDS = 5 * 60L;
    static final int REPLAY_MEMORY_MAX = 10_000;
    private static final ObjectMapper MAPPER = JsonMappers.DATE_AS_STRING;

    /** 받은 결과 — {@code code} 는 성공이면 {@link #OK}, 아니면 {@link ApprovalRefusal} 의 이름이다. */
    public record Answer(int status, String code) {
    }

    public static final String OK = "OK";

    private final ApprovalRequestService requests;
    private final ExternalApprovalGateway gateway;
    private final ApprovalAuditTrail audit;
    private final String secret;
    private final Clock clock;
    /** webhook-id → 받은 시각(초). 서명 허용 시간이 지난 것은 어차피 시각으로 거절되므로 그 뒤로는 비운다. */
    private final Map<String, Long> seen = new LinkedHashMap<>();

    @Autowired
    public ExternalApprovalCallback(ApprovalRequestService requests, ExternalApprovalGateway gateway,
                                    ApprovalAuditTrail audit,
                                    @Value("${quvi.approval.external.secret:}") String secret) {
        this(requests, gateway, audit, secret, Clock.systemUTC());
    }

    ExternalApprovalCallback(ApprovalRequestService requests, ExternalApprovalGateway gateway, ApprovalAuditTrail audit,
                             String secret, Clock clock) {
        this.requests = requests;
        this.gateway = gateway;
        this.audit = audit;
        this.secret = secret == null ? "" : secret.strip();
        this.clock = clock;
    }

    /**
     * @param requestId 경로에 적힌 신청 번호 그대로 — 숫자가 아니면 그런 신청이 없는 것이다
     * @param body      받은 본문의 바이트 그대로 — 서명은 이 바이트에 대한 것이다
     */
    public Answer receive(String requestId, byte[] body, String webhookId, String webhookTimestamp,
                          String webhookSignature) {
        String target = "approval-request:" + requestId;
        try {
            if (!gateway.available()) {
                throw new ApprovalRefusalException(ApprovalRefusal.EXTERNAL_UNAVAILABLE);
            }
            long now = clock.millis() / 1000;
            if (!StandardWebhooks.verify(secret, webhookId, webhookTimestamp, webhookSignature, body)
                    || !withinTolerance(webhookTimestamp, now)) {
                throw new ApprovalRefusalException(ApprovalRefusal.BAD_SIGNATURE);
            }
            if (!firstTime(webhookId, now)) {
                throw new ApprovalRefusalException(ApprovalRefusal.REPLAY);
            }
        } catch (ApprovalRefusalException e) {
            // 서명이 서기 전이라 결정한 사람의 이름을 믿을 수 없다 — 행위자는 이름이 아니라 바깥 승인 문이다.
            audit.refused(ApprovalAuditTrail.ACTOR_EXTERNAL, ApprovalAuditTrail.RECEIVE, target, e.getRefusal(),
                    "source=EXTERNAL");
            return answerOf(e.getRefusal());
        }
        Long id = parseId(requestId);
        JsonNode json = readJson(body);
        if (id == null || (json != null && json.hasNonNull("requestId") && !String.valueOf(id).equals(json.get("requestId").asText()))) {
            return refuse(ApprovalRefusal.NO_SUCH_REQUEST, target);
        }
        try {
            String ref = json != null && json.path("ref").isTextual() ? json.get("ref").asText().strip() : "";
            if (!ref.isEmpty()) {
                requests.markForwarded(id, ref);
            }
            requests.receiveExternal(id, ExternalDecision.readFrom(json));
            return new Answer(200, OK);
        } catch (ApprovalRefusalException e) {
            // receiveExternal 이 제 줄을 이미 남겼다.
            return answerOf(e.getRefusal());
        }
    }

    private Answer refuse(ApprovalRefusal refusal, String target) {
        audit.refused(ApprovalAuditTrail.ACTOR_EXTERNAL, ApprovalAuditTrail.RECEIVE, target, refusal, "source=EXTERNAL");
        return answerOf(refusal);
    }

    private static Answer answerOf(ApprovalRefusal refusal) {
        return new Answer(refusal.getHttpStatus().value(), refusal.name());
    }

    private static boolean withinTolerance(String timestamp, long now) {
        try {
            return Math.abs(now - Long.parseLong(timestamp.strip())) <= TOLERANCE_SECONDS;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private boolean firstTime(String webhookId, long now) {
        synchronized (seen) {
            for (Iterator<Long> it = seen.values().iterator(); it.hasNext(); ) {
                if (now - it.next() > TOLERANCE_SECONDS * 2) it.remove();
                else break;
            }
            if (seen.containsKey(webhookId)) {
                return false;
            }
            // 가득 차면 가장 오래된 것부터 버린다 — 서명이 맞은 요청만 여기 오고 허용 시간 밖의 것은 시각으로 막힌다.
            while (seen.size() >= REPLAY_MEMORY_MAX) {
                seen.remove(seen.keySet().iterator().next());
            }
            seen.put(webhookId, now);
            return true;
        }
    }

    private static Long parseId(String requestId) {
        try {
            return Long.valueOf(requestId);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static JsonNode readJson(byte[] body) {
        try {
            return MAPPER.readTree(body);
        } catch (IOException e) {
            return null;
        }
    }
}
