package com.daquv.quvi.service.workflow;

import com.daquv.quvi.entity.QuviBotSessionState;
import com.daquv.quvi.service.scheduler.NamedLock;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Spring 없이 QuviBotSessionStore 를 조립하는 단위 테스트의 부품. */
public final class QuviBotSessionStoreFixtures {

    private QuviBotSessionStoreFixtures() {
    }

    // 한 JVM 안의 단위 테스트에는 다른 instance 가 없다 — 울타리는 본문을 그대로 돌린다.
    @SuppressWarnings("unchecked")
    public static NamedLock passThroughLock() {
        NamedLock lock = mock(NamedLock.class);
        when(lock.inLock(anyString(), any(Supplier.class))).thenAnswer(inv -> inv.<Supplier<?>>getArgument(1).get());
        return lock;
    }

    /**
     * session 의 짧은 값을 메모리에 둔다. 작업 계획을 쓴 turn 은 chat 대화 행이 있는지 보지 않는다 — 실제로는 그 행의 UPDATE 라 행이 없으면
     * 남지 않는다.
     */
    public static InMemoryStates inMemoryStates() {
        return new InMemoryStates();
    }

    public static class InMemoryStates extends QuviBotSessionStateStore {
        private final Map<String, QuviBotSessionState> rows = new HashMap<>();
        private final Map<String, String> planTurns = new HashMap<>();

        InMemoryStates() {
            super(null, null, null);
        }

        /** 그 session 의 행이 남아 있는가. */
        public boolean holds(String sessionId) {
            return rows.containsKey(sessionId);
        }

        @Override
        public Optional<QuviBotSessionState> find(String sessionId) {
            return Optional.ofNullable(rows.get(sessionId));
        }

        @Override
        public Map<String, QuviBotSessionState> findAll(Collection<String> sessionIds) {
            Map<String, QuviBotSessionState> out = new HashMap<>();
            sessionIds.stream().filter(rows::containsKey).forEach(id -> out.put(id, rows.get(id)));
            return out;
        }

        @Override
        public void edit(String sessionId, Consumer<QuviBotSessionState> edit) {
            edit.accept(rows.computeIfAbsent(sessionId, id -> QuviBotSessionState.builder().sessionId(id).build()));
        }

        @Override
        public void forget(Collection<String> sessionIds) {
            sessionIds.forEach(rows::remove);
        }

        @Override
        public Optional<String> planTurn(String chatSessionId) {
            return Optional.ofNullable(planTurns.get(chatSessionId)).filter(turn -> !turn.isBlank());
        }

        @Override
        public void savePlanTurn(String chatSessionId, String workflowId) {
            if (workflowId == null) {
                planTurns.remove(chatSessionId);
            } else {
                planTurns.put(chatSessionId, workflowId);
            }
        }
    }
}
