package com.daquv.quvi.service.nl2sql;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;

/** 테스트가 시각을 앞으로 옮기는 시계 — 만료 판정을 사설 필드 수정 없이 재현한다. */
final class AdjustableClock extends Clock {

    private final ZoneId zone;
    private volatile Instant now;

    AdjustableClock() {
        this(Clock.systemDefaultZone().getZone(), Instant.now());
    }

    private AdjustableClock(ZoneId zone, Instant now) {
        this.zone = zone;
        this.now = now;
    }

    void advance(Duration duration) {
        now = now.plus(duration);
    }

    @Override
    public ZoneId getZone() {
        return zone;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return new AdjustableClock(zone, now);
    }

    @Override
    public Instant instant() {
        return now;
    }
}
