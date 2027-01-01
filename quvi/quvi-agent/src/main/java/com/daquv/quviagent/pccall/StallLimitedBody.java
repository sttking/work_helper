package com.daquv.quviagent.pccall;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * A response body whose every read ends within a limit: past it the body is closed and the read fails with {@code failure}. Only the
 * time spent waiting for the sender counts, not what the reader does between two reads.
 */
final class StallLimitedBody extends FilterInputStream {

    private static final ScheduledThreadPoolExecutor WATCHDOG = watchdog();

    private final Duration limit;
    private final Supplier<IOException> failure;
    private volatile boolean stalled;

    /** @param failure made on the reading thread */
    StallLimitedBody(InputStream body, Duration limit, Supplier<IOException> failure) {
        super(body);
        this.limit = limit;
        this.failure = failure;
    }

    @Override
    public int read() throws IOException {
        return limited(in::read);
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
        return limited(() -> in.read(b, off, len));
    }

    private int limited(Read read) throws IOException {
        ScheduledFuture<?> closing = WATCHDOG.schedule(this::stall, limit.toMillis(), TimeUnit.MILLISECONDS);
        int n;
        try {
            n = read.now();
        } catch (IOException e) {
            if (!stalled) {
                throw e;
            }
            IOException stall = failure.get();
            stall.initCause(e);
            throw stall;
        } finally {
            closing.cancel(false);
        }
        // A closed body may also read as its end — a cut package must not pass for a whole one.
        if (stalled) {
            throw failure.get();
        }
        return n;
    }

    // Closing the body from another thread is what frees a blocked read.
    private void stall() {
        stalled = true;
        try {
            in.close();
        } catch (IOException ignored) {
            // The reader sees stalled either way.
        }
    }

    private static ScheduledThreadPoolExecutor watchdog() {
        ScheduledThreadPoolExecutor threads = new ScheduledThreadPoolExecutor(1, r -> {
            Thread t = new Thread(r, "ship-stall-watchdog");
            t.setDaemon(true);
            return t;
        });
        // One is scheduled per read: without this a large package leaves a limit's worth of them in the queue.
        threads.setRemoveOnCancelPolicy(true);
        return threads;
    }

    private interface Read {
        int now() throws IOException;
    }
}
