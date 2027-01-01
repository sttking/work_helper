package com.daquv.quviagent.trigger;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

/**
 * 정한 시각 — 저장하거나 켜도 바로 발화하지 않고 다음 시각을 기다린다. 서버가 멈춘 사이 지난 시각은 한 번만 발화하고(여럿이어도),
 * 꺼진 사이 지난 시각은 발화하지 않는다. quvi-data 의 Conversation Trigger 와 같은 규칙이다.
 */
final class ScheduleSource implements TriggerSource {

    @Override
    public TriggerSourceKind kind() {
        return TriggerSourceKind.SCHEDULE;
    }

    @Override
    public void arm(QuringTrigger trigger, LocalDateTime now) {
        trigger.setNextFireAt(TriggerSchedules.next(trigger.getCron(), now));
    }

    @Override
    public Polled poll(QuringTrigger trigger, LocalDateTime now, int budget) {
        LocalDateTime due = trigger.getNextFireAt();
        if (due == null) {
            LocalDateTime next = TriggerSchedules.next(trigger.getCron(), now);
            return next == null ? Polled.NOTHING : new Polled(List.of(), null, next);
        }
        if (due.isAfter(now) || budget <= 0) {
            return Polled.NOTHING;
        }
        // 다음 시각은 지금 뒤의 첫 시각이다 — 밀린 시각이 여럿이어도 이번 한 번으로 친다.
        LocalDateTime next = TriggerSchedules.next(trigger.getCron(), now);
        String at = due.atOffset(ZoneOffset.UTC).atZoneSameInstant(TriggerSchedules.ZONE).toOffsetDateTime().toString();
        String block = "Event: the scheduled time " + at + " (Asia/Seoul) came"
                + (due.isBefore(now.minusMinutes(5)) ? " — it passed while the server was not running, so it fires once "
                + "now, late" : "") + ".";
        return new Polled(List.of(new TriggerEvent("schedule:" + due, TriggerSource.item("time", at), block, null)), null, next);
    }
}
