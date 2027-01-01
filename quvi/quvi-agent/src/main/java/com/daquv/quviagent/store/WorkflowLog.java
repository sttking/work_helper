package com.daquv.quviagent.store;

import java.util.Optional;

import com.daquv.quviagent.adapter.EventPosition;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.runtime.loop.WorkflowRecorder;
import com.daquv.quviagent.runtime.loop.EventSink;

/**
 * 한 턴의 기록. {@link #emit} 은 말·Node 의 시작·갱신·완료를 DB 에 쓴 다음 구독자에게 낸다 — 구독자가 본 말·Node 는 항상 DB 에 있다.
 *
 * <p>계약: 던지지 않는다. 쓰기가 실패하면 그 말·Node 는 내보내지 않고, 턴의 상태를 {@code error} 로 기록하고, 오류 알림을 한 번
 * 낸다(그 턴의 {@code WorkflowCompleted} 는 실패로 나간다).
 */
public interface WorkflowLog extends EventSink, WorkflowRecorder {

    /**
     * 자리가 있는 이벤트를 쓴다. 이벤트를 쓰는 트랜잭션이 그 자리도 함께 적는다.
     *
     * @param position 이 이벤트까지 오면 다 온 자리. 없으면 null
     */
    default void emit(OrchestratorEvent event, EventPosition position) {
        emit(event);
    }

    /** DB 의 기록이 담은 마지막 자리 — 실제로 담은 것보다 뒤일 수는 있어도 앞설 수는 없다. */
    default Optional<EventPosition> recorded() {
        return Optional.empty();
    }

    /** 쓰기가 한 번이라도 실패했는가 — 턴의 시작을 쓰지 못했으면 그 턴은 대화에 남지 않는다. */
    default boolean failed() {
        return false;
    }
}
