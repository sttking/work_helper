package com.daquv.quviagent.store;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import lombok.extern.slf4j.Slf4j;

/** 저장소에 건 {@link TurnWatch} 모두 — 건 차례대로 부르고, 하나가 던지면 그것만 건너뛴다. */
@Slf4j
final class TurnWatches implements TurnWatch {

    private final List<TurnWatch> watches = new CopyOnWriteArrayList<>();

    void add(TurnWatch watch) {
        if (watch != null) {
            watches.add(watch);
        }
    }

    @Override
    public void waiting(String sessionId, String workflowId, String person, String entryKind, String entryId) {
        each(workflowId, w -> w.waiting(sessionId, workflowId, person, entryKind, entryId));
    }

    @Override
    public void ended(String sessionId, String workflowId, String person, String status) {
        each(workflowId, w -> w.ended(sessionId, workflowId, person, status));
    }

    @Override
    public void titledProvisionally(String sessionId, String provisionalTitle) {
        each(sessionId, w -> w.titledProvisionally(sessionId, provisionalTitle));
    }

    private void each(String workflowId, Consumer<TurnWatch> call) {
        for (TurnWatch watch : watches) {
            try {
                call.accept(watch);
            } catch (RuntimeException e) {
                log.warn("[turn-watch] {} did not take workflow {}: {}", watch.getClass().getSimpleName(), workflowId,
                        e.toString());
            }
        }
    }
}
