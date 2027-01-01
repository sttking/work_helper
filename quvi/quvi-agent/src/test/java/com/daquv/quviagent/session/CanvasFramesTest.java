package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

/** invariant — a page handed over for a Canvas frame is given out once, within a minute, and the held amount is bounded. */
class CanvasFramesTest {

    private static final class Ticking extends Clock {
        Instant now = Instant.parse("2026-12-15T00:00:00Z");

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
            return now;
        }
    }

    private final Ticking clock = new Ticking();
    private final CanvasFrames frames = new CanvasFrames(clock);

    @Test
    void aPageIsGivenOutOnceAndTheTokenIsSpent() {
        String token = frames.put("ada", "<html>a</html>").orElseThrow();

        assertThat(frames.take(token)).contains("<html>a</html>");
        assertThat(frames.take(token)).isEmpty();
    }

    @Test
    void aTokenOlderThanItsLifeGivesNothing() {
        String token = frames.put("ada", "<html>a</html>").orElseThrow();
        clock.now = clock.now.plus(Duration.ofMillis(CanvasFrames.TTL_MS));

        assertThat(frames.take(token)).isEmpty();
    }

    @Test
    void anUnknownTokenGivesNothingAndTokensDoNotRepeat() {
        assertThat(frames.take("nope")).isEmpty();
        assertThat(frames.put("ada", "x").orElseThrow()).isNotEqualTo(frames.put("ada", "x").orElseThrow());
    }

    @Test
    void aPersonHoldsAtMostAFewAndExpiredOnesFreeTheirPlace() {
        for (int i = 0; i < CanvasFrames.MAX_PER_PERSON; i++) {
            assertThat(frames.put("ada", "x")).isPresent();
        }
        assertThat(frames.put("ada", "x")).isEmpty();
        assertThat(frames.put("bo", "x")).isPresent();

        clock.now = clock.now.plus(Duration.ofMillis(CanvasFrames.TTL_MS + 1));
        assertThat(frames.put("ada", "x")).isPresent();
    }

    @Test
    void aPageOverTheLimitIsRefused() {
        assertThatThrownBy(() -> frames.put("ada", "x".repeat(CanvasFrames.MAX_BYTES + 1)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
