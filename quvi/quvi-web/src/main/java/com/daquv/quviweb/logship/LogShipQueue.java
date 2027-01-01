package com.daquv.quviweb.logship;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Where this server's own log lines wait before they are pushed to quring-agent — bounded by entry count and by total characters.
 *
 * <p>Static because the logback appender (not Spring-managed) and the push thread share it. A full queue drops the new line:
 * log push is telemetry, and nothing waits for this queue.
 */
public final class LogShipQueue {

    private static final Bounded QUEUE = new Bounded(20_000, 2_000_000);

    private LogShipQueue() {}

    /** Adds one line. When the count or character bound is reached the line is dropped and counted in {@link #drainDropped()}. */
    public static void offer(String line) {
        QUEUE.offer(line);
    }

    /** Returns how many lines were dropped since the last call, and resets the count. */
    public static long drainDropped() {
        return QUEUE.drainDropped();
    }

    /** Moves at most {@code max} lines into {@code sink} and returns how many moved. */
    public static int drainTo(Collection<String> sink, int max) {
        return QUEUE.drainTo(sink, max);
    }

    static final class Bounded {

        private final BlockingQueue<String> queue;
        private final long maxChars;
        private final AtomicLong chars = new AtomicLong();
        // Logging a drop here would come back through the appender into this queue — only count; the push thread reports it.
        private final AtomicLong dropped = new AtomicLong();

        Bounded(int capacity, long maxChars) {
            this.queue = new LinkedBlockingQueue<>(capacity);
            this.maxChars = maxChars;
        }

        void offer(String line) {
            if (line == null) {
                return;
            }
            // Concurrent offers can pass together and overshoot briefly — bounded by concurrent callers × the entry cap.
            if (chars.get() + line.length() > maxChars) {
                dropped.incrementAndGet();
                return;
            }
            if (queue.offer(line)) {
                chars.addAndGet(line.length());
            } else {
                dropped.incrementAndGet();
            }
        }

        long drainDropped() {
            return dropped.getAndSet(0);
        }

        int drainTo(Collection<String> sink, int max) {
            List<String> drained = new ArrayList<>();
            int n = queue.drainTo(drained, max);
            long drainedChars = 0;
            for (String line : drained) {
                drainedChars += line.length();
            }
            chars.addAndGet(-drainedChars);
            sink.addAll(drained);
            return n;
        }
    }
}
