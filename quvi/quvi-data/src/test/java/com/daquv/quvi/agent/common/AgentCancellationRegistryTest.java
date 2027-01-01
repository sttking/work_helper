package com.daquv.quvi.agent.common;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Purpose: refactor-safety — AgentCancellationRegistry 의 키/alias/취소 전파 behavior 회귀 신호.
 *
 * <p>WS disconnect 시 orphan agent (탭 닫기·새로고침·네트워크 끊김 → 실행 중 agent 가 끝까지 도는
 * 현상) 를 막는 단일 취소 코어. 핵심은 "WS sessionId 로 취소했는데 서버가 나중에 발급한 workflowId
 * 까지 전파되는가" — disconnect 가 첫 progress 이벤트(alias)보다 먼저 와도 일관성이 유지되어야 한다.
 */
class AgentCancellationRegistryTest {

    @Test
    @DisplayName("미등록/미취소 키는 isCancelled=false")
    void unknownKeyNotCancelled() {
        AgentCancellationRegistry registry = new AgentCancellationRegistry();

        assertThat(registry.isCancelled("nope")).isFalse();
        assertThat(registry.isCancelled(null)).isFalse();
    }

    @Test
    @DisplayName("cancel 후 isCancelled=true (사전 register 불필요 — lazy 생성)")
    void cancelLazilyCreatesFlag() {
        AgentCancellationRegistry registry = new AgentCancellationRegistry();

        assertThat(registry.cancel("wf-1")).isTrue();
        assertThat(registry.isCancelled("wf-1")).isTrue();
    }

    @Test
    @DisplayName("alias 후 sessionId 취소가 workflowId 로 전파 (정상 순서)")
    void cancelPropagatesThroughAlias() {
        AgentCancellationRegistry registry = new AgentCancellationRegistry();
        registry.register("ws-session");
        registry.alias("ws-session", "wf-1");

        registry.cancel("ws-session");

        assertThat(registry.isCancelled("wf-1")).isTrue();
    }

    @Test
    @DisplayName("cancel 이 alias 보다 먼저 와도 workflowId 로 전파 (disconnect-first race)")
    void cancelBeforeAliasStillPropagates() {
        AgentCancellationRegistry registry = new AgentCancellationRegistry();

        // disconnect 가 첫 progress 이벤트(alias)보다 먼저 도착
        registry.cancel("ws-session");
        registry.alias("ws-session", "wf-1");

        assertThat(registry.isCancelled("wf-1")).isTrue();
    }

    @Test
    @DisplayName("workflowId 직접 취소는 sessionId 에 영향 없음 (독립 키)")
    void unrelatedKeysAreIndependent() {
        AgentCancellationRegistry registry = new AgentCancellationRegistry();

        registry.cancel("wf-1");

        assertThat(registry.isCancelled("wf-1")).isTrue();
        assertThat(registry.isCancelled("wf-2")).isFalse();
    }

    @Test
    @DisplayName("remove 후 isCancelled=false — 완료 정리")
    void removeClearsFlag() {
        AgentCancellationRegistry registry = new AgentCancellationRegistry();
        registry.cancel("wf-1");

        registry.remove("wf-1");

        assertThat(registry.isCancelled("wf-1")).isFalse();
    }

    @Test
    @DisplayName("alias 전에 workflowId 에 건 hook 도 sessionId 취소로 발화 (실행이 abort hook 을 먼저 건다)")
    void hookOnWorkflowBeforeAlias_firesOnSessionCancel() {
        AgentCancellationRegistry registry = new AgentCancellationRegistry();
        AtomicBoolean aborted = new AtomicBoolean(false);
        registry.onCancel("wf-1", () -> aborted.set(true));
        registry.alias("ws-session", "wf-1");

        registry.cancel("ws-session");

        assertThat(aborted).isTrue();
        assertThat(registry.isCancelled("wf-1")).isTrue();
    }

    @Test
    @DisplayName("닫은 hook 은 뒤늦은 취소에 발화하지 않음 (끝난 실행을 건드리지 않는다)")
    void closedHook_doesNotFire() {
        AgentCancellationRegistry registry = new AgentCancellationRegistry();
        AtomicBoolean aborted = new AtomicBoolean(false);
        registry.onCancel("wf-1", () -> aborted.set(true)).close();

        registry.cancel("wf-1");

        assertThat(aborted).isFalse();
    }

    @Test
    @DisplayName("나중에 붙은 alias 는 자기 생성 시각으로 회수된다 — 원본 키가 걷혀도 alias 와 공유 취소는 남는다")
    void aliasKeepsItsOwnAge_survivesEvictionOfOriginalKey() {
        MutableClock clock = new MutableClock(Instant.parse("2026-11-22T00:00:00Z"));
        AgentCancellationRegistry registry = new AgentCancellationRegistry(clock);
        registry.register("ws-session");
        clock.advance(Duration.ofMinutes(50));
        registry.alias("ws-session", "wf-1");
        registry.cancel("ws-session");
        clock.advance(Duration.ofMinutes(20));

        int removed = registry.evictOlderThan(Duration.ofMinutes(60).toMillis());

        assertThat(removed).isEqualTo(1);
        assertThat(registry.isCancelled("ws-session")).isFalse();
        assertThat(registry.size()).isEqualTo(1);
        assertThat(registry.isCancelled("wf-1")).isTrue();
    }

    private static final class MutableClock extends Clock {
        private volatile Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
