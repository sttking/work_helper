package com.daquv.quviagent.trigger;

import java.time.LocalDateTime;

/** 밖의 호출 — tick 이 아니라 호출 주소({@link TriggerCallController})가 일으킨다. 자리가 없다. */
final class CallSource implements TriggerSource {

    @Override
    public TriggerSourceKind kind() {
        return TriggerSourceKind.CALL;
    }

    @Override
    public void arm(QuringTrigger trigger, LocalDateTime now) {
    }

    @Override
    public Polled poll(QuringTrigger trigger, LocalDateTime now, int budget) {
        return Polled.NOTHING;
    }
}
