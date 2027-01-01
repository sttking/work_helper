package com.daquv.quviagent.runtime.loop;

import com.daquv.quviagent.adapter.event.OrchestratorEvent;

/** 루프가 정규화 이벤트를 내는 곳. 던지지 않아야 한다 — 새는 예외는 턴을 실패시킨다. */
@FunctionalInterface
public interface EventSink {

    void emit(OrchestratorEvent event);
}
