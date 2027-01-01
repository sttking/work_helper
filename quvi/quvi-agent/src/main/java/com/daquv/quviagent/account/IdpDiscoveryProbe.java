package com.daquv.quviagent.account;

import java.io.IOException;
import java.util.Map;

import com.daquv.quviagent.llm.egress.EgressHttpClient;
import com.daquv.quviagent.llm.egress.EgressTarget;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 고객 IdP 의 discovery 문서에 닿아 보는 시험 — 저장하지 않고, IdP 가 자기 이름을 설정과 같게 말하는지와 로그인에 쓸 두 주소를 갖는지만 본다.
 * 어떤 값도 응답에 되풀이하지 않는다.
 */
public final class IdpDiscoveryProbe {

    private static final long TIMEOUT_MS = 10_000;

    /** @param message 사람이 읽을 한 줄 — IdP 의 응답 본문을 싣지 않는다 */
    public record Result(boolean ok, String message) {
    }

    private final EgressHttpClient egress;

    public IdpDiscoveryProbe(EgressHttpClient egress) {
        this.egress = egress;
    }

    public Result check(String issuer) {
        String clean = issuer == null ? "" : issuer.strip();
        String base = clean.endsWith("/") ? clean.substring(0, clean.length() - 1) : clean;
        try {
            JsonNode m = JsonMappers.DEFAULT.readTree(egress.getJson(EgressTarget.CUSTOMER_BOUNDARY,
                    base + "/.well-known/openid-configuration", Map.of("Accept", "application/json"), TIMEOUT_MS));
            if (!clean.equals(m.path("issuer").asText(null))) {
                return new Result(false, "the provider names itself differently from this issuer");
            }
            if (m.path("authorization_endpoint").asText("").isBlank() || m.path("token_endpoint").asText("").isBlank()) {
                return new Result(false, "the provider publishes no authorization or token address");
            }
            return new Result(true, "reachable; names itself as this issuer and publishes its sign-in addresses");
        } catch (IOException e) {
            return new Result(false, "the provider's discovery document could not be read");
        }
    }
}
