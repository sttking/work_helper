package com.daquv.quviagent.adapter.nativeloop;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Flow;
import java.util.function.Predicate;

import com.daquv.quviagent.adapter.event.OrchestratorEvent;

/** 세션의 이벤트를 모으는 구독자. */
class EventLog implements Flow.Subscriber<OrchestratorEvent> {

    final List<OrchestratorEvent> events = new CopyOnWriteArrayList<>();

    @Override
    public void onSubscribe(Flow.Subscription subscription) {
        subscription.request(Long.MAX_VALUE);
    }

    @Override
    public void onNext(OrchestratorEvent entry) {
        events.add(entry);
    }

    @Override
    public void onError(Throwable throwable) {
    }

    @Override
    public void onComplete() {
    }

    <T extends OrchestratorEvent> List<T> of(Class<T> type) {
        return events.stream().filter(type::isInstance).map(type::cast).toList();
    }

    /** 조건에 맞는 이벤트가 나올 때까지 기다린다. 시간 안에 안 나오면 이벤트 전체를 담아 실패한다. */
    OrchestratorEvent await(Predicate<OrchestratorEvent> condition) throws InterruptedException {
        long deadline = System.nanoTime() + 20_000_000_000L;
        while (System.nanoTime() < deadline) {
            for (OrchestratorEvent e : events) {
                if (condition.test(e)) {
                    return e;
                }
            }
            Thread.sleep(10);
        }
        throw new AssertionError("expected event did not arrive; got: " + events);
    }
}
