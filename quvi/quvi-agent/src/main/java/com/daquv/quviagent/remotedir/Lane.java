package com.daquv.quviagent.remotedir;

import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.Executor;

import com.daquv.quviagent.words.Words;

/** Tasks run one at a time in the order given, on another's threads; one that would hold more than the bound is not taken. */
final class Lane {

    /** What a lane holds that has not run yet, in characters of the messages behind it — this process's memory, not a policy. */
    static final long HELD_MAX = 8L * 1024 * 1024;

    private record Task(Runnable run, long weight) {
    }

    private final Executor threads;
    private final Queue<Task> waiting = new ArrayDeque<>();
    private long held;
    private boolean running;

    Lane(Executor threads) {
        this.threads = threads;
    }

    /** @return false when the lane is full and the task will not run */
    synchronized boolean run(long weight, Runnable task) {
        if (held + weight > HELD_MAX) {
            return false;
        }
        held += weight;
        waiting.add(new Task(Words.carry(task), weight));
        if (!running) {
            running = true;
            threads.execute(this::drain);
        }
        return true;
    }

    private void drain() {
        for (Task t = next(null); t != null; t = next(t)) {
            t.run().run();
        }
    }

    private synchronized Task next(Task done) {
        held -= done == null ? 0 : done.weight();
        Task t = waiting.poll();
        running = t != null;
        return t;
    }
}
