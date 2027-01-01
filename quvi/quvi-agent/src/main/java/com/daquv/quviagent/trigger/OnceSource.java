package com.daquv.quviagent.trigger;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

/**
 * 정한 시각 한 번 — 그 시각은 {@code next_fire_at} 에 있다. 서버가 멈춘 사이 지난 시각은 켜지면 한 번 발화하고, 켜기 전·꺼진 사이 지난
 * 시각은 발화하지 않는다. 돌고 나면 {@link TriggerScheduler} 가 트리거를 끈다.
 */
final class OnceSource implements TriggerSource {

    @Override
    public TriggerSourceKind kind() {
        return TriggerSourceKind.ONCE;
    }

    // 켤 때 이미 지난 시각은 비운다 — 다시 켠다고 지난 시각이 발화하지 않는다.
    @Override
    public void arm(QuringTrigger trigger, LocalDateTime now) {
        if (trigger.getNextFireAt() != null && !trigger.getNextFireAt().isAfter(now)) {
            trigger.setNextFireAt(null);
        }
    }

    @Override
    public Polled poll(QuringTrigger trigger, LocalDateTime now, int budget) {
        LocalDateTime due = trigger.getNextFireAt();
        if (due == null || due.isAfter(now) || budget <= 0) {
            return Polled.NOTHING;
        }
        String at = due.atOffset(ZoneOffset.UTC).atZoneSameInstant(TriggerSchedules.ZONE).toOffsetDateTime().toString();
        String block = "Event: the time set for this trigger, " + at + " (Asia/Seoul), came"
                + (due.isBefore(now.minusMinutes(5)) ? " — it passed while the server was not running, so it fires now, "
                + "late" : "") + ". It fires this one time only.";
        return new Polled(List.of(new TriggerEvent("once:" + due, TriggerSource.item("time", at), block, null)), null, null);
    }
}
