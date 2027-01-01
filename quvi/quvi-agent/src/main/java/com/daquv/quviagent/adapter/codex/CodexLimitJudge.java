package com.daquv.quviagent.adapter.codex;

import java.time.Instant;
import java.util.Optional;

import com.daquv.quviagent.adapter.event.LimitKind;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Codex 가 한 턴을 실패로 끝내며 준 오류 코드({@code codexErrorInfo})에서 장애(한도·과부하·인증)를 가려낸다 — 판정은 이 한 곳이다.
 * Claude 와 달리 Codex 는 장애를 글이 아니라 구조화된 코드로 말하므로 글은 읽지 않는다(글을 읽지 않으니 오탐의 길이 없다).
 *
 * <p>계약: 모르는 코드는 장애가 아니다. {@code resetAt} 은 호출한 쪽이 아는 때만 싣는다.
 */
final class CodexLimitJudge {

    /** @param resetAt 알 수 있을 때만 */
    record Judgement(LimitKind kind, Instant resetAt, boolean retryable) {
    }

    private CodexLimitJudge() {
    }

    /**
     * @param errorInfo 턴 오류의 {@code codexErrorInfo}. 없으면 null
     * @param resetAt   한도가 풀리는 때를 {@code account/rateLimits/updated} 에서 읽은 것. 모르면 null
     */
    static Optional<Judgement> judge(JsonNode errorInfo, Instant resetAt) {
        if (errorInfo == null || errorInfo.isNull()) {
            return Optional.empty();
        }
        if (errorInfo.isTextual()) {
            return byName(errorInfo.asText(), resetAt);
        }
        if (errorInfo.isObject() && errorInfo.size() == 1) {
            // 연결·스트림 실패는 {"httpConnectionFailed": {"httpStatusCode": 401}} 모양이다.
            String name = errorInfo.fieldNames().next();
            if (isConnectionFailure(name)) {
                JsonNode status = errorInfo.get(name).path("httpStatusCode");
                return byStatus(status.isInt() ? status.asInt() : null, resetAt);
            }
        }
        return Optional.empty();
    }

    private static Optional<Judgement> byName(String name, Instant resetAt) {
        return switch (name) {
            case "usageLimitExceeded", "apiKeySpendLimitExceeded", "projectSpendLimitExceeded",
                 "organizationSpendLimitExceeded", "sessionBudgetExceeded" ->
                    Optional.of(new Judgement(LimitKind.QUOTA, resetAt, false));
            case "rateLimitExceeded" -> Optional.of(new Judgement(LimitKind.RATE, resetAt, true));
            case "serverOverloaded", "flexUnavailable", "policyCapacityUnavailable", "internalServerError" ->
                    Optional.of(new Judgement(LimitKind.UNAVAILABLE, null, true));
            case "unauthorized" -> Optional.of(new Judgement(LimitKind.AUTH, null, false));
            default -> Optional.empty();
        };
    }

    private static boolean isConnectionFailure(String name) {
        return name.equals("httpConnectionFailed") || name.equals("responseStreamConnectionFailed")
                || name.equals("responseStreamDisconnected") || name.equals("responseTooManyFailedAttempts");
    }

    private static Optional<Judgement> byStatus(Integer status, Instant resetAt) {
        if (status != null && (status == 401 || status == 403)) {
            return Optional.of(new Judgement(LimitKind.AUTH, null, false));
        }
        if (status != null && status == 429) {
            return Optional.of(new Judgement(LimitKind.RATE, resetAt, true));
        }
        if (status != null && status < 500) {
            // 요청이 잘못됐다는 뜻이지 자격의 장애가 아니다.
            return Optional.empty();
        }
        // 5xx 이거나 상태 없이 끊긴 연결 — 같은 자격으로 다시 해 볼 수 있다.
        return Optional.of(new Judgement(LimitKind.UNAVAILABLE, null, true));
    }
}
