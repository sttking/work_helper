package com.daquv.quviagent.relay;

import java.util.function.BooleanSupplier;

import org.springframework.scheduling.annotation.Scheduled;

import lombok.extern.slf4j.Slf4j;

/**
 * 이 프로세스가 쥔 턴 토큰의 줄을 만료 전에 늘린다. 인스턴스가 하나면 만료한 토큰은 다음 요청이 다시 살리지만, 둘이면 그 요청이 다른
 * 인스턴스에 닿고 거기서는 만료한 줄이 모르는 토큰이다 — 수명보다 오래 도는 턴이 도구를 모두 잃는다.
 */
@Slf4j
final class HeldTokens {

    private final Relay relay;
    private final BooleanSupplier shared;

    HeldTokens(Relay relay, BooleanSupplier shared) {
        this.relay = relay;
        this.shared = shared;
    }

    @Scheduled(initialDelayString = "${quvi.agent.relay.token-renew-ms:600000}",
            fixedDelayString = "${quvi.agent.relay.token-renew-ms:600000}")
    void scheduled() {
        if (!shared.getAsBoolean()) {
            return;
        }
        try {
            relay.renewHeld();
        } catch (RuntimeException e) {
            log.warn("[relay] the held turn tokens could not be renewed; the next run tries again: {}", e.toString());
        }
    }
}
