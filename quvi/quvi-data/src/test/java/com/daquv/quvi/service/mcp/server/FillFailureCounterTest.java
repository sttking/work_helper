package com.daquv.quvi.service.mcp.server;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 같은 열쇠의 연속 실패만 쌓이고, 성공하거나 잠잠한 채 TTL 이 지나면 처음부터 센다.
 *
 * Rule: MSF-DC2
 */
class FillFailureCounterTest {

    private static final long TTL_MS = 1_000;

    private final AtomicLong now = new AtomicLong(1_000_000);
    private final Clock clock = new Clock() {
        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return Instant.ofEpochMilli(now.get());
        }
    };
    private final FillFailureCounter counter = new FillFailureCounter(clock, TTL_MS);

    @Test
    void failuresAddUpPerKey() {
        assertThat(counter.failed("a")).isEqualTo(1);
        assertThat(counter.failed("a")).isEqualTo(2);
        assertThat(counter.failed("b")).isEqualTo(1);
        assertThat(counter.failed("a")).isEqualTo(3);
    }

    @Test
    void successStartsOver() {
        counter.failed("a");
        counter.failed("a");
        counter.succeeded("a");

        assertThat(counter.failed("a")).isEqualTo(1);
    }

    @Test
    void aQuietKeyExpires() {
        counter.failed("a");
        counter.failed("a");
        now.addAndGet(TTL_MS + 1);

        assertThat(counter.failed("a")).isEqualTo(1);
    }

    @Test
    void aKeyThatKeepsFailingDoesNotExpire() {
        counter.failed("a");
        now.addAndGet(TTL_MS - 1);
        counter.failed("a");
        now.addAndGet(TTL_MS - 1);

        assertThat(counter.failed("a")).isEqualTo(3);
    }

    @Test
    void theOldestKeyIsDroppedWhenTooManyAreTracked() {
        counter.failed("first");
        for (int i = 0; i < 1000; i++) {
            counter.failed("other-" + i);
        }

        assertThat(counter.failed("first")).isEqualTo(1);
    }
}
