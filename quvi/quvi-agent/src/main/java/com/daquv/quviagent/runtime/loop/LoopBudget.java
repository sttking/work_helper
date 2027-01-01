package com.daquv.quviagent.runtime.loop;

import java.time.Instant;

import com.daquv.quviagent.support.PersonWait;

/**
 * 턴 하나의 도구 호출·시간 한도. 서브에이전트는 부모의 남은 한도에서 한 몫을 떼어 받아 쓰고, 끝나면 못 쓴 몫을 돌려준다.
 *
 * <p>계약: 모든 메서드는 어느 스레드에서든 부른다. 몫을 떼어 간 동안 부모의 {@link #remainingToolCalls()} 는 그만큼 줄어 있다.
 */
public final class LoopBudget {

    private final LoopBudget parent;
    private final Instant deadline;
    private final PersonWait person;
    private final long waitedBefore;
    private int toolCalls;

    private LoopBudget(LoopBudget parent, int toolCalls, Instant deadline) {
        this.parent = parent;
        this.toolCalls = toolCalls;
        this.deadline = deadline;
        this.person = PersonWait.current();
        this.waitedBefore = person == null ? 0 : person.nanos();
    }

    /** @param deadline 턴의 시한. 시한이 없으면 null */
    public static LoopBudget root(int toolCalls, Instant deadline) {
        return new LoopBudget(null, Math.max(toolCalls, 0), deadline);
    }

    /** 도구 호출 하나를 쓴다. 한도가 남지 않았거나 시한이 지났으면 false. */
    public synchronized boolean tryToolCall() {
        if (exhausted()) {
            return false;
        }
        toolCalls--;
        return true;
    }

    public synchronized int remainingToolCalls() {
        return toolCalls;
    }

    /** 시한 — 한도를 만든 일이 사람의 답을 기다린 만큼 미뤄진다. */
    public Instant deadline() {
        return deadline == null || person == null ? deadline : deadline.plusNanos(person.nanos() - waitedBefore);
    }

    public boolean timedOut() {
        Instant until = deadline();
        return until != null && !Instant.now().isBefore(until);
    }

    /** 도구 호출이 남지 않았거나 시한이 지났나 — 빌려준 몫이 돌아오면 다시 false 가 될 수 있다. */
    public synchronized boolean exhausted() {
        return toolCalls <= 0 || timedOut();
    }

    /**
     * 이 한도에서 자식의 몫을 뗀다 — 도구 호출은 {@code min(요청, 남은 것)}, 시한은 {@code min(요청, 이 한도의 시한)}.
     * 뗄 도구 호출이 없거나 시한이 지났으면 null.
     */
    public synchronized LoopBudget lend(int toolCalls, Instant deadline) {
        if (exhausted()) {
            return null;
        }
        int granted = Math.min(Math.max(toolCalls, 1), this.toolCalls);
        this.toolCalls -= granted;
        Instant mine = deadline();
        Instant until = mine != null && mine.isBefore(deadline) ? mine : deadline;
        return new LoopBudget(this, granted, until);
    }

    /** 자식이 끝났다 — 못 쓴 도구 호출을 부모에게 돌려준다. 한 번만 돌려준다. */
    public void giveBack() {
        int unused;
        synchronized (this) {
            unused = toolCalls;
            toolCalls = 0;
        }
        if (parent != null && unused > 0) {
            parent.add(unused);
        }
    }

    private synchronized void add(int n) {
        toolCalls += n;
    }
}
